package com.stastyle.fdex;

import android.annotation.SuppressLint;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArraySet;

import javax.net.ssl.SSLContext;

/**
 * DeX on a computer: the phone's web server, off until the user starts it, and who may use it.
 * A computer gets in with the PIN the phone shows (new on every start and after every use, see
 * PcGate) and the user's Allow on the phone; then, for this run of the server, it comes back
 * after a drop without either. One computer at a time. The server listens on a random port, a new
 * one on every start and once a day (see PcPort). It stops with Stop, and by itself once the phone
 * has been locked a long while with no one using DeX from the computer. While a computer shows
 * DeX, the share sheet offers "Send to computer" (see PcSendActivity). Main thread.
 */
final class PcController {

    enum State {
        /** No server. */
        OFF,
        /** The server waits for a computer (or the user's answer about one). */
        WAITING,
        /** A computer shows DeX (or has a moment to come back after a drop). */
        ON
    }

    interface Listener {
        /** Also called when the PIN, the computer or its connection changes. */
        void onPcStateChanged(State state);
    }

    /** The server could not start (no free port, no certificate). */
    static final String SERVER_FAILED = "pc_server";
    /** {@link #lastError}: stopped, left on with the phone locked. */
    static final String IDLE = "pc_idle";
    /** The user has this long to answer "Allow …?". */
    static final long ASK_TIMEOUT_MS = 60_000;
    /** Waiting for a computer with the phone locked this long: stop. */
    static final long IDLE_WAITING_MS = 10 * 60_000;
    /** A computer that has not touched DeX this long, with the phone locked as long: stop. */
    static final long IDLE_ON_MS = 30 * 60_000;
    /** The setting "Sound on the computer" (CastController's preferences): off leaves the sound on the phone. */
    static final String PREF_SOUND = "pc_sound";
    /** The setting "Shared clipboard" (CastController's preferences): text copied on one side pastes on the other. */
    static final String PREF_CLIP = "pc_clip";
    /** How often the addresses are looked at while waiting: Wi-Fi, a hotspot or a cable comes and goes. */
    private static final long ADDRESS_CHECK_MS = 3000;
    private static final String TAG = FdexDisplayService.TAG;

    @SuppressLint("StaticFieldLeak") // holds the application context only
    private static PcController instance;

    static synchronized PcController get(Context context) {
        if (instance == null) instance = new PcController(context.getApplicationContext());
        return instance;
    }

    /** One page's WebSocket, from its hello until it is admitted (and then on, to send it input). */
    private static final class Visitor {
        final PcLink link;
        final JSONObject hello;
        /** The latest window size, from the hello or a size message since. */
        volatile JSONObject size;
        /** The browser can play the phone's sound (from the hello). */
        final boolean sound;
        /** Set once admitted. */
        volatile PcSession session;

        Visitor(PcLink link, JSONObject hello) {
            this.link = link;
            this.hello = hello;
            this.size = hello;
            this.sound = hello.optBoolean("sound");
        }
    }

    private final Context app;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final CopyOnWriteArraySet<Listener> listeners = new CopyOnWriteArraySet<>();
    private final SecureRandom random = new SecureRandom();
    private final PcTransfers transfers = new PcTransfers(random);
    private final PcServer.Hooks hooks = new PcServer.Hooks() {
        @Override
        public void serve(PcLink link) {
            PcController.this.serve(link);
        }

        @Override
        public String receive(PcTransfers.Ticket t, InputStream in, long length) {
            return PcController.this.receive(t, in, length);
        }
    };
    /** "Send to computer" is in the share sheet. */
    private boolean sharing;

    private volatile State state = State.OFF;
    private PcGate gate;
    private PcServer server;
    /** Counts starts, so a slow start's server is dropped once stopped or started again. */
    private int run;
    private PcSession session;
    /** The computer the phone is asking about; null when not asking. */
    private Visitor asking;
    private String lastError;
    /** When the computer showing DeX began to (elapsedRealtime). */
    private long since;
    /** When the phone was last found locked (0 while it is in use). */
    private long lockedSince;
    private volatile long lastInput;
    /** When the server began to listen on its port (elapsedRealtime). */
    private long portSince;
    /** A new server is opening, to move to. */
    private boolean moving;

