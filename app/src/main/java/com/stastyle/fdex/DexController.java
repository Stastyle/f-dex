package com.stastyle.fdex;

import android.annotation.SuppressLint;
import android.content.ComponentName;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.service.quicksettings.TileService;
import android.util.Log;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.Surface;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArraySet;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/**
 * The app-side state of the DeX display, shared by the activity, the tile, the foreground
 * service and casting. Binder calls that touch the display run in order on one worker thread;
 * state changes and listener callbacks happen on the main thread.
 *
 * <p>The display draws into the activity's surface on the phone, or into the cast's video
 * encoder while DeX is on the TV, or into a computer's (see PcController) while it is in a
 * browser there, or into the car's screen (see CarScreen) while it is in Android Auto; the TV,
 * the computer or the car wins while it lasts, the one that came last.
 */
final class DexController {

    enum State { OFF, CONNECTING, ON }

    interface Listener {
        /** Also called when DeX moves between the phone and the TV. */
        void onDexStateChanged(State state);
    }

    /** Where the desktop is shown. */
    enum Where { PHONE, TV, PC, CAR }

    /** A surface for the display to draw into, at its size and density, and whose it is. */
    private record Sink(Surface surface, int width, int height, int dpi, Where where) {
        Sink(Surface surface, int width, int height, int dpi) {
            this(surface, width, height, dpi, Where.PHONE);
        }
    }

    private static final Sink NOWHERE = new Sink(null, 0, 0, 0);
    private static final String TAG = FdexDisplayService.TAG;

    @SuppressLint("StaticFieldLeak") // holds the application context only
    private static DexController instance;

    static synchronized DexController get(Context context) {
        if (instance == null) instance = new DexController(context.getApplicationContext());
        return instance;
    }

