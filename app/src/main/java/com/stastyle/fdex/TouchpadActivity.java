package com.stastyle.fdex;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.Canvas;
import android.graphics.Insets;
import android.graphics.Paint;
import android.graphics.Point;
import android.os.Bundle;
import android.os.SystemClock;
import android.text.InputType;
import android.util.Log;
import android.util.TypedValue;
import android.view.Display;
import android.view.HapticFeedbackConstants;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.Surface;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.WindowInsets;
import android.view.inputmethod.BaseInputConnection;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;
import android.view.inputmethod.InputMethodManager;
import android.widget.FrameLayout;
import android.widget.PopupMenu;
import android.widget.TextView;
import android.widget.Toast;

/**
 * The phone as the touchpad and keyboard of DeX on the TV: one finger moves the pointer, a tap
 * clicks, a two-finger tap right-clicks, two fingers scroll, and touch-and-hold starts a drag.
 * The phone's keyboard types into DeX as key presses, which covers what a US keyboard can type
 * (not Hebrew: a click on a text field in DeX brings up the phone's keyboard for the field
 * itself, which types anything until the touchpad is touched again). Under the pad: click and right-click
 * buttons, and DeX's Back, Home and Recents keys. Closes when DeX leaves the TV.
 *
 * <p>While it is in front, the service reads the touchscreen for it (see TouchScreen): once the
 * virtual mouse moves, Android's accessibility input filter takes the finger's touch away from
 * this window, so the pad's own touch events would end after the first move.
 */
public final class TouchpadActivity extends Activity implements DexController.Listener {

    static Intent intent(Context c) {
        return new Intent(c, TouchpadActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
    }

    private static final String TAG = FdexDisplayService.TAG;

    private DexController dex;
    private Pad pad;
    private boolean keyboardShown;
    /** The keyboard should be up whenever the touchpad has the focus. */
    private boolean keyboardWanted;
    private boolean untypableToldOnce;
    private final IFdexTouch.Stub touch = new IFdexTouch.Stub() {
        @Override
        public void fingers(float[] xy) {
            runOnUiThread(() -> pad.screenFingers(xy));
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        dex = DexController.get(this);
        if (!dex.onTv()) {
            Toast.makeText(this, R.string.touchpad_not_on_tv, Toast.LENGTH_SHORT).show();
            finish();
            return;
        }
        setContentView(R.layout.activity_touchpad);
        View root = findViewById(R.id.root);
        int gap = dp(16);
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            Insets bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.ime()
                    | WindowInsets.Type.displayCutout());
            v.setPadding(bars.left + gap, bars.top + dp(4), bars.right + gap, bars.bottom + gap);
            boolean shown = insets.isVisible(WindowInsets.Type.ime());
            // Shown, by the button or by a text field in DeX: wanted. Closed while the touchpad
            // has the focus: not. Gone with the focus, as a click in DeX takes it: still wanted.
            if (shown != keyboardShown && (shown || hasWindowFocus())) keyboardWanted = shown;
            keyboardShown = shown;
            return WindowInsets.CONSUMED;
        });

        String tv = Hero.deviceName(CastController.get(this).deviceName(),
                CastController.prefs(this).getString(CastController.PREF_HOST, null));
        ((TextView) findViewById(R.id.tv_name)).setText(tv != null ? tv : getString(R.string.touchpad_label));
        findViewById(R.id.close).setOnClickListener(v -> finish());
        View more = findViewById(R.id.more);
        more.setOnClickListener(v -> showMenu(more));

        pad = new Pad(this);
        pad.setBackgroundResource(R.drawable.bg_pad);
        ((FrameLayout) findViewById(R.id.pad_holder)).addView(pad, 0, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        findViewById(R.id.click).setOnClickListener(v -> click(v, MotionEvent.BUTTON_PRIMARY));
        findViewById(R.id.right_click).setOnClickListener(v -> click(v, MotionEvent.BUTTON_SECONDARY));
        findViewById(R.id.key_back).setOnClickListener(v -> key(v, KeyEvent.KEYCODE_BACK));
        findViewById(R.id.key_home).setOnClickListener(v -> key(v, KeyEvent.KEYCODE_HOME));
        findViewById(R.id.key_recents).setOnClickListener(v -> key(v, KeyEvent.KEYCODE_APP_SWITCH));
        findViewById(R.id.key_keyboard).setOnClickListener(v -> toggleKeyboard());

        pad.requestFocus();
        dex.addListener(this);
    }

