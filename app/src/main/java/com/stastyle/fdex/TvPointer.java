package com.stastyle.fdex;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.hardware.display.DisplayManager;
import android.hardware.input.InputManager;
import android.os.SystemClock;
import android.util.Log;
import android.view.Display;
import android.view.Gravity;
import android.view.InputDevice;
import android.view.KeyCharacterMap;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;

/**
 * The mouse of DeX on the TV, driven by the phone's touchpad. Moves, clicks, drags and scrolls go
 * through a virtual mouse once DeX has one ({@link #useMouse}): DeX then draws the pointer itself,
 * above every window, shared with any real mouse, and clicks land as a real mouse's do.
 *
 * <p>Without it they go into the DeX display as injected mouse events, which show no pointer, so
 * this draws one, as a small overlay window placed one pixel right of and below the hot spot:
 * input never passes through it (Android blocks input that passes through another app's overlay).
 * DeX's own windows can cover that arrow. It shows from the touchpad's first move until the
 * touchpad is left, so a real mouse on DeX never has a second, idle arrow next to its own.
 *
 * <p>Keys go into DeX as injected key events either way, and characters beyond English through a
 * virtual keyboard while the touchpad's keyboard is in use. Main thread.
 */
final class TvPointer {

    private static final String TAG = FdexDisplayService.TAG;
    /** The arrow's size in TV pixels, the same at every desktop size. */
    private static final int SIZE_PX = 32;

    private final Context app;
    private final DexController dex;
    private final int displayId;
    private final int width, height;
    private float x, y;
    /** Mouse buttons held down; 0 when none. */
    private int buttons;
    private long downTime;
    private WindowManager windows;
    private View arrow;
    private WindowManager.LayoutParams params;
    /** The overlay was refused (no permission); the pointer works unseen. */
    private boolean unseen;
    /** The virtual mouse moves DeX's own pointer; no overlay. */
    private boolean mouse;
    /** Fractions of a mouse count or wheel notch, sent with the next report. */
    private float restX, restY, restWheel, restPan;
    /** The virtual keyboard is plugged in, or on its way. */
    private boolean keyboard;

    TvPointer(Context app, DexController dex, int displayId, int width, int height) {
        this.app = app;
        this.dex = dex;
        this.displayId = displayId;
        this.width = width;
        this.height = height;
        x = width / 2f;
        y = height / 2f;
    }

    /** DeX has the virtual mouse: from now on it draws the pointer and takes the clicks. */
    void useMouse() {
        hide();
        mouse = true;
    }

    /** Puts the arrow on the TV; without the overlay permission the pointer still works, unseen. */
    private void show() {
        if (arrow != null || unseen) return;
        Display d = app.getSystemService(DisplayManager.class).getDisplay(displayId);
        if (d == null) {
            Log.w(TAG, "pointer: no display " + displayId);
            unseen = true;
            return;
        }
        try {
            Context c = app.createDisplayContext(d)
                    .createWindowContext(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null);
            WindowManager.LayoutParams p = new WindowManager.LayoutParams(SIZE_PX, SIZE_PX,
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                            | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                    PixelFormat.TRANSLUCENT);
            p.gravity = Gravity.TOP | Gravity.LEFT;
            p.setFitInsetsTypes(0);
            p.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
            p.windowAnimations = 0;
            p.setTitle("F-Dex pointer");
            WindowManager wm = c.getSystemService(WindowManager.class);
            View v = new Arrow(c);
            params = p;
            place();
            wm.addView(v, p);
            windows = wm;
            arrow = v;
            Log.i(TAG, "pointer shown on display " + displayId);
        } catch (RuntimeException e) {
            Log.w(TAG, "pointer overlay: " + e);
            unseen = true;
        }
    }

    /** Lets go of any button and takes the arrow off the TV until the next move. */
    void hide() {
        release();
        if (arrow != null) {
            try {
                windows.removeViewImmediate(arrow);
            } catch (RuntimeException e) {
                Log.w(TAG, "pointer hide: " + e);
            }
        }
        arrow = null;
        windows = null;
    }

