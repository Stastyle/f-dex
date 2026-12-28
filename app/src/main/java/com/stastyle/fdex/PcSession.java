package com.stastyle.fdex;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.util.Log;
import android.view.InputDevice;
import android.view.KeyCharacterMap;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.Surface;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * DeX on one computer the user allowed: the desktop drawn into a video encoder at the size of the
 * computer's browser window, its frames sent to the page, and the page's mouse, wheel and keys
 * injected back into DeX. The phone's sound goes to the page too (the setting "Sound on the
 * computer", if the browser can play it), and the phone itself is silent meanwhile. Outlives a
 * dropped connection by {@link #GRACE_MS}, so a reload or a Wi-Fi hiccup picks up where it was.
 * With a lock code set (see PcLock), a computer left alone hides DeX until the code is typed on
 * it; DeX and its sound go on meanwhile, but no picture goes out and no input comes in. Files go
 * both ways (see PcTransfers), and text copied on either side can be pasted on the other (the
 * setting "Shared clipboard"); neither while locked, and never a sensitive clip.
 *
 * <p>Threads: the connection's own thread reads the page's messages, injects input and puts the
 * computer's text on the clipboard; a video thread makes and replaces encoders as the window
 * changes size, and starts and stops the sound; a binder thread tells what the phone copied; the
 * rest is the main thread's.
 */
final class PcSession {

    /** A dropped page has this long to come back before DeX leaves the computer. */
    static final long GRACE_MS = 30_000;
    /** The longest text the page sends at once (one key's characters, or a few). */
    private static final int MAX_TEXT = 64;
    /** How long DeX may take to start (Shizuku, then the display) before the computer gives up. */
    private static final long SHOW_TIMEOUT_S = 30;
    /** How often a computer left alone is looked at, to lock it. */
    private static final long LOCK_CHECK_MS = 5000;
    private static final String TAG = FdexDisplayService.TAG;

    /** The computer's address. */
    final String address;
    private final Context app;
    /** What happens with the computer, in pc.log on the phone's storage too. */
    private final CarLog log;
    private final DexController dex;
    private final PcController owner;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService video = Executors.newSingleThreadExecutor(r -> new Thread(r, "fdex-pc-video"));

    /** The page's socket; null while it is away. */
    private volatile PcLink link;
    private String token;
    /** Ended; set on the main thread, read by the video thread. */
    private volatile boolean ended;

    // The video thread's.
    private VideoCapture capture;
    private PcView.Fit fit;
    /** The page's window as it last said: CSS pixels, and device pixels per CSS pixel. */
    private int windowWidth, windowHeight;
    private double windowDpr;
    /** Encoders replaced or still starting, stopped once DeX no longer draws into them. */
    private final List<VideoCapture> encoders = new ArrayList<>();
    /** Only the newest encoder's frames go out; a replaced one's last few do not. */
    private final AtomicInteger generation = new AtomicInteger();
    private final PcRate rate = new PcRate(PcView.MIN_BIT_RATE, SystemClock.uptimeMillis());
    /** When the newest encoder's last frame came out. */
    private long lastFrameNs;
    /** Frames out and dropped, and the longest wait between two, since the drag began; for its line in the log. */
    private final AtomicInteger framesOut = new AtomicInteger(), framesDropped = new AtomicInteger();
    private final AtomicLong longestFrameGapNs = new AtomicLong();
    /** The desktop's size the page's pointer positions refer to. */
    private volatile PcView.Fit live;
    /** The page's tab is hidden: no video goes. Set by the connection's thread. */
    private volatile boolean pageHidden;
    /** Shown again: the video goes on from a key frame, the first thing the page can show. */
    private volatile boolean waitKey;
    /** When the page's numbers last went in the log (uptimeMillis); the connection's thread. */
    private long lastPageStats;
    /** The phone's sound on its way to the page; null while it is not. Read by the main thread too. */
    private volatile AudioCapture sound;
    /** The page's browser can play the sound; set on the main thread. */
    private volatile boolean pagePlays;
    /** The setting "Sound on the computer"; set on the main thread. */
    private volatile boolean soundWanted;
    /** The setting "Shared clipboard"; set on the main thread. */
    private volatile boolean clipWanted;
    /** The text last known on the phone's clipboard, so that the same is not put there again. */
    private final Object clipLock = new Object();
    private String phoneClip;
    private final IFdexClip.Stub clipWatcher = new IFdexClip.Stub() {
        @Override
        public void clip(String text) {
            phoneCopied(text);
        }
    };

    // The main thread's.
    /** The encoder surface DeX was last shown on. */
    private Surface shownOn;
    private boolean listening;
    private final Runnable graceOver = () -> close("gone");
    private final DexController.Listener dexListener = this::dexChanged;
    /** The virtual keyboard is plugged in, for Hebrew; read by the connection's thread. */
    private volatile boolean keyboard;
    /** The phone keyboard's language, switched to the one the computer types in. */
    private final KeyboardLanguage language;
    /** DeX was shown on the computer, so the service is there for the clipboard. */
    private boolean dexShown;
    /** The phone's clipboard is watched for the computer. */
    private boolean clipWatched;
    /** DeX is hidden on the computer until the code is typed; read by the other threads. */
    private volatile boolean locked;
    private int wrongCodes;
    /** When the computer last moved its mouse or typed (elapsedRealtime); set by the connection's thread. */
    private volatile long lastTouch = SystemClock.elapsedRealtime();
    private final Runnable lockCheck = new Runnable() {
        @Override
        public void run() {
            if (ended) return;
            long idle = PcLock.idleMs(app);
            if (!locked && idle > 0 && SystemClock.elapsedRealtime() - lastTouch >= idle) lock();
            main.postDelayed(this, LOCK_CHECK_MS);
        }
    };

    // Input, from the connection's thread and (to let go of it all) the main thread.
    private final Object input = new Object();
    private int buttons;
    private long downTime;
    private float lastX, lastY;
    private final Set<Integer> keysDown = new HashSet<>();
    private final PcDragStats drag = new PcDragStats();

    /** {@code locked}: starts locked, if a lock code is set. Main thread. */
    PcSession(Context app, PcController owner, String address, boolean locked) {
        this.app = app;
        this.log = new CarLog(app, "pc");
        this.dex = DexController.get(app);
        this.language = new KeyboardLanguage(app, dex);
        this.owner = owner;
        this.address = address;
        this.soundWanted = PcController.soundOn(app);
        this.clipWanted = PcController.clipOn(app);
        this.locked = locked && PcLock.isSet(app);
        main.postDelayed(lockCheck, LOCK_CHECK_MS);
    }

    /** A line about this computer in Android's log and pc.log. */
    private void note(String what) {
        log.i("computer " + address + ": " + what);
    }

    static JSONObject message(String type) {
        JSONObject m = new JSONObject();
        try {
            m.put("t", type);
        } catch (JSONException e) {
            throw new IllegalArgumentException(e);
        }
        return m;
    }

    /**
     * The page (new, or back after a drop) talks to this session from now on, with {@code token}
     * to come back with; {@code size} has its window's size, {@code plays} if its browser can
     * play the phone's sound. Main thread.
     */
    void attach(PcLink l, String token, JSONObject size, boolean plays) {
        if (ended) return;
        main.removeCallbacks(graceOver);
        PcLink old = link;
        link = l;
        this.token = token;
        if (old != null && old != l) {
            stopped(old, "replaced");
            // The old page may have left a button or a key down; the new one starts with none.
            releaseInput();
        }
        // Until it says otherwise, the page is seen (it says so after the welcome).
        pageHidden = false;
        JSONObject welcome = message("welcome");
        try {
            welcome.put("token", token);
            welcome.put("address", address);
            welcome.put("locked", locked);
            welcome.put("clip", clipWanted);
        } catch (JSONException e) {
            throw new IllegalArgumentException(e);
        }
        l.send(welcome);
        note("connected");
        pagePlays = plays;
        resize(size);
        onVideo(this::updateSound);
        updateClip();
    }

    String token() {
        return token;
    }

    /** True while the phone's sound goes to the page. */
    boolean soundPlaying() {
        return sound != null;
    }

    boolean connected() {
        return link != null;
    }

    /** True while DeX is hidden on the computer until its lock code is typed. */
    boolean locked() {
        return locked;
    }

    /**
     * The server moved to {@code port}: the page goes there, with {@code token} to come back
     * with. Main thread.
     */
    void move(int port, String token) {
        if (ended) return;
        this.token = token;
        PcLink l = link;
        if (l == null) return;
        JSONObject m = message("move");
        try {
            m.put("port", port);
            m.put("token", token);
        } catch (JSONException e) {
            throw new IllegalArgumentException(e);
        }
        l.send(m);
        note("follows the server to port " + port);
    }

    /** The page's socket broke or it said goodbye ({@code bye}). Main thread. */
    void lost(PcLink l, boolean bye) {
        if (ended || l != link) return;
        link = null;
        releaseInput();
        if (bye) {
            close("bye");
            return;
        }
        updateClip();
        note("connection lost, waiting " + GRACE_MS / 1000 + " s");
        // The phone plays its own sound again until the page is back.
        onVideo(this::updateSound);
        main.postDelayed(graceOver, GRACE_MS);
        owner.changed();
    }

    /**
     * A message from the page on {@code l}'s connection thread: pointer, wheel, keys, text, a new
     * window size, a key frame wanted. Pings are answered by the controller.
     */
    void message(PcLink l, JSONObject m) {
        if (ended || l != link) return;
        String t = m.optString("t");
        if ("view".equals(t)) {
            view(l, m.optBoolean("on", true));
            return;
        }
        if (locked) {
            // Only the code, and what keeps the picture ready for once it is typed.
            switch (t) {
                case "unlock":
                    String code = m.optString("code");
                    main.post(() -> unlock(l, code));
                    break;
                case "blur":
                    releaseInput();
                    break;
                case "size":
                    resize(m);
                    break;
                default:
                    break;
            }
            return;
        }
        switch (t) {
            case "move":
            case "down":
            case "up":
                touched();
                mouse(m);
                break;
            case "wheel":
                touched();
                wheel(m);
                break;
            case "key":
                touched();
                key(m);
                break;
            case "text":
                touched();
                text(m.optString("s"));
                break;
            case "clip":
                touched();
                computerCopied(m.optString("s"));
                break;
            case "put":
                touched();
                put(l, m);
                break;
            case "unlock":
                // Opened a moment ago (the code was turned off): the page can stop asking.
                main.post(() -> unlock(l, null));
                break;
            case "blur":
                releaseInput();
                break;
            case "size":
                resize(m);
                break;
            case "kf":
                onVideo(() -> {
                    if (capture != null) capture.requestKeyFrame();
                });
                break;
            case "stats":
                pageStats(m);
                break;
            default:
                break;
        }
    }

    /**
     * The page's tab was hidden (or its window covered), or {@code shown} again. No video goes
     * while no one sees it: it would only keep the computer and the phone busy, and a browser
     * freezes a busy hidden tab sooner. The page's pings may come a minute apart meanwhile. The
     * connection's thread.
     */
    private void view(PcLink l, boolean shown) {
        if (pageHidden == !shown) return;
        pageHidden = !shown;
        l.readTimeout(shown ? PcLink.READ_TIMEOUT_MS : PcLink.HIDDEN_READ_TIMEOUT_MS);
        if (shown) {
            waitKey = true;
            onVideo(() -> {
                if (capture != null) capture.requestKeyFrame();
            });
        }
        note(shown ? "page shown" : "page hidden: no video");
    }

    /** How the page keeps up, when it was slow: in the log. The connection's thread. */
    private void pageStats(JSONObject m) {
        long now = SystemClock.uptimeMillis();
        if (lastPageStats != 0 && now - lastPageStats < PcPageStats.MIN_GAP_MS) return;
        lastPageStats = now;
        note(PcPageStats.line(m));
    }

    private void touched() {
        lastTouch = SystemClock.elapsedRealtime();
        owner.touched();
    }

    // ---- the lock ----

    /** Hides DeX on the computer until its lock code is typed there; DeX goes on. Main thread. */
    void lock() {
        if (ended || locked) return;
        locked = true;
        wrongCodes = 0;
        releaseInput();
        updateClip();
        // Files not on their way yet stay on the phone; those that are, go on.
        owner.transfers().cancel(this, false);
        note("locked");
        PcLink l = link;
        if (l != null) l.send("lock");
        owner.changed();
    }

    /** The code typed on the computer: the right one opens DeX, too many wrong end it there. Main thread. */
    private void unlock(PcLink l, String code) {
        if (ended || l != link) return;
        if (!locked) {
            l.send("unlocked");
            return;
        }
        String sealed = PcLock.sealed(app);
        if (sealed == null || PcLock.matches(sealed, code)) {
            opened();
            return;
        }
        wrongCodes++;
        note("wrong lock code");
        if (wrongCodes >= PcLock.MAX_WRONG) {
            owner.lockedOut(this);
            close("lockout");
            return;
        }
        JSONObject m = message("wrongcode");
        try {
            m.put("left", PcLock.MAX_WRONG - wrongCodes);
        } catch (JSONException e) {
            throw new IllegalArgumentException(e);
        }
        l.send(m);
    }

    /** The lock code was set, changed or turned off on the phone. Main thread. */
    void lockChanged() {
        if (!ended && locked && !PcLock.isSet(app)) opened();
    }

    private void opened() {
        locked = false;
        wrongCodes = 0;
        lastTouch = SystemClock.elapsedRealtime();
        updateClip();
        note("unlocked");
        PcLink l = link;
        if (l != null) l.send("unlocked");
        // The page skipped every frame meanwhile: it starts again from a whole picture.
        onVideo(() -> {
            if (capture != null) capture.requestKeyFrame();
        });
        owner.changed();
    }

    /** Ends DeX on the computer: tells the page, and DeX goes back as it was. Main thread. */
    void close(String reason) {
        if (ended) return;
        ended = true;
        note("ends (" + reason + ")");
        main.removeCallbacks(graceOver);
        main.removeCallbacks(lockCheck);
        if (listening) dex.removeListener(dexListener);
        listening = false;
        releaseInput();
        PcLink l = link;
        link = null;
        if (l != null) stopped(l, reason);
        generation.incrementAndGet();
        Surface s = shownOn;
        shownOn = null;
        if (keyboard && !dex.onTv()) dex.keyboardOff();
        keyboard = false;
        new Thread(language::giveBack, "fdex-pc-language").start();
        updateClip();
        owner.transfers().cancel(this, true);
        Runnable stopAll = () -> onVideo(() -> {
            stopSound();
            if (capture != null) encoders.add(capture);
            capture = null;
            for (VideoCapture c : encoders) c.stop();
            encoders.clear();
            video.shutdown();
        });
        if (s != null) {
            dex.leaveTv(s, stopAll);
        } else {
            stopAll.run();
        }
        owner.ended(this, reason);
    }

    private void dexChanged(DexController.State state) {
        // DeX stopped, went back to the phone, or another computer or the TV took it.
        if (shownOn != null && !dex.showsOn(shownOn)) close("dex");
    }

    private static void stopped(PcLink l, String reason) {
        JSONObject m = message("stopped");
        try {
            m.put("reason", reason);
        } catch (JSONException e) {
            throw new IllegalArgumentException(e);
        }
        l.send(m);
        l.finish(PcLink.CLOSE_NORMAL, reason);
    }

    // ---- video ----

    private void resize(JSONObject m) {
        int w = m.optInt("w"), h = m.optInt("h");
        double dpr = m.optDouble("dpr", 1);
        onVideo(() -> show(w, h, dpr));
    }

    // ---- the clipboard and files ----

    /** The setting "Shared clipboard" changed. Main thread. */
    void setClip(boolean on) {
        if (ended) return;
        clipWanted = on;
        updateClip();
        PcLink l = link;
        if (l == null) return;
        JSONObject m = message("clipboard");
        try {
            m.put("on", on);
        } catch (JSONException e) {
            throw new IllegalArgumentException(e);
        }
        l.send(m);
    }

    /**
     * Watches the phone's clipboard for the computer while the setting is on, the page is there
     * and DeX is not locked on it. Main thread.
     */
    private void updateClip() {
        boolean on = !ended && clipWanted && dexShown && link != null && !locked;
        if (on == clipWatched) return;
        clipWatched = on;
        if (on) {
            dex.clipOn(clipWatcher);
        } else {
            dex.clipOff();
        }
    }

    /** A binder thread: the phone copied {@code text}; the computer's clipboard gets it too. */
    private void phoneCopied(String text) {
        PcLink l = link;
        if (ended || locked || !clipWanted || l == null || text == null) return;
        synchronized (clipLock) {
            phoneClip = text;
        }
        JSONObject m = message("clip");
        try {
            m.put("s", text);
        } catch (JSONException e) {
            throw new IllegalArgumentException(e);
        }
        l.send(m);
    }

    /** The connection's thread: the computer's text, about to be pasted in DeX, goes on the phone's clipboard. */
    private void computerCopied(String text) {
        if (!clipWanted || text.isEmpty() || text.length() > ShellClipboard.MAX_TEXT) return;
        synchronized (clipLock) {
            if (text.equals(phoneClip)) return;
        }
        // Before the paste key that follows it, which this thread injects next.
        if (!dex.setClip(text)) return;
        synchronized (clipLock) {
            phoneClip = text;
        }
    }

    /** The connection's thread: the page asks where to upload a file dropped on DeX. */
    private void put(PcLink l, JSONObject m) {
        long size = m.optLong("size", -1);
        JSONObject reply = message("put");
        try {
            reply.put("n", m.optInt("n"));
            if (size < 0) {
                reply.put("error", "bad");
            } else if (!PcInbox.fits(app, size)) {
                reply.put("error", "full");
                note("no room on the phone for a file of " + size + " bytes");
            } else {
                PcTransfers.Ticket t = owner.transfers().upload(this, address, m.optString("name"), size,
                        m.optString("type"), SystemClock.elapsedRealtime());
                reply.put("url", "/u/" + t.id);
            }
        } catch (JSONException e) {
            throw new IllegalArgumentException(e);
        }
        l.send(reply);
    }

    /**
     * Shares a file from the phone: the computer's browser downloads it at once, from
     * {@code source}, which is then the transfer's to close. False if it cannot now (no page, or
     * locked); then {@code source} is still the caller's.
     */
    boolean offer(String name, long size, String type, InputStream source) {
        PcLink l = link;
        if (ended || locked || l == null) return false;
        PcTransfers.Ticket t = owner.transfers().download(this, address, name, size, type, source,
                SystemClock.elapsedRealtime());
        JSONObject m = message("file");
        try {
            m.put("url", "/f/" + t.id);
            m.put("name", t.name);
            m.put("size", size);
        } catch (JSONException e) {
            throw new IllegalArgumentException(e);
        }
        l.send(m);
        note("shares a file of " + size + " bytes");
        return true;
    }

    /** Shares text from the phone: it goes on the computer's clipboard. False if it cannot now. */
    boolean offerText(String text) {
        PcLink l = link;
        if (ended || locked || l == null || text.isEmpty() || text.length() > ShellClipboard.MAX_TEXT) return false;
        JSONObject m = message("clip");
        try {
            m.put("s", text);
            m.put("shared", true);
        } catch (JSONException e) {
            throw new IllegalArgumentException(e);
        }
        l.send(m);
        note("shares text");
        return true;
    }

    /** The setting "Sound on the computer" changed. Main thread. */
    void setSound(boolean on) {
        soundWanted = on;
        onVideo(this::updateSound);
    }

    /** The desktop size or resolution setting changed: DeX takes it at once, in the same window. Main thread. */
    void densityChanged() {
        onVideo(() -> {
            if (capture != null) show(windowWidth, windowHeight, windowDpr);
        });
    }

    /** Runs {@code r} on the video thread, unless the session has ended (and the thread with it). */
    private void onVideo(Runnable r) {
        try {
            video.execute(r);
        } catch (RejectedExecutionException e) {
            // ended
        }
    }

    /** Video thread: DeX at the window's new size, in a new encoder if the size changed. */
    private void show(int w, int h, double dpr) {
        if (ended) return;
        windowWidth = w;
        windowHeight = h;
        windowDpr = dpr;
        PcView.Fit f = PcView.fit(w, h, dpr, Density.level(app), Resolution.lines(app, DexController.Where.PC),
                PcView.FPS);
        if (capture != null && f.equals(fit)) {
            announce(f);
            capture.requestKeyFrame();
            return;
        }
        if (capture != null && f.width() == fit.width() && f.height() == fit.height()) {
            // Only the density: the same encoder, DeX lays itself out again.
            fit = f;
            live = f;
            main.post(() -> {
                if (!ended && shownOn != null) dex.showOnPc(shownOn, f.width(), f.height(), f.dpi());
            });
            Log.i(TAG, "computer " + address + ": DeX at " + f.width() + "x" + f.height() + " " + f.dpi() + " dpi");
            return;
        }
        int gen = generation.incrementAndGet();
        rate.retarget(f.bitRate());
        VideoCapture[] self = new VideoCapture[1];
        VideoCapture c = new VideoCapture(
                (frame, length, key, captureNs, nowNs) -> sendFrame(gen, self[0], frame, length, key, captureNs),
                VideoCapture.H264, f.width(), f.height(), PcView.FPS, rate.rate(),
                reason -> main.post(() -> {
                    if (generation.get() == gen) close("encoder");
                }));
        self[0] = c;
        encoders.add(c);
        Surface surface;
        try {
            surface = c.start();
        } catch (IOException | RuntimeException e) {
            Log.w(TAG, "computer " + address + ": encoder " + f + ": " + e);
            main.post(() -> close("encoder"));
            return;
        }
        // Before the first frame, in the same queue: the page sets its decoder up for this size.
        announce(f);
        CompletableFuture<Integer> shown = new CompletableFuture<>();
        main.post(() -> {
            if (ended) {
                shown.complete(-1);
                return;
            }
            shownOn = surface;
            dex.showOnPc(surface, f.width(), f.height(), f.dpi())
                    .whenComplete((id, e) -> shown.complete(e != null || id == null ? -1 : id));
            if (!listening) {
                dex.addListener(dexListener);
                listening = true;
            }
        });
        int id;
        try {
            id = shown.get(SHOW_TIMEOUT_S, TimeUnit.SECONDS);
        } catch (Exception e) {
            id = -1;
        }
        if (id < 0) {
            Log.w(TAG, "computer " + address + ": DeX did not start: " + dex.lastError());
            main.post(() -> {
                if (generation.get() == gen) close("dex");
            });
            return;
        }
        // DeX draws into the new encoder now; the old one can go.
        VideoCapture before = capture;
        capture = c;
        fit = f;
        live = f;
        encoders.remove(c);
        if (before != null) {
            before.stop();
            encoders.remove(before);
        }
        Log.i(TAG, "computer " + address + ": DeX at " + f.width() + "x" + f.height() + " " + f.dpi() + " dpi");
        main.post(() -> {
            if (ended) return;
            dexShown = true;
            updateClip();
            if (keyboard) return;
            keyboard = true;
            dex.keyboardOn();
        });
        updateSound();
    }

    private void announce(PcView.Fit f) {
        PcLink l = link;
        if (l == null) return;
        JSONObject m = message("video");
        try {
            m.put("w", f.width());
            m.put("h", f.height());
        } catch (JSONException e) {
            throw new IllegalArgumentException(e);
        }
        l.send(m);
    }

    /** An encoder thread: one frame, after a 9-byte header (key frame flag, time stamp in µs). */
    private int sendFrame(int gen, VideoCapture c, byte[] frame, int length, boolean key, long captureNs) {
        PcLink l = link;
        if (gen != generation.get() || l == null || locked || pageHidden) return 0;
        if (waitKey) {
            if (!key) return 0;
            waitKey = false;
        }
        byte[] prefix = new byte[9];
        prefix[0] = (byte) (key ? 1 : 0);
        long us = captureNs / 1000;
        for (int i = 8; i >= 1; i--) {
            prefix[i] = (byte) us;
            us >>>= 8;
        }
        boolean queued = l.frame(prefix, frame, length, key);
        long now = SystemClock.uptimeMillis();
        (queued ? framesOut : framesDropped).incrementAndGet();
        long nowNs = System.nanoTime();
        if (lastFrameNs != 0) longestFrameGapNs.accumulateAndGet(nowNs - lastFrameNs, Math::max);
        lastFrameNs = nowNs;
        int newRate;
        synchronized (rate) {
            newRate = queued ? rate.tick(now) : rate.dropped(now);
        }
        if (newRate > 0 && c != null) {
            note(newRate / 1000 + " kbps");
            c.setBitRate(newRate);
        }
        return queued ? 0 : -1;
    }

    // ---- sound ----

    /**
     * Video thread: the sound goes to the page while it is connected, wants it, and DeX shows on
     * it; else the phone plays it again. Tells the page whether its sound now comes.
     */
    private void updateSound() {
        PcLink l = link;
        boolean on = !ended && soundWanted && pagePlays && l != null && capture != null;
        if (on == (sound != null)) return;
        if (!on) {
            stopSound();
            Log.i(TAG, "computer " + address + ": sound back on the phone");
        } else {
            ParcelFileDescriptor pcm = dex.soundOn(AudioCapture.RATE, false);
            if (pcm == null) {
                Log.w(TAG, "computer " + address + ": no sound: " + dex.lastError());
            } else {
                try {
                    sound = AudioCapture.fromShell(pcm);
                    sound.start(this::sendSound);
                    Log.i(TAG, "computer " + address + ": sound on the computer");
                } catch (IOException | RuntimeException e) {
                    Log.w(TAG, "computer " + address + ": no sound encoder: " + e);
                    sound = null;
                }
            }
        }
        JSONObject m = message("sound");
        try {
            m.put("on", sound != null);
        } catch (JSONException e) {
            throw new IllegalArgumentException(e);
        }
        if (l != null) l.send(m);
    }

    /** Video thread. Closing the pipe ends the service's capture, and the phone plays again. */
    private void stopSound() {
        if (sound == null) return;
        sound.stop();
        sound = null;
    }

    /** The sound's thread: one Opus packet, after the same header as a frame's (flags 2: sound). */
    private int sendSound(byte[] packet, int length, boolean key, long captureNs, long nowNs) {
        PcLink l = link;
        if (l == null) return -1;
        byte[] prefix = new byte[9];
        prefix[0] = 2;
        long us = captureNs / 1000;
        for (int i = 8; i >= 1; i--) {
            prefix[i] = (byte) us;
            us >>>= 8;
        }
        return l.sound(prefix, packet, length) ? 0 : -1;
    }

    // ---- input ----

    /** A pointer move, press or release at the page's spot (0..1 across the picture). */
    private void mouse(JSONObject m) {
        double cameMs = nowMs();
        PcView.Fit f = live;
        if (f == null) return;
        float x = clamp((float) m.optDouble("x", 0), f.width());
        float y = clamp((float) m.optDouble("y", 0), f.height());
        int meta = PcKeys.metaState(m.optInt("m"));
        String t = m.optString("t");
        synchronized (input) {
            lastX = x;
            lastY = y;
            switch (t) {
                case "down": {
                    int b = button(m.optInt("b"));
                    if (b < 0) {
                        keyTap(-b, meta);
                        return;
                    }
                    if (b == 0 || (buttons & b) != 0) return;  // a button DeX has no use for, or down already
                    boolean first = buttons == 0;
                    buttons |= b;
                    long now = SystemClock.uptimeMillis();
                    if (first) {
                        downTime = now;
                        motion(MotionEvent.ACTION_DOWN, 0, meta, now);
                        startDrag(cameMs);
                    }
                    motion(MotionEvent.ACTION_BUTTON_PRESS, b, meta, now);
                    break;
                }
                case "up": {
                    int b = button(m.optInt("b"));
                    if (b <= 0 || (buttons & b) == 0) return;
                    buttons &= ~b;
                    long now = SystemClock.uptimeMillis();
                    motion(MotionEvent.ACTION_BUTTON_RELEASE, b, meta, now);
                    if (buttons == 0) {
                        motion(MotionEvent.ACTION_UP, 0, meta, now);
                        endDrag(cameMs);
                    }
                    break;
                }
                default:
                    motion(buttons != 0 ? MotionEvent.ACTION_MOVE : MotionEvent.ACTION_HOVER_MOVE, 0, meta,
                            SystemClock.uptimeMillis());
                    if (buttons != 0) drag.move(m.optDouble("ts", Double.NaN), cameMs);
                    break;
            }
        }
    }

    /**
     * A browser's mouse button (MouseEvent.button) as a MotionEvent button; the back and forward
     * side buttons as minus their key code, since DeX takes those as keys; 0 for any other.
     */
    private static int button(int b) {
        switch (b) {
            case 0:
                return MotionEvent.BUTTON_PRIMARY;
            case 1:
                return MotionEvent.BUTTON_TERTIARY;
            case 2:
                return MotionEvent.BUTTON_SECONDARY;
            case 3:
                return -KeyEvent.KEYCODE_BACK;
            case 4:
                return -KeyEvent.KEYCODE_FORWARD;
            default:
                return 0;
        }
    }

    /** Wheel notches: positive {@code dy} scrolls down, positive {@code dx} right, as in a browser. */
    private void wheel(JSONObject m) {
        PcView.Fit f = live;
        if (f == null) return;
        float dx = (float) m.optDouble("dx", 0), dy = (float) m.optDouble("dy", 0);
        if (!(Math.abs(dx) <= 50 && Math.abs(dy) <= 50) || (dx == 0 && dy == 0)) return;
        synchronized (input) {
            lastX = clamp((float) m.optDouble("x", 0), f.width());
            lastY = clamp((float) m.optDouble("y", 0), f.height());
            long now = SystemClock.uptimeMillis();
            MotionEvent.PointerCoords coords = coords();
            coords.setAxisValue(MotionEvent.AXIS_VSCROLL, -dy);
            coords.setAxisValue(MotionEvent.AXIS_HSCROLL, dx);
            MotionEvent scroll = MotionEvent.obtain(now, now, MotionEvent.ACTION_SCROLL, 1,
                    new MotionEvent.PointerProperties[]{pointer()}, new MotionEvent.PointerCoords[]{coords},
                    PcKeys.metaState(m.optInt("m")), buttons, 1f, 1f, 0, 0, InputDevice.SOURCE_MOUSE, 0);
            dex.injectMotion(scroll);
            scroll.recycle();
        }
    }

    /** A key going down or up, by its place on the keyboard (KeyboardEvent.code). */
    private void key(JSONObject m) {
        int keyCode = PcKeys.keyCode(m.optString("c"));
        if (keyCode == KeyEvent.KEYCODE_UNKNOWN) return;
        // Shift only changes what a key types, and typed characters come as text with their
        // own Shift; Ctrl, Alt and the Windows key go in for DeX's shortcuts.
        if (keyCode == KeyEvent.KEYCODE_SHIFT_LEFT || keyCode == KeyEvent.KEYCODE_SHIFT_RIGHT) return;
        boolean down = m.optBoolean("d");
        int meta = PcKeys.metaState(m.optInt("m"));
        synchronized (input) {
            if (down) {
                boolean repeat = !keysDown.add(keyCode);
                injectKey(KeyEvent.ACTION_DOWN, keyCode, repeat ? 1 : 0, meta);
            } else if (keysDown.remove(keyCode)) {
                injectKey(KeyEvent.ACTION_UP, keyCode, 0, meta);
            }
        }
    }

    private void keyTap(int keyCode, int meta) {
        injectKey(KeyEvent.ACTION_DOWN, keyCode, 0, meta);
        injectKey(KeyEvent.ACTION_UP, keyCode, 0, meta);
    }

    private void injectKey(int action, int keyCode, int repeat, int meta) {
        long now = SystemClock.uptimeMillis();
        dex.injectKey(new KeyEvent(now, now, action, keyCode, repeat, meta, KeyCharacterMap.VIRTUAL_KEYBOARD, 0,
                0, InputDevice.SOURCE_KEYBOARD));
    }

    /**
     * Characters typed on the computer, in its own layout: Hebrew through the virtual keyboard,
     * once the phone's keyboard is in a language that writes them.
     */
    private void text(String s) {
        if (s.isEmpty() || s.length() > MAX_TEXT) return;
        // Outside the lock: it may wait a moment for Android, and close() takes the lock.
        language.follow(s, keyboard);
        synchronized (input) {
            TvPointer.type(app, dex, keyboard, s);
        }
    }

    /** Lets go of every button and key the computer holds down in DeX (its window lost focus, or it left). */
    void releaseInput() {
        synchronized (input) {
            long now = SystemClock.uptimeMillis();
            if (buttons != 0) {
                for (int b : new int[]{MotionEvent.BUTTON_PRIMARY, MotionEvent.BUTTON_SECONDARY,
                        MotionEvent.BUTTON_TERTIARY}) {
                    if ((buttons & b) == 0) continue;
                    buttons &= ~b;
                    motion(MotionEvent.ACTION_BUTTON_RELEASE, b, 0, now);
                }
                motion(MotionEvent.ACTION_UP, 0, 0, now);
                endDrag(nowMs());
            }
            for (int k : keysDown) injectKey(KeyEvent.ACTION_UP, k, 0, 0);
            keysDown.clear();
        }
    }

    /** Under {@link #input}: the first button went down at {@code nowMs}. */
    private void startDrag(double nowMs) {
        drag.start(nowMs);
        framesOut.set(0);
        framesDropped.set(0);
        longestFrameGapNs.set(0);
    }

    /** Under {@link #input}: the last button went up; a drag long enough to tell goes in the log. */
    private void endDrag(double nowMs) {
        PcDragStats.Drag d = drag.end(nowMs);
        if (d == null) return;
        note(d + "; video " + framesOut.get() + " frames, " + framesDropped.get() + " dropped, longest gap "
                + longestFrameGapNs.get() / 1_000_000 + " ms");
    }

    private static double nowMs() {
        return System.nanoTime() / 1e6;
    }

    /** Under {@link #input}: a mouse event at the last spot; {@code actionButton} for a press or release. */
    private void motion(int action, int actionButton, int meta, long now) {
        boolean pressed = action != MotionEvent.ACTION_HOVER_MOVE;
        MotionEvent ev = MotionEvent.obtain(pressed ? downTime : now, now, action, 1,
                new MotionEvent.PointerProperties[]{pointer()}, new MotionEvent.PointerCoords[]{coords()},
                meta, buttons, 1f, 1f, 0, 0, InputDevice.SOURCE_MOUSE, 0);
        if (actionButton != 0) {
            dex.injectButton(ev, actionButton);
        } else {
            dex.injectMotion(ev);
        }
        ev.recycle();
    }

    private static MotionEvent.PointerProperties pointer() {
        MotionEvent.PointerProperties props = new MotionEvent.PointerProperties();
        props.id = 0;
        props.toolType = MotionEvent.TOOL_TYPE_MOUSE;
        return props;
    }

    private MotionEvent.PointerCoords coords() {
        MotionEvent.PointerCoords coords = new MotionEvent.PointerCoords();
        coords.x = lastX;
        coords.y = lastY;
        coords.pressure = buttons != 0 ? 1f : 0f;
        return coords;
    }

    private static float clamp(float v, int size) {
        if (!(v >= 0)) return 0;  // also NaN
        return Math.min(size - 1, v * size);
    }
}