    private final Runnable askTimeout = () -> answer(false);
    /** The addresses last shown, to tell the screen and the notification when they change. */
    private List<String> shownUrls = new ArrayList<>();
    private final Runnable addressCheck = new Runnable() {
        @Override
        public void run() {
            if (state != State.WAITING) return;
            if (!urls().equals(shownUrls)) notifyListeners();
            main.postDelayed(this, ADDRESS_CHECK_MS);
        }
    };

    private PcController(Context app) {
        this.app = app;
        // Left on if the app was gone while a computer showed DeX.
        PcSendActivity.offer(app, false);
    }

    State state() {
        return state;
    }

    boolean isActive() {
        return state != State.OFF;
    }

    void addListener(Listener l) {
        listeners.add(l);
    }

    void removeListener(Listener l) {
        listeners.remove(l);
    }

    /** Why the server last stopped on its own or failed to start; null if it did not. */
    String lastError() {
        return lastError;
    }

    /** Forgets the last failure: the user has seen it and moved on. */
    void clearError() {
        lastError = null;
    }

    /** When the computer showing DeX began to (elapsedRealtime); 0 if none does. */
    long since() {
        return session != null ? since : 0;
    }

    /** True while the phone's sound plays in the computer's browser, with the phone silent. */
    boolean soundThere() {
        PcSession s = session;
        return s != null && s.soundPlaying();
    }

    /** The port, once the server listens; 0 before. */
    int port() {
        return server != null ? server.port() : 0;
    }

    /** The addresses a computer can open, the likeliest first; empty while starting or off any local network. */
    List<String> urls() {
        List<String> out = new ArrayList<>();
        int port = port();
        if (port == 0) return out;
        for (PcAccess.Local l : PcAccess.addresses()) {
            out.add("https://" + l.address().getHostAddress() + ":" + port);
        }
        return out;
    }

    /** The address to show; null while starting or off any local network. */
    String url() {
        List<String> u = urls();
        return u.isEmpty() ? null : u.get(0);
    }

    /** The PIN to type on the computer, as "482 913"; null when off. */
    String pin() {
        return gate != null ? gate.shownPin() : null;
    }

    /** Too many wrong PINs: no one gets in until the server starts again. */
    boolean locked() {
        return gate != null && gate.locked();
    }

    /** The computer the phone is asking about; null if none. */
    String askingAbout() {
        return asking != null ? asking.link.address : null;
    }

    /** The computer showing DeX; null if none. */
    String computer() {
        return session != null ? session.address : null;
    }

    /** The desktop size or resolution setting changed: the computer showing DeX takes it at once. */
    void densityChanged() {
        PcSession s = session;
        if (s != null) s.densityChanged();
    }

    /** True if the phone's sound is to play on the computer. */
    static boolean soundOn(Context c) {
        return CastController.prefs(c).getBoolean(PREF_SOUND, true);
    }

    /** The setting "Sound on the computer" changed: the computer showing DeX takes it at once. */
    void soundChanged() {
        PcSession s = session;
        if (s != null) s.setSound(soundOn(app));
    }

    /** True if text copied on the phone or the computer pastes on the other. */
    static boolean clipOn(Context c) {
        return CastController.prefs(c).getBoolean(PREF_CLIP, true);
    }

    /** The setting "Shared clipboard" changed: the computer showing DeX takes it at once. */
    void clipChanged() {
        PcSession s = session;
        if (s != null) s.setClip(clipOn(app));
    }

    PcTransfers transfers() {
        return transfers;
    }

    /** A file the phone shares with the computer. */
    record Outgoing(String name, long size, String type, InputStream source) {
    }

    /** True while the computer showing DeX can take files: connected, and not locked. */
    boolean canShare() {
        PcSession s = session;
        return s != null && s.connected() && !s.locked();
    }