    private void place() {
        params.x = Math.round(x) + 1;
        params.y = Math.round(y) + 1;
        if (arrow != null) windows.updateViewLayout(arrow, params);
    }

    /** Moves the pointer by a finger's travel on the touchpad, in phone pixels; drags while a button is down. */
    void moveBy(float dx, float dy) {
        if (mouse) {
            report(dx, dy, 0, 0);  // DeX speeds up faster moves itself, as for any mouse
            return;
        }
        // Faster swipes go further, so one swipe crosses the TV.
        float gain = Math.min(3f, 1f + (float) Math.hypot(dx, dy) / 15f);
        x = Math.max(0, Math.min(width - 1, x + dx * gain));
        y = Math.max(0, Math.min(height - 1, y + dy * gain));
        show();
        if (arrow != null) place();
        send(buttons != 0 ? MotionEvent.ACTION_MOVE : MotionEvent.ACTION_HOVER_MOVE, 0, 0);
    }

    /** Presses {@code button} (a MotionEvent BUTTON_ constant) where the pointer is. */
    void press(int button) {
        if (buttons != 0) return;
        buttons = button;
        if (mouse) {
            dex.mouseReport(buttons, 0, 0, 0, 0);
            return;
        }
        show();
        downTime = SystemClock.uptimeMillis();
        send(MotionEvent.ACTION_DOWN, 0, 0);
    }

    void release() {
        if (buttons == 0) return;
        buttons = 0;
        if (mouse) {
            dex.mouseReport(0, 0, 0, 0, 0);
            return;
        }
        send(MotionEvent.ACTION_UP, 0, 0);
    }

    void click(int button) {
        press(button);
        release();
    }

    /** Scrolls by wheel notches: positive {@code v} scrolls up, positive {@code h} right. */
    void scroll(float h, float v) {
        if (mouse) {
            report(0, 0, v, h);
            return;
        }
        show();
        send(MotionEvent.ACTION_SCROLL, h, v);
    }

    /** One virtual mouse report of the whole counts and notches so far; the fractions wait. */
    private void report(float dx, float dy, float wheel, float pan) {
        restX += dx;
        restY += dy;
        restWheel += wheel;
        restPan += pan;
        int ix = (int) restX, iy = (int) restY, iw = (int) restWheel, ip = (int) restPan;
        restX -= ix;
        restY -= iy;
        restWheel -= iw;
        restPan -= ip;
        if (ix != 0 || iy != 0 || iw != 0 || ip != 0) dex.mouseReport(buttons, ix, iy, iw, ip);
    }

    private void send(int action, float h, float v) {
        long now = SystemClock.uptimeMillis();
        MotionEvent.PointerProperties props = new MotionEvent.PointerProperties();
        props.id = 0;
        props.toolType = MotionEvent.TOOL_TYPE_MOUSE;
        MotionEvent.PointerCoords coords = new MotionEvent.PointerCoords();
        coords.x = x;
        coords.y = y;
        coords.pressure = buttons != 0 ? 1f : 0f;
        if (h != 0) coords.setAxisValue(MotionEvent.AXIS_HSCROLL, h);
        if (v != 0) coords.setAxisValue(MotionEvent.AXIS_VSCROLL, v);
        boolean pressed = action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_MOVE
                || action == MotionEvent.ACTION_UP;
        MotionEvent ev = MotionEvent.obtain(pressed ? downTime : now, now, action, 1,
                new MotionEvent.PointerProperties[]{props}, new MotionEvent.PointerCoords[]{coords},
                0, buttons, 1f, 1f, 0, 0, InputDevice.SOURCE_MOUSE, 0);
        dex.injectMotion(ev);
        ev.recycle();
    }

    /** Presses and releases a key in DeX. */
    void key(int keyCode) {
        long now = SystemClock.uptimeMillis();
        for (int action : new int[]{KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP}) {
            dex.injectKey(new KeyEvent(now, now, action, keyCode, 0, 0, KeyCharacterMap.VIRTUAL_KEYBOARD, 0,
                    KeyEvent.FLAG_SOFT_KEYBOARD, InputDevice.SOURCE_KEYBOARD));
        }
    }

