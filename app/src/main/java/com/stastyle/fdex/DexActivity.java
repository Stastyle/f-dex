package com.stastyle.fdex;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.widget.Toast;

/**
 * The DeX desktop on the phone's screen: a full-screen SurfaceView that the DeX display draws
 * into, with every touch, mouse and key event (except volume and power) passed on to it.
 * Leaving it keeps DeX running in the background; the tile or the notification ends it. While
 * DeX is on the TV the phone is a touchpad instead ({@link TouchpadActivity}).
 */
public final class DexActivity extends Activity implements SurfaceHolder.Callback, DexController.Listener {

    private DexController dex;
    private SurfaceView view;
    private final int[] origin = new int[2];
    /** DeX went to the TV, a computer or the car: finishing here must not end it. */
    private boolean handedOver;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        dex = DexController.get(this);
        if (dex.where() != DexController.Where.PHONE) {
            // Not taken back from there: the touchpad for the TV, the card with Stop for a computer or the car.
            handedOver = true;
            startActivity(dex.onTv() ? TouchpadActivity.intent(this) : new Intent(this, MainActivity.class));
            finish();
            return;
        }
        getWindow().getAttributes().layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        view = new SurfaceView(this);
        view.getHolder().addCallback(this);
        setContentView(view);
        dex.addListener(this);
    }

    @Override
    protected void onResume() {
        super.onResume();
        hideSystemBars();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) hideSystemBars();
    }

    private void hideSystemBars() {
        WindowInsetsController c = getWindow().getInsetsController();
        if (c == null) return;
        c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
        c.hide(WindowInsets.Type.systemBars());
    }

    @Override
    public void surfaceCreated(SurfaceHolder holder) {
    }

    @Override
    public void surfaceChanged(SurfaceHolder holder, int format, int width, int height) {
        view.getLocationInWindow(origin);
        dex.attach(holder.getSurface(), width, height, Density.dpi(this));
    }

    @Override
    public void surfaceDestroyed(SurfaceHolder holder) {
        dex.detach();
    }

    @Override
    public void onDexStateChanged(DexController.State state) {
        if (dex.where() != DexController.Where.PHONE) {
            handedOver = true;  // casting, a computer or the car took DeX; the phone is the phone again
            finish();
            return;
        }
        if (state != DexController.State.OFF) return;
        String error = dex.lastError();
        if (error != null) {
            Toast.makeText(this, getString(R.string.toast_failed, MainActivity.describe(this, error)), Toast.LENGTH_LONG).show();
            startActivity(new Intent(this, MainActivity.class));
        }
        finish();
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        forward(ev);
        return true;
    }

    @Override
    public boolean dispatchGenericMotionEvent(MotionEvent ev) {
        if (!ev.isFromSource(InputDevice.SOURCE_CLASS_POINTER)) return super.dispatchGenericMotionEvent(ev);
        forward(ev); // mouse hover, buttons and wheel
        return true;
    }

    /** Window coordinates are display coordinates once the SurfaceView's offset is taken off. */
    private void forward(MotionEvent ev) {
        MotionEvent copy = MotionEvent.obtain(ev);
        if (origin[0] != 0 || origin[1] != 0) copy.offsetLocation(-origin[0], -origin[1]);
        dex.injectMotion(copy);
        copy.recycle();
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent ev) {
        if (staysOnPhone(ev.getKeyCode())) return super.dispatchKeyEvent(ev);
        dex.injectKey(new KeyEvent(ev)); // Back goes to DeX too
        return true;
    }

    private static boolean staysOnPhone(int keyCode) {
        switch (keyCode) {
            case KeyEvent.KEYCODE_VOLUME_UP:
            case KeyEvent.KEYCODE_VOLUME_DOWN:
            case KeyEvent.KEYCODE_VOLUME_MUTE:
            case KeyEvent.KEYCODE_POWER:
            case KeyEvent.KEYCODE_CAMERA:
            case KeyEvent.KEYCODE_HEADSETHOOK:
            case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE:
            case KeyEvent.KEYCODE_MEDIA_PLAY:
            case KeyEvent.KEYCODE_MEDIA_PAUSE:
            case KeyEvent.KEYCODE_MEDIA_NEXT:
            case KeyEvent.KEYCODE_MEDIA_PREVIOUS:
            case KeyEvent.KEYCODE_MEDIA_STOP:
                return true;
            default:
                return false;
        }
    }

    @Override
    protected void onDestroy() {
        dex.removeListener(this);
        // Swiped away from Recents: end DeX (a no-op when it already ended).
        if (isFinishing() && !handedOver) dex.stop();
        super.onDestroy();
    }
}