    /**
     * Shares {@code files} with the computer showing DeX: its browser downloads them at once.
     * How many went, the first ones; the sources of the others are still the caller's.
     */
    int send(List<Outgoing> files) {
        PcSession s = session;
        int n = 0;
        while (s != null && n < files.size()) {
            Outgoing f = files.get(n);
            if (!s.offer(f.name(), f.size(), f.type(), f.source())) break;
            n++;
        }
        return n;
    }

    /** Shares text with the computer showing DeX: it goes on the computer's clipboard. */
    boolean sendText(String text) {
        PcSession s = session;
        return s != null && s.offerText(text);
    }

    /** True while the computer showing DeX is connected (not in a drop's grace time). */
    boolean connected() {
        return session != null && session.connected();
    }

    /** Starts the server, on a new random port with a new PIN. */
    void start() {
        if (state != State.OFF) return;
        lastError = null;
        gate = new PcGate(random);
        lockedSince = 0;
        lastInput = SystemClock.elapsedRealtime();
        int me = ++run;
        setState(State.WAITING);
        PcService.start(app);
        new Thread(() -> {
            PcServer s = openServer();
            main.post(() -> {
                if (s == null) {
                    if (run == me) end(SERVER_FAILED);
                    return;
                }
                if (run != me || state == State.OFF) {
                    s.close();
                    return;
                }
                server = s;
                portSince = SystemClock.elapsedRealtime();
                s.start();
                notifyListeners();
            });
        }, "fdex-pc-start").start();
    }

    /** A server on a new random port, not yet taking connections; null if it cannot. Not the main thread. */
    private PcServer openServer() {
        try {
            PcCert.Identity id = PcCert.load(new File(app.getFilesDir(), "pc"), random);
            SSLContext tls = PcCert.tls(id);
            PcServer s = new PcServer(app, tls, transfers, hooks);
            Log.i(TAG, "computer server certificate " + id.fingerprint());
            return s;
        } catch (IOException | java.security.GeneralSecurityException | RuntimeException e) {
            Log.w(TAG, "computer server: " + e);
            return null;
        }
    }

    /**
     * Called now and then (see PcService): once a day the server moves to a new port, at a
     * moment the computer is left alone, and a computer showing DeX follows it there.
     */
    void checkPort() {
        if (state == State.OFF || server == null || moving || asking != null) return;
        if (session != null && !session.connected()) return;  // it could not follow
        if (transfers.running()) return;  // a file on its way would break off
        long now = SystemClock.elapsedRealtime();
        if (PcPort.moveNow(now - portSince, now - lastInput)) movePort();
    }

    /**
     * Moves the server to a new random port: every computer needs a new PIN there, but the one
     * showing DeX follows with a new token and goes on.
     */
    private void movePort() {
        moving = true;
        int me = run;
        new Thread(() -> {
            PcServer s = openServer();
            main.post(() -> {
                moving = false;
                if (s == null) return;  // tried again in a minute
                if (run != me || state == State.OFF || asking != null) {
                    s.close();
                    return;
                }
                PcServer old = server;
                server = s;
                portSince = SystemClock.elapsedRealtime();
                s.start();
                PcSession ss = session;
                String token = gate.renew(ss != null ? ss.address : null);
                if (ss != null) ss.move(s.port(), token);
                if (old != null) old.close();
                Log.i(TAG, "computer server moved to port " + s.port());
                notifyListeners();
            });
        }, "fdex-pc-move").start();
    }

    /** Stops the server; DeX leaves the computer, and every computer needs a new PIN. */
    void stop() {
        end(null);
    }

    private void end(String reason) {
        if (state == State.OFF) return;
        Log.i(TAG, "computer server stops" + (reason != null ? " (" + reason + ")" : ""));
        run++;
        lastError = reason;
        if (asking != null) {
            refuse(asking.link, "stopped");
            asking = null;
            main.removeCallbacks(askTimeout);
            PcService.cancelAsk(app);
        }
        PcSession s = session;
        session = null;
        if (s != null) s.close("stopped");
        transfers.cancelAll();
        if (server != null) server.close();
        server = null;
        if (gate != null) gate.forgetAll();
        gate = null;
        setState(State.OFF);
    }