    private final Context app;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> new Thread(r, "fdex-link"));
    /** The surface the display draws into; the worker's. */
    private Surface drawing;
    private final CopyOnWriteArraySet<Listener> listeners = new CopyOnWriteArraySet<>();
    private final ShizukuLink shizuku;

    // Read by the computer's input thread too (see PcSession).
    private volatile State state = State.OFF;
    private volatile IFdexDisplay link;
    private int displayId = -1;
    private String lastError;
    /** When DeX came to where it is shown now (elapsedRealtime). */
    private long since;
    /** The activity's surface; NOWHERE while the activity is not on screen. */
    private Sink screen = NOWHERE;
    /** The cast's video encoder while DeX is on the TV, or a computer's, or the car's screen; null otherwise. */
    private volatile Sink tv;
    /** DeX was started for the TV (or a computer, or the car), so it ends when that does. */
    private boolean forTv;
    /** The pending {@link #showOnTv} result while the display starts. */
    private CompletableFuture<Integer> tvShown;
    /** The touchpad's pointer while DeX is on the TV. */
    private TvPointer pointer;

    private DexController(Context app) {
        this.app = app;
        this.shizuku = new ShizukuLink(app);
    }

    State state() {
        return state;
    }

    boolean isActive() {
        return state != State.OFF;
    }

    /** True while the desktop is shown on the TV instead of the phone. */
    boolean onTv() {
        return where() == Where.TV;
    }

    /** True while the desktop is shown on a computer instead of the phone. */
    boolean onPc() {
        return where() == Where.PC;
    }

    /** True while the desktop is shown on the car's screen instead of the phone. */
    boolean inCar() {
        return where() == Where.CAR;
    }

    /** Where the desktop is shown: on the phone unless the TV, a computer or the car has it. */
    Where where() {
        Sink t = tv;
        return t != null ? t.where() : Where.PHONE;
    }

    /** True while the desktop draws into {@code s} (a cast's or a computer's encoder, the car's screen). */
    boolean showsOn(Surface s) {
        Sink t = tv;
        return t != null && t.surface() == s;
    }

    int displayId() {
        return displayId;
    }

    /** The pointer the touchpad drives while DeX is on the TV; null otherwise. */
    TvPointer pointer() {
        return pointer;
    }

    /** Why the last start failed or the display went away; null if it did not. */
    String lastError() {
        return lastError;
    }

    /** Forgets the last failure: the user has seen it and moved on. */
    void clearError() {
        lastError = null;
    }

    /** When DeX came to where it is shown now (elapsedRealtime); 0 while it is off. */
    long since() {
        return state == State.ON ? since : 0;
    }

    /** The desktop's width, height and density where it is shown now; null while off or out of sight. */
    int[] shownSize() {
        Sink s = sink();
        if (state != State.ON || s.surface() == null || s.width() == 0) return null;
        return new int[]{s.width(), s.height(), s.dpi()};
    }

    void addListener(Listener l) {
        listeners.add(l);
    }

    void removeListener(Listener l) {
        listeners.remove(l);
    }

    private Sink sink() {
        return tv != null ? tv : screen;
    }

    /** The activity's surface is ready (or changed size): connect, create or re-attach the display. */
    void attach(Surface s, int w, int h, int density) {
        screen = new Sink(s, w, h, density);
        if (tv != null) return; // the TV has the display; the activity hands over to the touchpad
        switch (state) {
            case ON:
                push(link, screen);
                break;
            case CONNECTING:
                break; // the pending start picks up the latest surface
            case OFF:
                connect();
                break;
        }
    }

    /**
     * The desktop size or a resolution setting changed: DeX on the TV, in the car or on a computer
     * takes it at once; on the phone it applies when the activity's surface is attached again.
     */
    void densityChanged() {
        Sink t = tv;
        if (t == null) return;
        if (t.where() == Where.PC) {
            // A computer's density comes from its window's size (see PcView).
            PcController.get(app).densityChanged();
            return;
        }
        int dpi;
        if (t.where() == Where.TV) {
            dpi = Density.tvDpi(app);
        } else if (t.where() == Where.CAR) {
            dpi = Density.carDpi(app, t.width(), t.height());
        } else {
            return;
        }
        Log.i(TAG, "desktop size in the " + name(t.where()) + ": " + dpi + " dpi");
        tv = new Sink(t.surface(), t.width(), t.height(), dpi, t.where());
        if (state == State.ON && link != null) push(link, tv);
    }

    /** The activity's surface is going away: detach before it is destroyed (waits briefly). */
    void detach() {
        screen = NOWHERE;
        if (tv != null || state != State.ON || link == null) return;
        try {
            push(link, NOWHERE).get(1, TimeUnit.SECONDS);
        } catch (Exception e) {
            Log.w(TAG, "detach wait: " + e);
        }
    }

    private Future<?> push(IFdexDisplay l, Sink to) {
        int ime = imePolicy(to);
        return worker.submit(() -> {
            try {
                if (to.where() != Where.PHONE && to.surface() != null && to.surface() == drawing) {
                    // Only the size or density (the desktop size setting): the same surface again
                    // would leave the display drawing nothing. Not the phone's: its view keeps one
                    // Surface object for every surface it makes.
                    l.resize(to.width(), to.height(), to.dpi());
                } else {
                    drawing = null;
                    l.setSurface(to.surface(), to.width(), to.height(), to.dpi());
                    drawing = to.surface();
                }
                l.setImePolicy(ime);
            } catch (Exception e) {
                Log.w(TAG, "setSurface failed: " + e);
            }
        });
    }

    /**
     * On the TV or in the car, a text field in DeX brings up the phone's keyboard, as the
     * touchpad's does, instead of one there that nothing can type on; on the phone it shows
     * inside DeX.
     */
    private int imePolicy(Sink to) {
        if (to != tv) return FdexDisplayService.IME_LOCAL;
        // A computer has its own keyboard; DeX shows none.
        return to.where() == Where.PC ? FdexDisplayService.IME_HIDE : FdexDisplayService.IME_ON_PHONE;
    }

    /**
     * Moves DeX to the TV (starting it if needed): the display draws into the cast's video
     * encoder at {@code w} x {@code h}, and the phone's screen is the phone's again. Completes
     * with the display id once the display draws there, or -1 if DeX did not start.
     */
    CompletableFuture<Integer> showOnTv(Surface s, int w, int h, int density) {
        return show(new Sink(s, w, h, density, Where.TV));
    }

    /**
     * Moves DeX into a computer's video encoder, as {@link #showOnTv} into a cast's; also when the
     * computer's window changed size, with a new encoder. No pointer: the computer's mouse goes
     * in as injected events at the spot it points to, and its own pointer shows there.
     */
    CompletableFuture<Integer> showOnPc(Surface s, int w, int h, int density) {
        return show(new Sink(s, w, h, density, Where.PC));
    }

    /**
     * Moves DeX onto the car's screen, as {@link #showOnTv} onto the TV; also when that screen
     * changed size. No pointer: a tap on the car's screen goes in as a touch where it was.
     */
    CompletableFuture<Integer> showInCar(Surface s, int w, int h, int density) {
        return show(new Sink(s, w, h, density, Where.CAR));
    }

    private CompletableFuture<Integer> show(Sink to) {
        if (tvShown != null) tvShown.complete(-1);
        tvShown = null;
        if (to.where() != Where.TV) hidePointer();
        if (tv == null || tv.where() != to.where()) since = SystemClock.elapsedRealtime();
        tv = to;
        CompletableFuture<Integer> shown = new CompletableFuture<>();
        switch (state) {
            case ON:
                push(link, tv);
                int id = displayId;
                worker.execute(() -> shown.complete(id));
                newPointer();
                notifyListeners();
                break;
            case CONNECTING:
                tvShown = shown;
                notifyListeners();
                break;
            case OFF:
                forTv = true;
                tvShown = shown;
                connect();
                break;
        }
        return shown;
    }

    /**
     * The cast (or computer, or car) that showed DeX on {@code s} is over: DeX ends too if it started it, or goes
     * on off screen (the notification brings it back to the phone). {@code done} runs on the
     * worker once the display has let go of {@code s}, so the encoder can be released.
     */
    void leaveTv(Surface s, Runnable done) {
        if (tv == null || tv.surface() != s) {
            done.run();
            return;
        }
        Log.i(TAG, "DeX leaves the " + name(tv.where()));
        hidePointer();
        tv = null;
        since = SystemClock.elapsedRealtime();
        if (tvShown != null) tvShown.complete(-1);
        tvShown = null;
        if (forTv) {
            stop();
        } else {
            if (state == State.ON && link != null) push(link, screen);
            notifyListeners();
        }
        worker.execute(done);
    }

    /**
     * The car's screen {@code s} is going away while DeX stays in the car (another app is on the
     * car's screen): the display lets go of it, and the desktop runs on unseen until the car
     * shows it again. Waits briefly, as {@link #detach}, since the surface is released next.
     */
    void parkInCar(Surface s) {
        Sink t = tv;
        if (t == null || t.surface() != s) return;
        tv = new Sink(null, t.width(), t.height(), t.dpi(), Where.CAR);
        if (state != State.ON || link == null) return;
        try {
            push(link, tv).get(1, TimeUnit.SECONDS);
        } catch (Exception e) {
            Log.w(TAG, "park wait: " + e);
        }
    }

    /** DeX leaves the car (Android Auto ended), as {@link #leaveTv} leaves the TV. */
    void leaveCar() {
        Sink t = tv;
        if (t != null && t.where() == Where.CAR) leaveTv(t.surface(), () -> {});
    }

    /** Releases the display (its windows move to the phone screen) and ends the session. */
    void stop() {
        if (state == State.OFF) return;
        Log.i(TAG, "stop");
        lastError = null;
        end();
    }

    /**
     * A mouse button's press or release (ACTION_BUTTON_PRESS or ACTION_BUTTON_RELEASE) for
     * {@code actionButton}, which the public MotionEvent cannot carry; the service sets it.
     */
    void injectButton(MotionEvent ev, int actionButton) {
        IFdexDisplay l = link;
        if (state != State.ON || l == null) return;
        try {
            l.injectButton(ev, actionButton);
        } catch (Exception e) {
            Log.w(TAG, "injectButton failed: " + e);
        }
    }

    void injectMotion(MotionEvent ev) {
        IFdexDisplay l = link;
        if (state != State.ON || l == null) return;
        try {
            l.injectMotion(ev);
        } catch (Exception e) {
            Log.w(TAG, "injectMotion failed: " + e);
        }
    }

    /**
     * The windows of apps on the desktop, the front one first: left, top, right, bottom and 1 if
     * focused (else 0) for each; null if DeX is not on or the service cannot tell. Asks the
     * service and waits for it, a few milliseconds.
     */
    int[] appWindows() {
        IFdexDisplay l = link;
        if (state != State.ON || l == null) return null;
        try {
            return l.appWindows();
        } catch (Exception e) {
            Log.w(TAG, "appWindows failed: " + e);
            return null;
        }
    }

    void mouseReport(int buttons, int dx, int dy, int wheel, int pan) {
        IFdexDisplay l = link;
        if (state != State.ON || l == null) return;
        try {
            l.mouseReport(buttons, dx, dy, wheel, pan);
        } catch (Exception e) {
            Log.w(TAG, "mouseReport failed: " + e);
        }
    }

    /**
     * Has the service read the phone's touchscreen for the touchpad, below Android's input filter
     * (see TouchScreen), until {@link #touchOff}. Without it the touchpad uses its own touches.
     */
    void touchOn(IFdexTouch to) {
        IFdexDisplay l = link;
        if (state != State.ON || l == null) return;
        worker.execute(() -> {
            try {
                if (!l.touchOn(to)) Log.w(TAG, "touchscreen not read, the touchpad uses its own touches: " + l.lastError());
            } catch (Exception e) {
                Log.w(TAG, "touchOn failed: " + e);
            }
        });
    }

    void touchOff() {
        IFdexDisplay l = link;
        if (l == null) return;
        worker.execute(() -> {
            try {
                l.touchOff();
            } catch (Exception e) {
                Log.w(TAG, "touchOff failed: " + e);
            }
        });
    }

    /**
     * Tells {@code to} the text the phone copies (see ShellClipboard), never a sensitive clip,
     * until {@link #clipOff}.
     */
    void clipOn(IFdexClip to) {
        IFdexDisplay l = link;
        if (state != State.ON || l == null) return;
        worker.execute(() -> {
            try {
                if (!l.clipOn(to)) Log.w(TAG, "clipboard not shared: " + l.lastError());
            } catch (Exception e) {
                Log.w(TAG, "clipOn failed: " + e);
            }
        });
    }

    void clipOff() {
        IFdexDisplay l = link;
        if (l == null) return;
        worker.execute(() -> {
            try {
                l.clipOff();
            } catch (Exception e) {
                Log.w(TAG, "clipOff failed: " + e);
            }
        });
    }

    /** Puts text on the phone's clipboard; false if it could not. Waits for the service. */
    boolean setClip(String text) {
        IFdexDisplay l = link;
        if (state != State.ON || l == null) return false;
        try {
            if (l.setClipText(text)) return true;
            Log.w(TAG, "clip not set: " + l.lastError());
        } catch (Exception e) {
            Log.w(TAG, "setClip failed: " + e);
        }
        return false;
    }

    /**
     * Switches the phone's keyboard to another of its languages (an InputMethodSubtype's hash
     * code); false if it could not. Waits for the service.
     */
    boolean setKeyboardLanguage(int subtype) {
        IFdexDisplay l = link;
        if (state != State.ON || l == null) return false;
        try {
            if (l.setKeyboardLanguage(subtype)) return true;
            Log.w(TAG, "keyboard language not set: " + l.lastError());
        } catch (Exception e) {
            Log.w(TAG, "setKeyboardLanguage failed: " + e);
        }
        return false;
    }

    /**
     * The phone's sound as the service captures it (see ShellSound), for a cast that can then do
     * without the screen capture: 16-bit stereo PCM at {@code rate} until the pipe is closed; null
     * if DeX is not on or Android refused. Waits for the service, so not on the main thread.
     */
    ParcelFileDescriptor soundOn(int rate) {
        return soundOn(rate, true);
    }

    /** As {@link #soundOn(int)}; the phone plays the sound too only if {@code onPhoneToo}. */
    ParcelFileDescriptor soundOn(int rate, boolean onPhoneToo) {
        IFdexDisplay l = link;
        if (state != State.ON || l == null) return null;
        try {
            return worker.submit(() -> {
                ParcelFileDescriptor pcm = l.soundCapture(rate, onPhoneToo);
                if (pcm == null) Log.w(TAG, "no sound from the service: " + l.lastError());
                return pcm;
            }).get(5, TimeUnit.SECONDS);
        } catch (Exception e) {
            Log.w(TAG, "soundOn failed: " + e);
            return null;
        }
    }

    void injectKey(KeyEvent ev) {
        IFdexDisplay l = link;
        if (state != State.ON || l == null) return;
        try {
            l.injectKey(ev);
        } catch (Exception e) {
            Log.w(TAG, "injectKey failed: " + e);
        }
    }

    /** Plugs in the virtual keyboard (see VirtualKeyboard) for what injected keys cannot type. */
    void keyboardOn() {
        IFdexDisplay l = link;
        if (state != State.ON || l == null) return;
        worker.execute(() -> {
            try {
                if (!l.keyboardOn()) Log.w(TAG, "no virtual keyboard, English only: " + l.lastError());
            } catch (Exception e) {
                Log.w(TAG, "keyboardOn failed: " + e);
            }
        });
    }

    /** Reports of the virtual keyboard, in order with the keys injected before and after them. */
    void keyboardReports(byte[] reports) {
        IFdexDisplay l = link;
        if (state != State.ON || l == null) return;
        try {
            l.keyboardReports(reports);
        } catch (Exception e) {
            Log.w(TAG, "keyboardReports failed: " + e);
        }
    }

    void keyboardOff() {
        IFdexDisplay l = link;
        if (l == null) return;
        worker.execute(() -> {
            try {
                l.keyboardOff();
            } catch (Exception e) {
                Log.w(TAG, "keyboardOff failed: " + e);
            }
        });
    }

    private void connect() {
        lastError = null;
        setState(State.CONNECTING);
        try {
            // On a computer, the computer's notification says so and keeps the process alive.
            if (tv == null || tv.where() != Where.PC) FdexService.start(app);
        } catch (IllegalStateException e) {
            // Started from the background for a cast: the cast's own foreground service keeps
            // the process alive instead.
            Log.w(TAG, "no DeX notification: " + e);
        }
        shizuku.whenBinderReady(err -> {
            if (err != null) {
                fail(err);
                return;
            }
            shizuku.ensurePermission(denied -> {
                if (denied != null) {
                    fail(denied);
                    return;
                }
                shizuku.bind(this::onBound, this::fail, () -> {
                    if (state != State.OFF) fail(ShizukuLink.DIED);
                });
            }, null);
        });
    }

    private void onBound(IFdexDisplay l) {
        if (state != State.CONNECTING) {
            shizuku.unbind(); // stopped while connecting
            return;
        }
        link = l;
        Sink to = sink();
        int ime = imePolicy(to);
        worker.execute(() -> {
            int id;
            String err;
            drawing = null;
            try {
                id = l.start(to.surface(), to.width(), to.height(), to.dpi());
                if (id >= 0) drawing = to.surface();
                err = id < 0 ? "start_failed: " + l.lastError() : null;
                if (id >= 0) l.setImePolicy(ime);
            } catch (Exception e) {
                id = -1;
                err = "start_failed: " + e;
            }
            final int result = id;
            final String reason = err;
            main.post(() -> started(l, result, reason, to));
        });
    }

    private void started(IFdexDisplay l, int id, String reason, Sink drawn) {
        if (link != l || state != State.CONNECTING) return;
        if (reason != null) {
            fail(reason);
            return;
        }
        displayId = id;
        Log.i(TAG, "DeX display on, id=" + id + (tv != null ? " (" + name(tv.where()) + ")" : ""));
        newPointer();
        since = SystemClock.elapsedRealtime();
        setState(State.ON);
        // The surface may have changed (or gone) while start was in flight.
        Sink now = sink();
        if (!now.equals(drawn)) push(l, now);
        if (tvShown != null) {
            CompletableFuture<Integer> shown = tvShown;
            tvShown = null;
            worker.execute(() -> shown.complete(id));
        }
    }

    private void fail(String reason) {
        if (state == State.OFF) return;
        Log.w(TAG, "failed: " + reason);
        lastError = reason;
        end();
    }

    /**
     * Releases the display, then unbinds; the unbind alone would also release it (Shizuku calls
     * destroy(), and DisplayManager drops a dead owner's displays), so a racing stop is harmless.
     */
    private void end() {
        IFdexDisplay l = link;
        link = null;
        hidePointer();
        displayId = -1;
        tv = null;
        forTv = false;
        if (tvShown != null) tvShown.complete(-1);
        tvShown = null;
        if (l != null) {
            worker.execute(() -> {
                try {
                    l.stop();
                } catch (Exception e) {
                    Log.w(TAG, "stop: " + e);
                }
            });
        }
        shizuku.unbind();
        setState(State.OFF);
    }

    /**
     * The touchpad's pointer, with a virtual mouse plugged in for it so that DeX draws the pointer
     * above every window; without the mouse, its own arrow shows once the touchpad moves it.
     */
    private void newPointer() {
        if (tv == null || tv.where() != Where.TV || pointer != null) return;
        TvPointer p = new TvPointer(app, this, displayId, tv.width(), tv.height());
        pointer = p;
        IFdexDisplay l = link;
        if (l == null) return;
        worker.execute(() -> {
            boolean on;
            try {
                on = l.mouseOn();
                if (!on) Log.w(TAG, "no virtual mouse, the touchpad draws its own arrow: " + l.lastError());
            } catch (Exception e) {
                on = false;
                Log.w(TAG, "mouseOn failed: " + e);
            }
            if (on) main.post(() -> {
                if (pointer == p) p.useMouse();
            });
        });
    }

    private void hidePointer() {
        if (pointer == null) return;
        pointer.hide();
        pointer = null;
        IFdexDisplay l = link;
        if (l == null) return;  // stop() unplugs the mouse and keyboard with the display
        worker.execute(() -> {
            try {
                l.keyboardOff();
                l.mouseOff();
            } catch (Exception e) {
                Log.w(TAG, "mouseOff failed: " + e);
            }
        });
    }

    private static String name(Where w) {
        switch (w) {
            case TV:
                return "TV";
            case PC:
                return "computer";
            case CAR:
                return "car";
            default:
                return "phone";
        }
    }

    private void setState(State s) {
        state = s;
        notifyListeners();
        TileService.requestListeningState(app, new ComponentName(app, FdexTileService.class));
    }

    private void notifyListeners() {
        for (Listener l : listeners) l.onDexStateChanged(state);
    }
}
