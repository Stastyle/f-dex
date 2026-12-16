package com.stastyle.fdex;

import android.annotation.SuppressLint;
import android.content.ComponentName;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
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
 * encoder while DeX is on the TV; the TV wins while it lasts.
 */
final class DexController {

    enum State { OFF, CONNECTING, ON }

    interface Listener {
        /** Also called when DeX moves between the phone and the TV. */
        void onDexStateChanged(State state);
    }

    /** A surface for the display to draw into, at its size and density. */
    private record Sink(Surface surface, int width, int height, int dpi) {}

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
    private final CopyOnWriteArraySet<Listener> listeners = new CopyOnWriteArraySet<>();
    private final ShizukuLink shizuku;

    private State state = State.OFF;
    private IFdexDisplay link;
    private int displayId = -1;
    private String lastError;
    /** The activity's surface; NOWHERE while the activity is not on screen. */
    private Sink screen = NOWHERE;
    /** The cast's video encoder while DeX is on the TV; null otherwise. */
    private Sink tv;
    /** DeX was started for the TV, so it ends when the cast does. */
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
        return tv != null;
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
        return worker.submit(() -> {
            try {
                l.setSurface(to.surface(), to.width(), to.height(), to.dpi());
            } catch (Exception e) {
                Log.w(TAG, "setSurface failed: " + e);
            }
        });
    }

    /**
     * Moves DeX to the TV (starting it if needed): the display draws into the cast's video
     * encoder at {@code w} x {@code h}, and the phone's screen is the phone's again. Completes
     * with the display id once the display draws there, or -1 if DeX did not start.
     */
    CompletableFuture<Integer> showOnTv(Surface s, int w, int h, int density) {
        if (tvShown != null) tvShown.complete(-1);
        tvShown = null;
        tv = new Sink(s, w, h, density);
        CompletableFuture<Integer> shown = new CompletableFuture<>();
        switch (state) {
            case ON:
                push(link, tv);
                int id = displayId;
                worker.execute(() -> shown.complete(id));
                showPointer();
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
     * The cast that showed DeX on {@code s} is over: DeX ends too if the cast started it, or goes
     * on off screen (the notification brings it back to the phone). {@code done} runs on the
     * worker once the display has let go of {@code s}, so the encoder can be released.
     */
    void leaveTv(Surface s, Runnable done) {
        if (tv == null || tv.surface() != s) {
            done.run();
            return;
        }
        Log.i(TAG, "DeX leaves the TV");
        hidePointer();
        tv = null;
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

    /** Releases the display (its windows move to the phone screen) and ends the session. */
    void stop() {
        if (state == State.OFF) return;
        Log.i(TAG, "stop");
        lastError = null;
        end();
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

    void injectKey(KeyEvent ev) {
        IFdexDisplay l = link;
        if (state != State.ON || l == null) return;
        try {
            l.injectKey(ev);
        } catch (Exception e) {
            Log.w(TAG, "injectKey failed: " + e);
        }
    }

    private void connect() {
        lastError = null;
        setState(State.CONNECTING);
        try {
            FdexService.start(app);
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
        worker.execute(() -> {
            int id;
            String err;
            try {
                id = l.start(to.surface(), to.width(), to.height(), to.dpi());
                err = id < 0 ? "start_failed: " + l.lastError() : null;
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
        Log.i(TAG, "DeX display on, id=" + id + (tv != null ? " (TV)" : ""));
        showPointer();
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

    private void showPointer() {
        if (tv == null || pointer != null) return;
        pointer = new TvPointer(app, this, displayId, tv.width(), tv.height());
        pointer.show();
    }

    private void hidePointer() {
        if (pointer != null) pointer.hide();
        pointer = null;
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
