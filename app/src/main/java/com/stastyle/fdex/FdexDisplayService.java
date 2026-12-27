package com.stastyle.fdex;

import android.content.Context;
import android.graphics.Rect;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.ParcelFileDescriptor;
import android.os.Process;
import android.os.RemoteException;
import android.os.SystemClock;
import android.util.Log;
import android.view.Display;
import android.view.InputDevice;
import android.view.InputEvent;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.Surface;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

/**
 * Shizuku user service: a process Shizuku starts under the shell identity (uid 2000, which holds
 * ADD_TRUSTED_DISPLAY and INJECT_EVENTS) with this APK on its classpath, alive while the app stays
 * bound. It creates the virtual display that One UI turns into a DeX desktop, and injects the
 * touch, mouse and key events the app forwards into it, or plugs in a virtual mouse and keyboard
 * for them.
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
     *
     * <p>OWN_FOCUS keeps DeX's focused window while the phone's screen has the focus, as it does
     * while the touchpad is in front: the keys the touchpad types still reach DeX.
     */
    static final int FLAGS =
            DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC              // 1
            | 1 << 6    // SUPPORTS_TOUCH
            | 1 << 7    // ROTATES_WITH_CONTENT
            | 1 << 10   // TRUSTED
            | 1 << 11   // OWN_DISPLAY_GROUP
            | 1 << 12   // ALWAYS_UNLOCKED
            | 1 << 13   // TOUCH_FEEDBACK_DISABLED
            | 1 << 14   // OWN_FOCUS
            | 1 << 17;  // ALLOWS_CONTENT_MODE_SWITCH  (= 163009 in all)

    /**
     * WindowManager's display IME policies: the keyboard shows on the display itself, on the
     * phone's, or nowhere (a computer's keyboard types).
     */
    static final int IME_LOCAL = 0;
    static final int IME_ON_PHONE = 1;  // DISPLAY_IME_POLICY_FALLBACK_DISPLAY
    static final int IME_HIDE = 2;  // DISPLAY_IME_POLICY_HIDE

    private static final long CALL_TIMEOUT_MS = 5000;
    /** How often, and how many times, to look for the virtual mouse until Android has it. */
    private static final long MOUSE_LOOK_MS = 100;
    private static final int MOUSE_LOOKS = 30;
    /** How long the virtual keyboard's keys take through the kernel and Android's input reader, at most. */
    private static final long KEYBOARD_PASS_MS = 40;
    /** How long to wait, and how many times, for DeX's launcher to say whether it has a desktop again. */
    private static final long DESKTOP_LOOK_MS = 700;
    private static final int DESKTOP_LOOKS = 3;
    /** How many times in a row a dropped desktop is brought back, at most. */
    private static final int DESKTOP_FIXES = 2;

    private final Context context;
    private final Handler handler;
    private VirtualDisplay display;
    private volatile int displayId = -1;
    private volatile String lastError = "";
    private int width, height, dpi;
    /** The density last asked for; dpi may be one more or less, see checkDesktop. */
    private int asked;
    /** Counts the desktop checks, so that only the latest one acts. */
    private int desktopChecks;
    private Object inputManager;
    private Method injectMethod;
    private Method setDisplayIdMethod;
    private Method setActionButtonMethod;
    private Object inputBinder;
    /** The display's unique id, by which input devices are tied to it; null if unknown. */
    private volatile String displayUniqueId;
    private final Object mouseLock = new Object();
    private VirtualMouse mouse;
    /** Android's descriptor of the virtual mouse once it is tied to the display. */
    private String mouseTiedAs;
    private final Object keyboardLock = new Object();
    private VirtualKeyboard keyboard;
    /** Android's descriptor of the virtual keyboard, by which it is tied to the display. */
    private String keyboardTiedAs;
    /** When the virtual keyboard last typed (uptime ms). */
    private volatile long keyboardTypedAt;
    private final Object touchLock = new Object();
    private TouchScreen touch;
    private final Object soundLock = new Object();
    private ShellSound sound;
    private final Object clipLock = new Object();
    private ShellClipboard clipboard;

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
            asked = density;
            displayId = vd.getDisplay().getDisplayId();
            displayUniqueId = uniqueId(vd.getDisplay());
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

    @Override
    public void resize(int w, int h, int density) {
        call("resize", () -> {
            if (display != null) resizeTo(w, h, density);
            return null;
        });
    }

    /** Resizes first (when a surface comes with new dimensions), then attaches the surface. */
    private void applySurface(Surface surface, int w, int h, int density) {
        if (surface != null) resizeTo(w, h, density);
        display.setSurface(surface);
    }

    private void resizeTo(int w, int h, int density) {
        if (w == width && h == height && density == asked) return;
        boolean newDensity = density != dpi;
        long at = System.currentTimeMillis();
        applySize(w, h, density);
        asked = density;
        Log.i(TAG, "display resized " + w + "x" + h + "@" + density);
        if (newDensity) checkDesktop(at, DESKTOP_FIXES);
    }

    private void applySize(int w, int h, int density) {
        if (w == width && h == height) {
            // Only the density: DeX makes its desktop and taskbar again for it, but they stay
            // black until the size changes too; so it does, for a moment.
            display.resize(w, h - 1, density);
        }
        display.resize(w, h, density);
        width = w;
        height = h;
        dpi = density;
    }

    /**
     * A new density restarts DeX's launcher, and every other restart it drops its desktop and
     * shows only the wallpaper (see {@link DexDesktop}). When its log says so, the density changes
     * once more, by one dpi, and that restart makes the desktop again.
     */
    private void checkDesktop(long since, int fixes) {
        if (fixes <= 0) return;
        int check = ++desktopChecks;
        new Thread(() -> {
            Boolean dropped = null;
            for (int look = 0; look < DESKTOP_LOOKS && dropped == null; look++) {
                SystemClock.sleep(DESKTOP_LOOK_MS);
                dropped = DexDesktop.dropped(launcherLog(since));
            }
            if (dropped != Boolean.TRUE) return;
            handler.post(() -> {
                if (check != desktopChecks || display == null) return;
                int density = dpi == asked ? asked + 1 : asked;
                long at = System.currentTimeMillis();
                applySize(width, height, density);
                Log.i(TAG, "DeX dropped its desktop; " + density + " dpi brings it back");
                checkDesktop(at, fixes - 1);
            });
        }, "fdex-desktop").start();
    }

    /** DeX's launcher's log lines about its desktop since then (wall clock ms). */
    private static List<String> launcherLog(long since) {
        List<String> lines = new ArrayList<>();
        String from = String.format(Locale.ROOT, "%d.%03d", since / 1000, since % 1000);
        try {
            java.lang.Process p = new ProcessBuilder("logcat", "-d", "-T", from, "-s", DexDesktop.LOG_TAG)
                    .redirectErrorStream(true).start();
            try (BufferedReader in = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
                for (String line; (line = in.readLine()) != null; ) lines.add(line);
            }
            p.waitFor();
        } catch (IOException | InterruptedException e) {
            Log.w(TAG, "launcher log: " + e);
        }
        return lines;
    }

    @Override
    public void stop() {
        call("stop", () -> {
            release();
            return null;
        });
    }

    private void release() {
        clipOff();
        soundOff();
        touchOff();
        keyboardOff();
        mouseOff();
        desktopChecks++;
        if (display == null) return;
        Log.i(TAG, "display released id=" + displayId);
        display.release();
        display = null;
        displayId = -1;
        displayUniqueId = null;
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
    public void injectButton(MotionEvent event, int actionButton) {
        try {
            if (setActionButtonMethod == null) {
                setActionButtonMethod = MotionEvent.class.getMethod("setActionButton", int.class);
            }
            setActionButtonMethod.invoke(event, actionButton);
            inject(event);
        } catch (Throwable t) {
            lastError = "button: " + root(t);
            Log.w(TAG, lastError);
        }
        event.recycle();
    }

    @Override
    public void injectKey(KeyEvent event) {
        // The app's calls come one at a time, in order. Keys the virtual keyboard typed take a
        // moment through the kernel; keys injected right after them wait rather than overtake them.
        long wait = keyboardTypedAt + KEYBOARD_PASS_MS - SystemClock.uptimeMillis();
        if (wait > 0) SystemClock.sleep(wait);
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

    @Override
    public int[] appWindows() {
        int id = displayId;
        if (id < 0) return null;
        try {
            Object atm = Class.forName("android.app.ActivityTaskManager").getMethod("getService").invoke(null);
            List<?> tasks = (List<?>) atm.getClass().getMethod("getAllRootTaskInfosOnDisplay", int.class)
                    .invoke(atm, id);
            int[] out = new int[tasks.size() * 5];
            int n = 0;
            for (Object t : tasks) {
                // Apps' own tasks (ACTIVITY_TYPE_STANDARD), not DeX's desktop, recents and the like.
                Object config = field(t, "configuration");
                Object windows = config.getClass().getField("windowConfiguration").get(config);
                if ((int) windows.getClass().getMethod("getActivityType").invoke(windows) != 1) continue;
                if (!(boolean) field(t, "visible")) continue;
                // A window's root task spans the display; the task inside it has the window's bounds.
                Rect[] inner = (Rect[]) field(t, "childTaskBounds");
                Rect r = inner != null && inner.length > 0 && !inner[0].isEmpty() ? inner[0] : (Rect) field(t, "bounds");
                if (r == null || r.isEmpty()) continue;
                out[n++] = r.left;
                out[n++] = r.top;
                out[n++] = r.right;
                out[n++] = r.bottom;
                out[n++] = (boolean) field(t, "isFocused") ? 1 : 0;
            }
            return Arrays.copyOf(out, n);
        } catch (Throwable t) {
            lastError = "windows: " + root(t);
            Log.w(TAG, lastError);
            return null;
        }
    }

    /** A field of {@code o}, declared in its class or one it extends, hidden or not. */
    private static Object field(Object o, String name) throws ReflectiveOperationException {
        for (Class<?> c = o.getClass(); c != null; c = c.getSuperclass()) {
            try {
                Field f = c.getDeclaredField(name);
                f.setAccessible(true);
                return f.get(o);
            } catch (NoSuchFieldException ignored) {
                // look further up
            }
        }
        throw new NoSuchFieldException(name);
    }

    @Override
    public void setImePolicy(int policy) {
        int id = displayId;
        if (id < 0) return;
        try {
            Class<?> sm = Class.forName("android.os.ServiceManager");
            IBinder binder = (IBinder) sm.getMethod("getService", String.class).invoke(null, "window");
            Object wm = Class.forName("android.view.IWindowManager$Stub")
                    .getMethod("asInterface", IBinder.class).invoke(null, binder);
            Class.forName("android.view.IWindowManager").getMethod("setDisplayImePolicy", int.class, int.class)
                    .invoke(wm, id, policy);
            Log.i(TAG, "keyboard policy of display " + id + ": " + policy);
        } catch (Exception e) {
            lastError = "ime policy: " + root(e);
            Log.w(TAG, lastError);
        }
    }

    @Override
    public boolean mouseOn() {
        synchronized (mouseLock) {
            if (mouse != null) return true;
            VirtualMouse m = new VirtualMouse();
            try {
                m.open();
            } catch (Exception e) {
                lastError = "mouse: " + root(e);
                Log.w(TAG, lastError);
                return false;
            }
            mouse = m;
            Log.i(TAG, "virtual mouse on");
            String display = displayUniqueId;
            if (display != null) tieMouse(m, display, MOUSE_LOOKS);
            return true;
        }
    }

    @Override
    public void mouseReport(int buttons, int dx, int dy, int wheel, int pan) {
        synchronized (mouseLock) {
            if (mouse == null) return;
            try {
                mouse.report(buttons, dx, dy, wheel, pan);
            } catch (Exception e) {
                lastError = "mouse: " + root(e);
                Log.w(TAG, lastError);
            }
        }
    }

    @Override
    public void mouseOff() {
        synchronized (mouseLock) {
            if (mouse == null) return;
            mouse.close();
            mouse = null;
            if (mouseTiedAs != null) {
                try {
                    inputMethod("removeUniqueIdAssociationByDescriptor", String.class).invoke(input(), mouseTiedAs);
                } catch (Exception e) {
                    Log.w(TAG, "mouse untie: " + root(e));
                }
                mouseTiedAs = null;
            }
            Log.i(TAG, "virtual mouse off");
        }
    }

    @Override
    public boolean keyboardOn() {
        synchronized (keyboardLock) {
            if (keyboard != null) return true;
            String display = displayUniqueId;
            if (display == null) {
                lastError = "keyboard: no display";
                return false;
            }
            // Tied before it is plugged in, by the descriptor Android will give it: not for a
            // moment does it type into, or count as a keyboard of, the phone's own screen, which
            // would put the phone's keyboard away.
            String descriptor = Uhid.androidDescriptor(VirtualKeyboard.NAME);
            try {
                inputMethod("addUniqueIdAssociationByDescriptor", String.class, String.class)
                        .invoke(input(), descriptor, display);
            } catch (Exception e) {
                lastError = "keyboard tie: " + root(e);
                Log.w(TAG, lastError);
                return false;
            }
            keyboardTiedAs = descriptor;
            VirtualKeyboard k = new VirtualKeyboard();
            try {
                k.open();
            } catch (Exception e) {
                untieKeyboard();
                lastError = "keyboard: " + root(e);
                Log.w(TAG, lastError);
                return false;
            }
            keyboard = k;
            Log.i(TAG, "virtual keyboard on, tied to " + display);
            checkKeyboardTie(k, MOUSE_LOOKS);
            return true;
        }
    }

    @Override
    public void keyboardReports(byte[] reports) {
        synchronized (keyboardLock) {
            if (keyboard == null) return;
            try {
                for (int at = 0; at + VirtualKeyboard.REPORT_SIZE <= reports.length; at += VirtualKeyboard.REPORT_SIZE) {
                    keyboard.report(Arrays.copyOfRange(reports, at, at + VirtualKeyboard.REPORT_SIZE));
                }
            } catch (Exception e) {
                lastError = "keyboard: " + root(e);
                Log.w(TAG, lastError);
            }
            keyboardTypedAt = SystemClock.uptimeMillis();
        }
    }

    @Override
    public void keyboardOff() {
        synchronized (keyboardLock) {
            if (keyboard == null) return;
            keyboard.close();
            keyboard = null;
            untieKeyboard();
            Log.i(TAG, "virtual keyboard off");
        }
    }

    private void untieKeyboard() {
        if (keyboardTiedAs == null) return;
        try {
            inputMethod("removeUniqueIdAssociationByDescriptor", String.class).invoke(input(), keyboardTiedAs);
        } catch (Exception e) {
            Log.w(TAG, "keyboard untie: " + root(e));
        }
        keyboardTiedAs = null;
    }

    /**
     * Once Android has the virtual keyboard, makes sure it got the descriptor it was tied by (it
     * gets another while a device of the same name is still there) and ties it by its own if not.
     */
    private void checkKeyboardTie(VirtualKeyboard k, int looksLeft) {
        handler.postDelayed(() -> {
            synchronized (keyboardLock) {
                if (keyboard != k) return;
                try {
                    String descriptor = descriptorOf(VirtualKeyboard.NAME);
                    if (descriptor == null) {
                        if (looksLeft > 1) {
                            checkKeyboardTie(k, looksLeft - 1);
                        } else {
                            Log.w(TAG, "virtual keyboard not among the input devices");
                        }
                        return;
                    }
                    if (descriptor.equals(keyboardTiedAs)) return;
                    untieKeyboard();
                    String display = displayUniqueId;
                    if (display == null) return;
                    inputMethod("addUniqueIdAssociationByDescriptor", String.class, String.class)
                            .invoke(input(), descriptor, display);
                    keyboardTiedAs = descriptor;
                    Log.w(TAG, "virtual keyboard tied late, as " + descriptor);
                } catch (Exception e) {
                    Log.w(TAG, "keyboard tie: " + root(e));
                }
            }
        }, MOUSE_LOOK_MS);
    }

    @Override
    public boolean touchOn(IFdexTouch to) {
        synchronized (touchLock) {
            if (touch != null) touch.stop();
            touch = null;
            try {
                touch = TouchScreen.open(xy -> {
                    try {
                        to.fingers(xy);
                        return true;
                    } catch (RemoteException e) {
                        return false;  // the app is gone
                    }
                });
            } catch (Exception e) {
                lastError = "touch: " + root(e);
                Log.w(TAG, lastError);
                return false;
            }
            Log.i(TAG, "touchscreen read for the touchpad: " + touch);
            return true;
        }
    }

    @Override
    public void touchOff() {
        synchronized (touchLock) {
            if (touch == null) return;
            touch.stop();
            touch = null;
            Log.i(TAG, "touchscreen no longer read");
        }
    }

    @Override
    public boolean setClipText(String text) {
        if (text == null || text.length() > ShellClipboard.MAX_TEXT) return false;
        synchronized (clipLock) {
            try {
                clipboard().set(text);
                return true;
            } catch (Exception e) {
                lastError = "clip: " + root(e);
                Log.w(TAG, lastError);
                return false;
            }
        }
    }

    @Override
    public boolean clipOn(IFdexClip to) {
        synchronized (clipLock) {
            try {
                clipboard().watch(text -> {
                    try {
                        to.clip(text);
                        return true;
                    } catch (RemoteException e) {
                        return false;  // the app is gone
                    }
                });
            } catch (Exception e) {
                lastError = "clipboard: " + root(e);
                Log.w(TAG, lastError);
                return false;
            }
            Log.i(TAG, "clipboard shared with a computer");
            return true;
        }
    }

    @Override
    public void clipOff() {
        synchronized (clipLock) {
            if (clipboard != null) clipboard.stop();
        }
    }

    @Override
    public boolean setKeyboardLanguage(int subtype) {
        // Android switches the keyboard, and every keyboard's layout, as this setting changes.
        try {
            java.lang.Process p = new ProcessBuilder("settings", "put", "secure", "selected_input_method_subtype",
                    String.valueOf(subtype)).redirectErrorStream(true).start();
            StringBuilder out = new StringBuilder();
            try (BufferedReader in = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
                for (String line; (line = in.readLine()) != null; ) out.append(line).append(' ');
            }
            int code = p.waitFor();
            if (code == 0) return true;
            lastError = "keyboard language: " + code + " " + out.toString().trim();
        } catch (IOException | InterruptedException e) {
            lastError = "keyboard language: " + e;
        }
        Log.w(TAG, lastError);
        return false;
    }

    /** The clipboard; under clipLock. */
    private ShellClipboard clipboard() throws ReflectiveOperationException {
        if (clipboard == null) clipboard = new ShellClipboard();
        return clipboard;
    }

    @Override
    public ParcelFileDescriptor soundOn(int rate) {
        return soundCapture(rate, true);
    }

    @Override
    public ParcelFileDescriptor soundCapture(int rate, boolean onPhoneToo) {
        synchronized (soundLock) {
            soundOff();
            ParcelFileDescriptor[] pipe = null;
            try {
                pipe = ParcelFileDescriptor.createPipe();
                sound = ShellSound.start(context, rate, onPhoneToo, pipe[1]);
            } catch (Exception e) {
                if (pipe != null) {
                    closeQuietly(pipe[0]);
                    closeQuietly(pipe[1]);
                }
                lastError = "sound: " + root(e);
                Log.w(TAG, lastError);
                return null;
            }
            Log.i(TAG, "sound captured at " + rate + " Hz" + (onPhoneToo ? "" : ", silent on the phone"));
            return pipe[0];  // closed here once sent
        }
    }

    private void soundOff() {
        synchronized (soundLock) {
            if (sound == null) return;
            sound.stop();
            sound = null;
        }
    }

    private static void closeQuietly(ParcelFileDescriptor fd) {
        try {
            fd.close();
        } catch (IOException ignored) {
        }
    }

    /**
     * Ties the virtual mouse to the DeX display, so that its pointer is on the TV whichever display
     * other mice use. Android has the mouse only a moment after it is plugged in, so this looks for
     * it a few times; until then the mouse goes where other mice do.
     */
    private void tieMouse(VirtualMouse m, String display, int looksLeft) {
        handler.postDelayed(() -> {
            synchronized (mouseLock) {
                if (mouse != m) return;
                try {
                    String descriptor = descriptorOf(VirtualMouse.NAME);
                    if (descriptor == null) {
                        if (looksLeft > 1) {
                            tieMouse(m, display, looksLeft - 1);
                        } else {
                            Log.w(TAG, "virtual mouse not among the input devices");
                        }
                        return;
                    }
                    inputMethod("addUniqueIdAssociationByDescriptor", String.class, String.class)
                            .invoke(input(), descriptor, display);
                    mouseTiedAs = descriptor;
                    Log.i(TAG, "virtual mouse tied to " + display);
                } catch (Exception e) {
                    Log.w(TAG, "mouse tie: " + root(e));
                }
            }
        }, MOUSE_LOOK_MS);
    }

    /** Android's descriptor of the input device named {@code name}; null while Android does not have it. */
    private String descriptorOf(String name) throws ReflectiveOperationException {
        Object im = input();
        for (int id : (int[]) inputMethod("getInputDeviceIds").invoke(im)) {
            InputDevice d = (InputDevice) inputMethod("getInputDevice", int.class).invoke(im, id);
            if (d != null && name.equals(d.getName())) return d.getDescriptor();
        }
        return null;
    }

    /** The input manager's binder interface, IInputManager. */
    private synchronized Object input() throws ReflectiveOperationException {
        if (inputBinder == null) {
            Class<?> sm = Class.forName("android.os.ServiceManager");
            IBinder binder = (IBinder) sm.getMethod("getService", String.class).invoke(null, "input");
            inputBinder = Class.forName("android.hardware.input.IInputManager$Stub")
                    .getMethod("asInterface", IBinder.class).invoke(null, binder);
        }
        return inputBinder;
    }

    private static Method inputMethod(String name, Class<?>... params) throws ReflectiveOperationException {
        return Class.forName("android.hardware.input.IInputManager").getMethod(name, params);
    }

    private static String uniqueId(Display d) {
        try {
            return (String) Display.class.getMethod("getUniqueId").invoke(d);
        } catch (ReflectiveOperationException e) {
            Log.w(TAG, "display unique id: " + root(e));
            return null;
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