    private void click(View v, int button) {
        TvPointer p = dex.pointer();
        if (p == null) return;
        v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
        p.click(button);
    }

    private void key(View v, int keyCode) {
        TvPointer p = dex.pointer();
        if (p == null) return;
        v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
        p.key(keyCode);
    }

    private void showMenu(View anchor) {
        PopupMenu menu = new PopupMenu(this, anchor);
        menu.getMenu().add(0, 1, 0, R.string.button_stop_casting);
        menu.getMenu().add(0, 2, 1, R.string.help_title);
        menu.setOnMenuItemClickListener(item -> {
            if (item.getItemId() == 1) {
                CastController.get(this).stop();
            } else {
                startActivity(new Intent(this, HelpActivity.class));
            }
            return true;
        });
        menu.show();
    }

    private int dp(int v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()));
    }

    private void toggleKeyboard() {
        keyboardWanted = !keyboardShown;
        if (keyboardWanted) {
            showKeyboard();
        } else {
            getSystemService(InputMethodManager.class).hideSoftInputFromWindow(pad.getWindowToken(), 0);
        }
    }

    private void showKeyboard() {
        TvPointer p = dex.pointer();
        if (p != null) p.keyboardOn();  // in time for the first letter beyond English
        pad.requestFocus();
        pad.getWindowInsetsController().show(WindowInsets.Type.ime());
    }

    /**
     * A click on the TV gives DeX the focus, and with it the keyboard; the next touch on the
     * touchpad takes both back, so the keyboard stays up while it is wanted.
     */
    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus && keyboardWanted) showKeyboard();
    }

    @Override
    public void onDexStateChanged(DexController.State state) {
        if (!dex.onTv()) finish();
    }

    @Override
    protected void onResume() {
        super.onResume();
        pad.listening = true;
        dex.touchOn(touch);
    }

    @Override
    protected void onPause() {
        pad.listening = false;
        dex.touchOff();
        pad.cancel();
        pad.fromScreen = false;
        super.onPause();
    }

    @Override
    protected void onStop() {
        // Off the touchpad: no button left held, no arrow of its own left standing on the TV, and
        // no keyboard left plugged in.
        TvPointer p = dex.pointer();
        if (p != null) {
            p.hide();
            p.keyboardOff();
        }
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        if (dex != null) dex.removeListener(this);
        super.onDestroy();
    }

    /** The touch surface; also the target of the phone's keyboard. */
    private final class Pad extends View {
        private static final long TAP_MS = 300;
        private static final long HOLD_MS = 450;
        /** Finger travel, in phone pixels, for one wheel notch. */
        private static final float SCROLL_PX = 50f;

        private final float slop;
        private float downX, downY, lastX, lastY;
        private long downTime;
        /** The fingers down now, and the most down at once in this touch. */
        private int count, fingers;
        private boolean moved, dragging;
        /** The touchscreen the service reads drives the pad, not the pad's own touch events. */
        boolean fromScreen;
        /** The activity is in front, so a touch on the pad is the pad's. */
        boolean listening;
        /** The touch read from the touchscreen: 1 started on the pad, -1 elsewhere, 0 none. */
        private int screenTouch;
        private final int[] onScreen = new int[2];
        private final Point screenSize = new Point();
        private final Paint dots = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint touchFill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint touchRing = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final float density;
        /** Where the fingers are, to draw: their centre in the pad, and how many; 0 for none. */
        private float touchX, touchY;
        private int touchCount;
        private final Runnable hold = () -> {
            TvPointer p = dex.pointer();
            if (p == null || moved || count != 1 || fingers != 1) return;
            dragging = true;
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
            p.press(MotionEvent.BUTTON_PRIMARY);
        };

        Pad(Context c) {
            super(c);
            slop = ViewConfiguration.get(c).getScaledTouchSlop();
            density = getResources().getDisplayMetrics().density;
            setFocusable(true);
            setFocusableInTouchMode(true);
            setContentDescription(getString(R.string.touchpad_hint));
            dots.setColor(getColor(R.color.pad_dots));
            int accent = getColor(R.color.primary);
            touchFill.setColor(accent);
            touchFill.setAlpha(0x38);
            touchRing.setColor(accent);
            touchRing.setStyle(Paint.Style.STROKE);
            touchRing.setStrokeWidth(2 * density);
        }

        @Override
        protected void onDraw(Canvas c) {
            float step = 24 * density, r = 1.5f * density;
            float x0 = (getWidth() % step + step) / 2, y0 = (getHeight() % step + step) / 2;
            for (float y = y0; y < getHeight(); y += step) {
                for (float x = x0; x < getWidth(); x += step) c.drawCircle(x, y, r, dots);
            }
            if (touchCount == 0) return;
            float radius = 28 * density;
            c.drawCircle(touchX, touchY, radius, touchFill);
            c.drawCircle(touchX, touchY, radius, touchRing);
            if (touchCount >= 2) c.drawCircle(touchX, touchY, radius + 10 * density, touchRing);
        }

        private void showTouch(int n, float x, float y) {
            if (n == touchCount && (n == 0 || (x == touchX && y == touchY))) return;
            touchCount = n;
            touchX = x;
            touchY = y;
            invalidate();
        }

        @Override
        public boolean onTouchEvent(MotionEvent ev) {
            if (fromScreen) return true;
            int action = ev.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_CANCEL) cancel();
            if (action == MotionEvent.ACTION_CANCEL) return true;
            int lifting = action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_POINTER_UP
                    ? ev.getActionIndex() : -1;
            float x = 0, y = 0;
            int n = 0;
            for (int i = 0; i < ev.getPointerCount(); i++) {
                if (i == lifting) continue;
                x += ev.getX(i);
                y += ev.getY(i);
                n++;
            }
            onFingers(n, n == 0 ? lastX : x / n, n == 0 ? lastY : y / n, ev.getEventTime());
            return true;
        }

        /**
         * The fingers on the touchscreen as the service reads it, from the first of them on in
         * place of the pad's own touch events. A touch is the pad's if it starts on the pad.
         */
        void screenFingers(float[] xy) {
            if (!listening) return;
            if (!fromScreen) {
                fromScreen = true;
                cancel();
            }
            int n = xy.length / 2;
            long now = SystemClock.uptimeMillis();
            if (n == 0) {
                if (screenTouch > 0) onFingers(0, lastX, lastY, now);
                screenTouch = 0;
                return;
            }
            Display d = getDisplay();
            if (d == null) return;
            d.getRealSize(screenSize);
            int rotation = d.getRotation();
            boolean sideways = rotation == Surface.ROTATION_90 || rotation == Surface.ROTATION_270;
            int w = sideways ? screenSize.y : screenSize.x;  // in the natural orientation
            int h = sideways ? screenSize.x : screenSize.y;
            getLocationOnScreen(onScreen);
            float x = 0, y = 0;
            for (int i = 0; i < n; i++) {
                float nx = xy[2 * i] * w, ny = xy[2 * i + 1] * h;
                switch (rotation) {
                    case Surface.ROTATION_90:
                        x += ny;
                        y += w - nx;
                        break;
                    case Surface.ROTATION_180:
                        x += w - nx;
                        y += h - ny;
                        break;
                    case Surface.ROTATION_270:
                        x += h - ny;
                        y += nx;
                        break;
                    default:
                        x += nx;
                        y += ny;
                }
            }
            x = x / n - onScreen[0];
            y = y / n - onScreen[1];
            if (screenTouch == 0) {
                screenTouch = x >= 0 && y >= 0 && x < getWidth() && y < getHeight() ? 1 : -1;
                Log.d(TAG, "touch at " + Math.round(x) + "," + Math.round(y) + " on a pad of "
                        + getWidth() + "x" + getHeight() + (screenTouch > 0 ? "" : ": not the pad's"));
            }
            if (screenTouch > 0) onFingers(n, x, y, now);
        }

        /**
         * The fingers on the pad: how many, and their centre in the pad's pixels; 0 once the last
         * one lifts. One finger moves the pointer, two scroll; a quick touch that stays put clicks.
         */
        private void onFingers(int n, float x, float y, long time) {
            showTouch(n, x, y);
            TvPointer p = dex.pointer();
            if (n == 0) {
                if (count == 0) return;
                count = 0;
                removeCallbacks(hold);
                if (p == null) return;
                if (dragging) {
                    dragging = false;
                    p.release();
                } else if (!moved && time - downTime < TAP_MS) {
                    p.click(fingers >= 2 ? MotionEvent.BUTTON_SECONDARY : MotionEvent.BUTTON_PRIMARY);
                }
                return;
            }
            if (count == 0) {
                downX = lastX = x;
                downY = lastY = y;
                downTime = time;
                count = fingers = n;
                moved = dragging = false;
                postDelayed(hold, HOLD_MS);
                return;
            }
            if (n != count) {
                // The fingers' centre jumps as one lands or lifts: go on from where it is now.
                fingers = Math.max(fingers, n);
                count = n;
                removeCallbacks(hold);
                downX += x - lastX;
                downY += y - lastY;
                lastX = x;
                lastY = y;
                return;
            }
            float dx = x - lastX, dy = y - lastY;
            lastX = x;
            lastY = y;
            if (!moved && Math.hypot(x - downX, y - downY) > slop) {
                moved = true;
                if (!dragging) removeCallbacks(hold);
            }
            if (!moved || p == null) return;
            if (n >= 2) {
                p.scroll(-dx / SCROLL_PX, dy / SCROLL_PX);  // content follows the fingers
            } else {
                p.moveBy(dx, dy);
            }
        }

        /** Ends the touch with no click, letting go of a drag. */
        void cancel() {
            showTouch(0, 0, 0);
            removeCallbacks(hold);
            count = 0;
            screenTouch = 0;
            if (dragging) {
                dragging = false;
                TvPointer p = dex.pointer();
                if (p != null) p.release();
            }
        }

        @Override
        public boolean onCheckIsTextEditor() {
            return true;
        }

        @Override
        public InputConnection onCreateInputConnection(EditorInfo out) {
            // No suggestions or autocorrect: each key goes to the TV as it is pressed. Plain text,
            // not a visible password, so the keyboard offers its other languages too.
            out.inputType = InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS;
            out.imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI | EditorInfo.IME_FLAG_NO_FULLSCREEN
                    | EditorInfo.IME_FLAG_NO_ENTER_ACTION;
            return new Keys(this);
        }
    }

    /** The phone keyboard's input, as key presses in DeX. */
    private final class Keys extends BaseInputConnection {
        /** The text the keyboard is still composing, as already typed into DeX. */
        private String composing = "";

        Keys(View view) {
            super(view, false);
        }

        @Override
        public boolean commitText(CharSequence text, int newCursorPosition) {
            replaceComposing(text.toString());
            composing = "";
            return true;
        }

        @Override
        public boolean setComposingText(CharSequence text, int newCursorPosition) {
            replaceComposing(text.toString());
            return true;
        }

        @Override
        public boolean finishComposingText() {
            composing = "";
            return true;
        }

        @Override
        public boolean deleteSurroundingText(int beforeLength, int afterLength) {
            TvPointer p = dex.pointer();
            if (p == null) return true;
            for (int i = 0; i < beforeLength; i++) p.key(KeyEvent.KEYCODE_DEL);
            for (int i = 0; i < afterLength; i++) p.key(KeyEvent.KEYCODE_FORWARD_DEL);
            return true;
        }

        @Override
        public boolean sendKeyEvent(KeyEvent event) {
            TvPointer p = dex.pointer();
            if (p != null) p.key(event);
            return true;
        }

        @Override
        public boolean performEditorAction(int actionCode) {
            TvPointer p = dex.pointer();
            if (p != null) p.key(KeyEvent.KEYCODE_ENTER);
            return true;
        }

        /** Types the change from the composing text to {@code text}: backspaces, then the new end. */
        private void replaceComposing(String text) {
            TvPointer p = dex.pointer();
            if (p == null) return;
            int same = 0;
            while (same < composing.length() && same < text.length() && composing.charAt(same) == text.charAt(same)) {
                same++;
            }
            for (int i = same; i < composing.length(); i++) p.key(KeyEvent.KEYCODE_DEL);
            String typed = text.substring(same);
            if (!typed.isEmpty() && !p.type(typed)) {
                text = text.substring(0, same);
                if (!untypableToldOnce) {
                    untypableToldOnce = true;
                    Toast.makeText(TouchpadActivity.this, R.string.touchpad_cannot_type, Toast.LENGTH_LONG).show();
                }
            }
            composing = text;
        }
    }
}
