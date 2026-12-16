package com.stastyle.fdex;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.Insets;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.WindowInsets;
import android.view.inputmethod.BaseInputConnection;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

/**
 * The phone as the touchpad and keyboard of DeX on the TV: one finger moves the pointer, a tap
 * clicks, a two-finger tap right-clicks, two fingers scroll, and touch-and-hold starts a drag.
 * The phone's keyboard types into DeX as key presses, which covers what a US keyboard can type
 * (not Hebrew: DeX's own keyboard on the TV does that). Closes when DeX leaves the TV.
 */
public final class TouchpadActivity extends Activity implements DexController.Listener {

    static Intent intent(Context c) {
        return new Intent(c, TouchpadActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
    }

    private DexController dex;
    private Pad pad;
    private boolean keyboardShown;
    private boolean untypableToldOnce;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        dex = DexController.get(this);
        if (!dex.onTv()) {
            finish();
            return;
        }
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int gap = dp(16);
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            Insets bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.ime()
                    | WindowInsets.Type.displayCutout());
            v.setPadding(bars.left + gap, bars.top + gap, bars.right + gap, bars.bottom + gap);
            return WindowInsets.CONSUMED;
        });

        TextView hint = new TextView(this);
        hint.setText(R.string.touchpad_hint);
        hint.setGravity(Gravity.CENTER);
        root.addView(hint, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        pad = new Pad(this);
        GradientDrawable surface = new GradientDrawable();
        surface.setCornerRadius(dp(24));
        surface.setColor(0x24808080);
        pad.setBackground(surface);
        LinearLayout.LayoutParams padParams = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f);
        padParams.setMargins(0, gap, 0, gap);
        root.addView(pad, padParams);

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.addView(button(R.string.touchpad_back, v -> {
            TvPointer p = dex.pointer();
            if (p != null) p.key(KeyEvent.KEYCODE_BACK);
        }));
        bar.addView(button(R.string.touchpad_keyboard, v -> toggleKeyboard()));
        bar.addView(button(R.string.button_cast_stop, v -> CastController.get(this).stop()));
        root.addView(bar, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        setContentView(root);
        pad.requestFocus();
        dex.addListener(this);
    }

    private Button button(int text, View.OnClickListener click) {
        Button b = new Button(this);
        b.setText(text);
        b.setOnClickListener(click);
        b.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        return b;
    }

    private int dp(int v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()));
    }

    private void toggleKeyboard() {
        InputMethodManager imm = getSystemService(InputMethodManager.class);
        keyboardShown = !keyboardShown;
        if (keyboardShown) {
            pad.requestFocus();
            imm.showSoftInput(pad, 0);
        } else {
            imm.hideSoftInputFromWindow(pad.getWindowToken(), 0);
        }
    }

    @Override
    public void onDexStateChanged(DexController.State state) {
        if (!dex.onTv()) finish();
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
        private int fingers;
        private boolean moved, dragging, regrip;
        private final Runnable hold = () -> {
            TvPointer p = dex.pointer();
            if (p == null || moved || fingers != 1) return;
            dragging = true;
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
            p.press(MotionEvent.BUTTON_PRIMARY);
        };

        Pad(Context c) {
            super(c);
            slop = ViewConfiguration.get(c).getScaledTouchSlop();
            setFocusable(true);
            setFocusableInTouchMode(true);
        }

        @Override
        public boolean onTouchEvent(MotionEvent ev) {
            TvPointer p = dex.pointer();
            if (p == null) return true;
            switch (ev.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downX = lastX = ev.getX();
                    downY = lastY = ev.getY();
                    downTime = ev.getEventTime();
                    fingers = 1;
                    moved = dragging = regrip = false;
                    postDelayed(hold, HOLD_MS);
                    break;
                case MotionEvent.ACTION_POINTER_DOWN:
                case MotionEvent.ACTION_POINTER_UP:
                    fingers = Math.max(fingers, ev.getPointerCount());
                    removeCallbacks(hold);
                    regrip = true;  // the fingers' centre jumps; measure from the next move
                    break;
                case MotionEvent.ACTION_MOVE: {
                    float x = 0, y = 0;
                    int n = ev.getPointerCount();
                    for (int i = 0; i < n; i++) {
                        x += ev.getX(i);
                        y += ev.getY(i);
                    }
                    x /= n;
                    y /= n;
                    float dx = x - lastX, dy = y - lastY;
                    lastX = x;
                    lastY = y;
                    if (regrip) {
                        regrip = false;
                        break;
                    }
                    if (!moved && Math.hypot(ev.getX() - downX, ev.getY() - downY) > slop) {
                        moved = true;
                        if (!dragging) removeCallbacks(hold);
                    }
                    if (!moved) break;
                    if (n >= 2) {
                        p.scroll(-dx / SCROLL_PX, dy / SCROLL_PX);  // content follows the fingers
                    } else {
                        // Faster swipes go further, so one swipe crosses the TV.
                        float gain = Math.min(3f, 1f + (float) Math.hypot(dx, dy) / 15f);
                        p.moveBy(dx * gain, dy * gain);
                    }
                    break;
                }
                case MotionEvent.ACTION_UP:
                    removeCallbacks(hold);
                    if (dragging) {
                        p.release();
                    } else if (!moved && ev.getEventTime() - downTime < TAP_MS) {
                        p.click(fingers >= 2 ? MotionEvent.BUTTON_SECONDARY : MotionEvent.BUTTON_PRIMARY);
                    }
                    break;
                case MotionEvent.ACTION_CANCEL:
                    removeCallbacks(hold);
                    if (dragging) p.release();
                    break;
            }
            return true;
        }

        @Override
        public boolean onCheckIsTextEditor() {
            return true;
        }

        @Override
        public InputConnection onCreateInputConnection(EditorInfo out) {
            // No suggestions or autocorrect: each key goes to the TV as it is pressed.
            out.inputType = InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD;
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