    void key(KeyEvent ev) {
        dex.injectKey(new KeyEvent(ev));
    }

    /** Plugs in the virtual keyboard, for typing beyond English, until {@link #keyboardOff}. */
    void keyboardOn() {
        if (keyboard) return;
        keyboard = true;
        dex.keyboardOn();
    }

    void keyboardOff() {
        if (!keyboard) return;
        keyboard = false;
        dex.keyboardOff();
    }

    /**
     * Types {@code text} into the focused field in DeX as key presses: injected ones for English,
     * the virtual keyboard's for what its layout has (Hebrew). False if it holds characters
     * neither can type (emoji), which are then skipped.
     */
    boolean type(CharSequence text) {
        return type(app, dex, keyboard, text);
    }

    /**
     * Types {@code text} as {@link #type(CharSequence)} does, for the touchpad and a computer
     * alike; {@code keyboard} is true once the virtual keyboard was plugged in. Any thread.
     */
    static boolean type(Context app, DexController dex, boolean keyboard, CharSequence text) {
        KeyCharacterMap injected = KeyCharacterMap.load(KeyCharacterMap.VIRTUAL_KEYBOARD);
        KeyCharacterMap layout = null;
        boolean all = true;
        char[] one = new char[1];
        for (int i = 0; i < text.length(); i++) {
            one[0] = text.charAt(i);
            KeyEvent[] events = injected.getEvents(one);
            if (events != null) {
                for (KeyEvent e : events) dex.injectKey(e);
                continue;
            }
            if (layout == null && keyboard) layout = keyboardLayout(app);
            byte[] reports = layout != null ? reports(layout.getEvents(one)) : null;
            if (reports != null) {
                dex.keyboardReports(reports);
            } else {
                all = false;
            }
        }
        return all;
    }

    /** The layout Android gave the virtual keyboard; null until it has it. */
    private static KeyCharacterMap keyboardLayout(Context app) {
        InputManager im = app.getSystemService(InputManager.class);
        for (int id : im.getInputDeviceIds()) {
            InputDevice d = im.getInputDevice(id);
            if (d != null && VirtualKeyboard.NAME.equals(d.getName())) return d.getKeyCharacterMap();
        }
        return null;
    }

    /** The virtual keyboard's reports for key events; null if it has no key for one of them. */
    private static byte[] reports(KeyEvent[] events) {
        if (events == null) return null;
        int[] keyCodes = new int[events.length];
        boolean[] down = new boolean[events.length];
        for (int i = 0; i < events.length; i++) {
            keyCodes[i] = events[i].getKeyCode();
            down[i] = events[i].getAction() == KeyEvent.ACTION_DOWN;
        }
        return VirtualKeyboard.reports(keyCodes, down);
    }

    /** A white arrow with a dark outline, its tip at the view's top-left corner. */
    private static final class Arrow extends View {
        private static final float[] SHAPE = {0, 0, 0, 17, 4.5f, 13, 7.5f, 20, 10.5f, 18.8f, 7.6f, 12.3f, 13, 12.3f};
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint edge = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();

        Arrow(Context c) {
            super(c);
            fill.setColor(0xFFFFFFFF);
            edge.setColor(0xFF202020);
            edge.setStyle(Paint.Style.STROKE);
            edge.setStrokeJoin(Paint.Join.ROUND);
        }

        @Override
        protected void onSizeChanged(int w, int h, int oldw, int oldh) {
            float unit = Math.min(w, h) / 21f;
            float inset = unit;  // room for the outline
            path.reset();
            for (int i = 0; i < SHAPE.length; i += 2) {
                float px = inset + SHAPE[i] * unit * 0.9f, py = inset + SHAPE[i + 1] * unit * 0.9f;
                if (i == 0) {
                    path.moveTo(px, py);
                } else {
                    path.lineTo(px, py);
                }
            }
            path.close();
            edge.setStrokeWidth(unit * 1.2f);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            canvas.drawPath(path, edge);
            canvas.drawPath(path, fill);
        }
    }
}
