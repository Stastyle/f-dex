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

import java.util.concurrent.CopyOnWriteArraySet;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/**
 * The app-side state of the DeX display, shared by the activity, the tile and the foreground
 * service. Binder calls that touch the display run in order on one worker thread; state changes
 * and listener callbacks happen on the main thread.
 */
final class DexController {

    enum State { OFF, CONNECTING, ON }

    interface Listener {
        void onDexStateChanged(State state);
    }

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
    /** Where the display should draw; null while the activity is not on screen. */
    private Surface surface;
    private int width, height, dpi;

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

    int displayId() {
        return displayId;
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

    /** The activity's surface is ready (or changed size): connect, create or re-attach the display. */
    void attach(Surface s, int w, int h, int density) {
        surface = s;
        width = w;
        height = h;
        dpi = density;
        switch (state) {
            case ON:
                pushSurface(link, s, w, h, density);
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
        surface = null;
        if (state != State.ON || link == null) return;
        try {
            pushSurface(link, null, 0, 0, 0).get(1, TimeUnit.SECONDS);
        } catch (Exception e) {
            Log.w(TAG, "detach wait: " + e);
        }
    }

    private Future<?> pushSurface(IFdexDisplay l, Surface s, int w, int h, int density) {
        return worker.submit(() -> {
            try {
                l.setSurface(s, w, h, density);
            } catch (Exception e) {
                Log.w(TAG, "setSurface failed: " + e);
            }
        });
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
        FdexService.start(app);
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
        Surface s = surface;
        int w = width, h = height, density = dpi;
        worker.execute(() -> {
            int id;
            String err;
            try {
                id = l.start(s, w, h, density);
                err = id < 0 ? "start_failed: " + l.lastError() : null;
            } catch (Exception e) {
                id = -1;
                err = "start_failed: " + e;
            }
            final int result = id;
            final String reason = err;
            main.post(() -> started(l, result, reason, s, w, h, density));
        });
    }

    private void started(IFdexDisplay l, int id, String reason, Surface s, int w, int h, int density) {
        if (link != l || state != State.CONNECTING) return;
        if (reason != null) {
            fail(reason);
            return;
        }
        displayId = id;
        Log.i(TAG, "DeX display on, id=" + id);
        setState(State.ON);
        // The surface may have changed (or gone) while start was in flight.
        if (surface != s || width != w || height != h || dpi != density) {
            pushSurface(l, surface, width, height, dpi);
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
        displayId = -1;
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

    private void setState(State s) {
        state = s;
        for (Listener l : listeners) l.onDexStateChanged(s);
        TileService.requestListeningState(app, new ComponentName(app, FdexTileService.class));
    }
}
