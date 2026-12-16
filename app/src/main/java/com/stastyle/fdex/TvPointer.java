package com.stastyle.fdex;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.hardware.display.DisplayManager;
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
 * The mouse of DeX on the TV, driven by the phone's touchpad: moves, clicks, drags, scrolls and
 * keys go into the DeX display as injected mouse and key events. Injected mouse events show no
 * pointer, so this draws one, as a small overlay window on the DeX display placed one pixel right
 * of and below the hot spot: input never passes through it (Android blocks input that passes
 * through another app's overlay). Main thread.
 */
final class TvPointer {

    private static final String TAG = FdexDisplayService.TAG;
    /** The arrow's size in dp of the TV desktop. */
    private static final int SIZE_DP = 24;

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

    TvPointer(Context app, DexController dex, int displayId, int width, int height) {
        this.app = app;
        this.dex = dex;
        this.displayId = displayId;
        this.width = width;
        this.height = height;
        x = width / 2f;
        y = height / 2f;
    }

    /** Puts the arrow on the TV; without the overlay permission the pointer still works, unseen. */
    void show() {
        Display d = app.getSystemService(DisplayManager.class).getDisplay(displayId);
        if (d == null) {
            Log.w(TAG, "pointer: no display " + displayId);
            return;
        }
        try {
            Context c = app.createDisplayContext(d)
                    .createWindowContext(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null);
            int size = Math.round(SIZE_DP * c.getResources().getDisplayMetrics().density);
            WindowManager.LayoutParams p = new WindowManager.LayoutParams(size, size,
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
        }
    }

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

    /** Moves the pointer by a distance in TV pixels; drags while a button is down. */
    void moveBy(float dx, float dy) {
        x = Math.max(0, Math.min(width - 1, x + dx));
        y = Math.max(0, Math.min(height - 1, y + dy));
        if (params != null) place();
        send(buttons != 0 ? MotionEvent.ACTION_MOVE : MotionEvent.ACTION_HOVER_MOVE, 0, 0);
    }

    /** Presses {@code button} (a MotionEvent BUTTON_ constant) where the pointer is. */
    void press(int button) {
        if (buttons != 0) return;
        buttons = button;
        downTime = SystemClock.uptimeMillis();
        send(MotionEvent.ACTION_DOWN, 0, 0);
    }

    void release() {
        if (buttons == 0) return;
        buttons = 0;
        send(MotionEvent.ACTION_UP, 0, 0);
    }

    void click(int button) {
        press(button);
        release();
    }

    /** Scrolls by wheel notches: positive {@code v} scrolls up, positive {@code h} right. */
    void scroll(float h, float v) {
        send(MotionEvent.ACTION_SCROLL, h, v);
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

    /**
     * Types {@code text} into the focused field in DeX as key presses; false if it holds
     * characters a keyboard cannot type (Hebrew, emoji), which are then skipped.
     */
    boolean type(CharSequence text) {
        KeyEvent[] events = KeyCharacterMap.load(KeyCharacterMap.VIRTUAL_KEYBOARD)
                .getEvents(text.toString().toCharArray());
        if (events == null) return false;
        for (KeyEvent e : events) dex.injectKey(e);
        return true;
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