    /** The user's answer to "Allow … to control DeX?". */
    void answer(boolean allow) {
        Visitor v = asking;
        if (v == null) return;
        asking = null;
        main.removeCallbacks(askTimeout);
        PcService.cancelAsk(app);
        Log.i(TAG, "computer " + v.link.address + (allow ? " allowed" : " refused"));
        if (state == State.OFF || v.link.closed()) {
            notifyListeners();
            return;
        }
        if (!allow) {
            refuse(v.link, "refused");
            notifyListeners();
            return;
        }
        begin(v, gate.issue(v.link.address), false);
    }

    /** True while DeX is hidden on the computer until its lock code is typed there. */
    boolean computerLocked() {
        return session != null && session.locked();
    }

    /** The lock code or its minutes changed on the phone: the computer showing DeX takes it at once. */
    void lockChanged() {
        PcSession s = session;
        if (s != null) s.lockChanged();
        notifyListeners();
    }

    /** Too many wrong lock codes on {@code s}'s computer: it does not come back without a new PIN. */
    void lockedOut(PcSession s) {
        Log.w(TAG, "computer " + s.address + ": wrong lock codes, out");
        if (gate != null) gate.forget(s.address);
    }

    /** The computer moved its mouse or typed. Any thread. */
    void touched() {
        lastInput = SystemClock.elapsedRealtime();
    }

    /** A session's connection came or went. */
    void changed() {
        notifyListeners();
    }

    /** Called now and then (see PcService): stops a server left on with the phone locked. */
    void checkIdle(boolean phoneLocked) {
        if (state == State.OFF) return;
        long now = SystemClock.elapsedRealtime();
        if (!phoneLocked) {
            lockedSince = 0;
            return;
        }
        if (lockedSince == 0) lockedSince = now;
        long limit = state == State.ON ? IDLE_ON_MS : IDLE_WAITING_MS;
        if (now - lockedSince >= limit && now - lastInput >= limit) {
            Log.i(TAG, "computer server idle with the phone locked");
            end(IDLE);
        }
    }

    /** A session ended (DeX stopped, the page left, a drop's grace ran out). */
    void ended(PcSession s, String reason) {
        if (session != s) return;
        session = null;
        if (state == State.ON) setState(State.WAITING);
    }

    // ---- the connection's thread ----

    /** A file dropped on DeX in the computer's browser, saved in Download/F-Dex; the name it got, or null. */
    private String receive(PcTransfers.Ticket t, InputStream in, long length) {
        try {
            PcInbox.Saved saved = PcInbox.save(app, t, in, length);
            Log.i(TAG, "computer " + t.address + ": saved a file of " + length + " bytes");
            PcInbox.notify(app, saved);
            return saved.name();
        } catch (IOException | RuntimeException e) {
            Log.w(TAG, "computer " + t.address + ": file not saved: " + e);
            return null;
        }
    }

    /** A page's WebSocket: its hello, then its messages until it closes. */
    private void serve(PcLink link) {
        link.start();
        Visitor v = null;
        boolean bye = false;
        try {
            JSONObject hello = link.next();
            if (hello == null) return;
            if (!"hello".equals(hello.optString("t"))) {
                link.finish(PcLink.CLOSE_POLICY, "hello first");
                return;
            }
            Visitor visitor = new Visitor(link, hello);
            v = visitor;
            main.post(() -> admit(visitor));
            for (JSONObject m; (m = link.next()) != null; ) {
                String t = m.optString("t");
                if ("bye".equals(t)) {
                    bye = true;
                    break;
                }
                if ("ping".equals(t)) {
                    JSONObject pong = PcSession.message("pong");
                    pong.put("n", m.optLong("n"));
                    link.send(pong);
                    continue;
                }
                PcSession s = visitor.session;
                if (s != null) {
                    s.message(link, m);
                } else if ("size".equals(t)) {
                    visitor.size = m;
                }
            }
        } catch (IOException | JSONException e) {
            if (!link.closed()) Log.i(TAG, "computer " + link.address + ": " + e);
        } finally {
            link.close();
            if (v != null) {
                Visitor gone = v;
                boolean said = bye;
                main.post(() -> left(gone, said));
            }
        }
    }

