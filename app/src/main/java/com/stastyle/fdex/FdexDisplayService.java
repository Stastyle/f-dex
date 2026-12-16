package com.stastyle.fdex;

import android.content.Context;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Process;
import android.util.Log;
import android.view.InputEvent;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.Surface;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

/**
 * Shizuku user service: a process Shizuku starts under the shell identity (uid 2000, which holds
 * ADD_TRUSTED_DISPLAY and INJECT_EVENTS) with this APK on its classpath, alive while the app stays
 * bound. It creates the virtual display that One UI turns into a DeX desktop, and injects the
 * touch, mouse and key events the app forwards into it.
 *
 * <p>All display work runs on one HandlerThread; injection runs on the calling binder thread.
 */
public final class FdexDisplayService extends IFdexDisplay.Stub {

    static final String TAG = "FDex";
    static final String DISPLAY_NAME = "F-Dex";

    /**
     * Proven on the Fold (One UI, Android 17): the system keeps ALLOWS_CONTENT_MODE_SWITCH only for
     * a TRUSTED, PUBLIC display without OWN_CONTENT_ONLY, AUTO_MIRROR or
     * SHOULD_SHOW_SYSTEM_DECORATIONS; with it the display can host tasks, gets system decorations
     * and WMShell makes it desktop-first, which is what brings up the DeX launcher and taskbar.
     */
    static final int FLAGS =
            DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC              // 1
            | 1 << 6    // SUPPORTS_TOUCH
            | 1 << 7    // ROTATES_WITH_CONTENT
            | 1 << 10   // TRUSTED
            | 1 << 11   // OWN_DISPLAY_GROUP
            | 1 << 12   // ALWAYS_UNLOCKED
            | 1 << 13   // TOUCH_FEEDBACK_DISABLED
            | 1 << 17;  // ALLOWS_CONTENT_MODE_SWITCH  (= 146625 in all)

    private static final long CALL_TIMEOUT_MS = 5000;

    private final Context context;
    private final Handler handler;
    private VirtualDisplay display;
    private volatile int displayId = -1;
    private volatile String lastError = "";
    private int width, height, dpi;
    private Object inputManager;
    private Method injectMethod;
    private Method setDisplayIdMethod;

    /** Constructor used by Shizuku (API 13+). */
    public FdexDisplayService(Context context) {
        this(ShellContext.wrap(context));
    }

    /** Constructor used by older Shizuku versions: builds the system context itself. */
    public FdexDisplayService() throws Exception {
        this(ShellContext.create());
    }

    private FdexDisplayService(ShellContext context) {
        Log.i(TAG, "display service starting pid=" + Process.myPid() + " uid=" + Process.myUid());
        this.context = context;
        HandlerThread thread = new HandlerThread("fdex-display");
        thread.start();
        this.handler = new Handler(thread.getLooper());
    }

    @Override
    public int start(Surface surface, int w, int h, int density) {
        Integer id = call("start", () -> {
            if (display != null) {
                applySurface(surface, w, h, density);
                return displayId;
            }
            DisplayManager dm = displayManager();
            VirtualDisplay vd = dm.createVirtualDisplay(DISPLAY_NAME, w, h, density, surface, FLAGS);
            if (vd == null || vd.getDisplay() == null) throw new IllegalStateException("createVirtualDisplay returned null");
            display = vd;
            width = w;
            height = h;
            dpi = density;
            displayId = vd.getDisplay().getDisplayId();
            Log.i(TAG, "display created id=" + displayId + " " + w + "x" + h + "@" + density + " flags=" + FLAGS);
            return displayId;
        });
        return id == null ? -1 : id;
    }

    @Override
    public void setSurface(Surface surface, int w, int h, int density) {
        call("setSurface", () -> {
            if (display != null) applySurface(surface, w, h, density);
            return null;
        });
    }

    /** Resizes first (when a surface comes with new dimensions), then attaches the surface. */
    private void applySurface(Surface surface, int w, int h, int density) {
        if (surface != null && (w != width || h != height || density != dpi)) {
            display.resize(w, h, density);
            width = w;
            height = h;
            dpi = density;
            Log.i(TAG, "display resized " + w + "x" + h + "@" + density);
        }
        display.setSurface(surface);
    }

    @Override
    public void stop() {
        call("stop", () -> {
            release();
            return null;
        });
    }

    private void release() {
        if (display == null) return;
        Log.i(TAG, "display released id=" + displayId);
        display.release();
        display = null;
        displayId = -1;
    }

    @Override
    public int displayId() {
        return displayId;
    }

    @Override
    public String lastError() {
        return lastError;
    }

    @Override
    public void injectMotion(MotionEvent event) {
        inject(event);
        event.recycle();
    }

    @Override
    public void injectKey(KeyEvent event) {
        inject(event);
    }

    private void inject(InputEvent event) {
        int id = displayId;
        if (id < 0) return;
        try {
            if (injectMethod == null) prepareInput();
            setDisplayIdMethod.invoke(event, id);
            injectMethod.invoke(inputManager, event, 0); // INJECT_INPUT_EVENT_MODE_ASYNC
        } catch (Throwable t) {
            lastError = "inject: " + root(t);
            Log.w(TAG, lastError);
        }
    }

    /** InputManagerGlobal (Android 14+) holds the injection entry point; falls back to the binder. */
    private synchronized void prepareInput() throws Exception {
        if (injectMethod != null) return;
        setDisplayIdMethod = InputEvent.class.getMethod("setDisplayId", int.class);
        Object im;
        Method m;
        try {
            Class<?> global = Class.forName("android.hardware.input.InputManagerGlobal");
            im = global.getMethod("getInstance").invoke(null);
            m = global.getMethod("injectInputEvent", InputEvent.class, int.class);
        } catch (ReflectiveOperationException e) {
            Class<?> sm = Class.forName("android.os.ServiceManager");
            IBinder binder = (IBinder) sm.getMethod("getService", String.class).invoke(null, "input");
            im = Class.forName("android.hardware.input.IInputManager$Stub")
                    .getMethod("asInterface", IBinder.class).invoke(null, binder);
            m = Class.forName("android.hardware.input.IInputManager")
                    .getMethod("injectInputEvent", InputEvent.class, int.class);
        }
        inputManager = im;
        injectMethod = m;
    }

    @Override
    public void destroy() {
        Log.i(TAG, "display service destroy");
        try {
            call("destroy", () -> {
                release();
                return null;
            });
        } finally {
            System.exit(0);
        }
    }

    /** A DisplayManager bound to the shell context (getSystemService would cache the app's). */
    private DisplayManager displayManager() throws Exception {
        Constructor<DisplayManager> c = DisplayManager.class.getDeclaredConstructor(Context.class);
        c.setAccessible(true);
        return c.newInstance(context);
    }

    /** Runs {@code op} on the display thread and waits; failures land in lastError and yield null. */
    private <T> T call(String action, Callable<T> op) {
        FutureTask<T> task = new FutureTask<>(op);
        handler.post(task);
        try {
            T result = task.get(CALL_TIMEOUT_MS, TimeUnit.MILLISECONDS);
            lastError = "";
            return result;
        } catch (Throwable t) {
            lastError = action + ": " + root(t);
            Log.w(TAG, lastError);
            return null;
        }
    }

    private static String root(Throwable t) {
        Throwable r = t;
        while (r.getCause() != null && r.getCause() != r) r = r.getCause();
        return r.getClass().getSimpleName() + (r.getMessage() == null ? "" : " " + r.getMessage());
    }
}