    // ---- the main thread's ----

    private void admit(Visitor v) {
        PcLink link = v.link;
        String address = link.address;
        if (state == State.OFF || gate == null || link.closed()) {
            link.close();
            return;
        }
        if (gate.locked()) {
            refuse(link, "locked");
            return;
        }
        String token = v.hello.optString("token", "");
        if (!token.isEmpty() && gate.valid(token, address)) {
            if (session != null && session.address.equals(address)) {
                v.session = session;
                session.attach(link, token, v.size, v.sound);
                notifyListeners();
            } else if (session == null && asking == null) {
                // Back after DeX left it, with no one's Allow this time: behind the lock code, if set.
                begin(v, token, true);
            } else {
                refuse(link, "busy");
            }
            return;
        }
        if ((session != null && !session.address.equals(address)) || asking != null) {
            refuse(link, "busy");
            return;
        }
        String pin = v.hello.optString("pin", "");
        if (pin.isEmpty()) {
            refuse(link, "pin");
            return;
        }
        switch (gate.check(pin)) {
            case LOCKED:
                Log.w(TAG, "computer " + address + ": wrong PIN, locked");
                refuse(link, "locked");
                notifyListeners();
                return;
            case WRONG:
                Log.i(TAG, "computer " + address + ": wrong PIN");
                JSONObject denied = PcSession.message("denied");
                try {
                    denied.put("left", gate.left());
                } catch (JSONException e) {
                    throw new IllegalArgumentException(e);
                }
                link.send(denied);
                link.finish(PcLink.CLOSE_POLICY, "denied");
                return;
            case OK:
            default:
                break;
        }
        notifyListeners();  // the PIN was spent; a new one shows
        if (session != null) {
            // The computer showing DeX, in a new tab or browser: it already has the user's yes.
            v.session = session;
            session.attach(link, gate.issue(address), v.size, v.sound);
            notifyListeners();
            return;
        }
        asking = v;
        link.send("asking");
        main.postDelayed(askTimeout, ASK_TIMEOUT_MS);
        PcService.ask(app, address);
        notifyListeners();
    }

    private void begin(Visitor v, String token, boolean locked) {
        PcSession s = new PcSession(app, this, v.link.address, locked);
        session = s;
        v.session = s;
        lastInput = SystemClock.elapsedRealtime();
        since = lastInput;
        s.attach(v.link, token, v.size, v.sound);
        setState(State.ON);
    }

    /** The page's socket closed; {@code bye} if the page said it is leaving for good. */
    private void left(Visitor v, boolean bye) {
        if (asking == v) {
            asking = null;
            main.removeCallbacks(askTimeout);
            PcService.cancelAsk(app);
            notifyListeners();
        }
        PcSession s = v.session;
        if (s != null && s == session) {
            s.lost(v.link, bye);
        } else if (s == null && bye && session != null && gate != null
                && session.address.equals(v.link.address)
                && gate.valid(v.hello.optString("token", ""), v.link.address)) {
            // Disconnect while the page was reconnecting: its bye came before it was let back in.
            session.close("bye");
        }
    }

    /** Tells the page why it cannot come in ("pin", "locked", "busy", "refused", "stopped"), and closes. */
    private static void refuse(PcLink link, String why) {
        link.send(why);
        link.finish(PcLink.CLOSE_POLICY, why);
    }

    private void setState(State s) {
        state = s;
        main.removeCallbacks(addressCheck);
        if (s == State.WAITING) main.postDelayed(addressCheck, ADDRESS_CHECK_MS);
        if (sharing != (s == State.ON)) {
            sharing = s == State.ON;
            PcSendActivity.offer(app, sharing);
        }
        notifyListeners();
    }

    private void notifyListeners() {
        shownUrls = urls();
        for (Listener l : listeners) l.onPcStateChanged(state);
    }
}
