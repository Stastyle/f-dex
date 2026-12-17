package com.stastyle.fdex;

import android.graphics.Color;
import android.graphics.Rect;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.Surface;

import androidx.annotation.NonNull;
import androidx.car.app.AppManager;
import androidx.car.app.CarContext;
import androidx.car.app.Screen;
import androidx.car.app.SurfaceCallback;
import androidx.car.app.SurfaceContainer;
import androidx.car.app.model.Action;
import androidx.car.app.model.ActionStrip;
import androidx.car.app.model.CarColor;
import androidx.car.app.model.CarIcon;
import androidx.car.app.model.Template;
import androidx.car.app.navigation.model.MessageInfo;
import androidx.car.app.navigation.model.NavigationTemplate;
import androidx.core.graphics.drawable.IconCompat;
import androidx.lifecycle.DefaultLifecycleObserver;
import androidx.lifecycle.LifecycleOwner;

import java.util.Arrays;

/**
 * DeX on the car's screen in Android Auto. F-Dex is a navigation app there, the only kind that
 * draws its own picture: DeX draws into the map's surface, and the taps and swipes Android Auto
 * hands the map go into DeX (see {@link CarGestures}). DeX takes the screen but a black column on
 * the right ({@link CarFrame}), where Android Auto's buttons go, so nothing covers it. While DeX
 * shows they are the Pan one, which Android Auto wants before it hands over swipes, and a blank
 * one, black and without an icon: Android Auto wants one there, and stops if there is none. DeX
 * stops on the phone. What happens goes to car.log too (see {@link CarLog}).
 *
 * <p>DeX goes to the car when F-Dex opens there, and stays there, unseen, while another app is on
 * the car's screen. It leaves when Android Auto ends, it is stopped on the phone, or the TV or a
 * computer takes it; then the car shows why, with "Show DeX here".
 */
final class CarScreen extends Screen implements SurfaceCallback, DexController.Listener {

    /** How long a finger stays down for a tap, and between the two taps of a double tap. */
    private static final long TAP_MS = 40;
    private static final long TAP_GAP_MS = 80;
    /** A swipe's moves come this close; after a longer pause a move starts a new swipe. */
    private static final long SWIPE_GAP_MS = 300;
    /** How often a glide turns the wheel. */
    private static final long GLIDE_STEP_MS = 16;
    /**
     * The column on the right of the car's screen left to Android Auto's buttons: they are about
     * 62 dp across, 12 dp from the edge.
     */
    private static final float COLUMN_DP = 88;

    private final DexController dex;
    private final CarLog log;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final CarGestures gestures = new CarGestures();

    /** The car's surface and its width; null while there is none. */
    private Surface surface;
    private int screenWidth;
    /** DeX's size on the car's screen: as high, less the column. */
    private int width;
    private int height;
    /** Where DeX draws to show beside the column; null if OpenGL failed, and DeX takes the whole surface. */
    private CarFrame frame;
    /** DeX was sent to the car from here and has not left. */
    private boolean ours;
    /** DeX left the car: it waits for "Show DeX here". */
    private boolean paused;
    /** The last spot tapped; negative if none. */
    private float lastX = -1;
    private float lastY = -1;
    /** Where the wheel scrolls for this swipe (see CarGestures.scrollSpot), when it last moved, how often and how far. */
    private float[] spot;
    private long swipeAt;
    private int moves;
    private float swipedX;
    private float swipedY;
    /** A fling's glide while it goes on: its speed, its start (uptime ms), how far it has gone, its end. */
    private float glideX;
    private float glideY;
    private long glideStart;
    private long glideDone;
    private long glideMs;
    private final Runnable glide = this::glideOn;

    CarScreen(@NonNull CarContext car) {
        super(car);
        dex = DexController.get(car);
        log = new CarLog(car);
        dex.addListener(this);
        car.getCarService(AppManager.class).setSurfaceCallback(this);
        getLifecycle().addObserver(new DefaultLifecycleObserver() {
            @Override
            public void onDestroy(@NonNull LifecycleOwner owner) {
                ended();
            }
        });
    }

    /** Android Auto ended, or F-Dex was closed there: DeX leaves the car. */
    private void ended() {
        log.i("session ends");
        main.removeCallbacksAndMessages(null);
        dex.removeListener(this);
        CarFrame f = frame;
        frame = null;
        if (f != null) f.show(null, 0, 0);
        // The frame goes once the display has let go of it.
        if (ours) {
            dex.leaveCar(f != null ? f::release : () -> {});
        } else if (f != null) {
            f.release();
        }
        ours = false;
        if (surface != null) surface.release();
        surface = null;
    }

    // ---- the template ----

    @NonNull
    @Override
    public Template onGetTemplate() {
        CarContext car = getCarContext();
        boolean here = ours && dex.state() == DexController.State.ON;
        // Android Auto wants a button here, and stops without one. While DeX shows, the button is
        // black, on the black column, and has no icon; DeX stops on the phone.
        Action button = ours
                ? new Action.Builder()
                        .setIcon(new CarIcon.Builder(IconCompat.createWithResource(car, R.drawable.ic_blank))
                                .build())
                        .setBackgroundColor(CarColor.createCustom(Color.BLACK, Color.BLACK))
                        .setFlags(Action.FLAG_PRIMARY)
                        .setOnClickListener(() -> { })
                        .build()
                : new Action.Builder()
                        .setTitle(car.getString(R.string.car_show))
                        .setOnClickListener(this::showHere)
                        .build();
        Action pan = new Action.Builder(Action.PAN)
                .setIcon(new CarIcon.Builder(IconCompat.createWithResource(car, R.drawable.ic_pan))
                        .setTint(CarColor.DEFAULT)
                        .build())
                .build();
        NavigationTemplate.Builder t = new NavigationTemplate.Builder()
                .setActionStrip(new ActionStrip.Builder().addAction(button).build())
                .setMapActionStrip(new ActionStrip.Builder().addAction(pan).build());
        if (!here) t.setNavigationInfo(message());
        return t.build();
    }

    /** Why DeX is not on the car's screen, or that it is on its way. */
    private MessageInfo message() {
        CarContext car = getCarContext();
        int title;
        String text;
        if (ours) {
            title = R.string.car_starting;
            text = car.getString(R.string.car_starting_text);
        } else {
            switch (dex.where()) {
                case TV:
                    title = R.string.car_on_tv;
                    break;
                case PC:
                    title = R.string.car_on_pc;
                    break;
                default:
                    title = dex.isActive() ? R.string.car_on_phone : R.string.car_off;
                    break;
            }
            String error = dex.isActive() ? null : dex.lastError();
            if (error != null) title = R.string.car_failed;
            text = error != null ? MainActivity.describe(car, error) : car.getString(R.string.car_show_text);
        }
        return new MessageInfo.Builder(car.getString(title)).setText(text).build();
    }

    private void showHere() {
        paused = false;
        show();
    }

    @Override
    public void onDexStateChanged(DexController.State state) {
        if (ours && !dex.inCar()) {
            // DeX stopped, or the TV or a computer took it.
            log.i("DeX left the car (" + dex.where() + ", " + state + ")");
            ours = false;
            paused = true;
        }
        invalidate();
    }

    // ---- the surface ----

    @Override
    public void onSurfaceAvailable(@NonNull SurfaceContainer c) {
        Surface s = c.getSurface();
        if (s == null) return;
        Surface old = surface;
        surface = s;
        screenWidth = c.getWidth();
        height = c.getHeight();
        log.i("screen " + screenWidth + "x" + height + " at " + c.getDpi() + " dpi, car API "
                + getCarContext().getCarAppApiLevel());
        width = Math.max(1, screenWidth - Math.round(COLUMN_DP * c.getDpi() / 160f));
        if (frame == null) {
            try {
                frame = new CarFrame(width, height);
            } catch (IllegalStateException e) {
                log.i("DeX takes the whole screen: " + e.getMessage());
            }
        } else {
            frame.resize(width, height);
        }
        if (frame != null) {
            frame.show(s, screenWidth, height);
        } else {
            width = screenWidth;
        }
        if (!paused) show();
        // The display (or the frame) holds its own reference to the old one, if it still draws there.
        if (old != null && old != s) old.release();
    }

    /** Where DeX draws: the frame, or else the car's surface itself. */
    private Surface target() {
        return frame != null ? frame.input() : surface;
    }

    /** DeX onto the car's screen, at its size. */
    private void show() {
        if (surface == null || width <= 0 || height <= 0) return;
        int dpi = dpi();
        ours = true;
        dex.showInCar(target(), width, height, dpi).whenComplete((id, e) -> main.post(this::invalidate));
        log.i("DeX at " + width + "x" + height + " " + dpi + " dpi");
        invalidate();
    }

    /** DeX's density on the car's screen, at the desktop size setting as it is now. */
    private int dpi() {
        return Density.carDpi(width, height, Density.level(getCarContext()));
    }

    @Override
    public void onSurfaceDestroyed(@NonNull SurfaceContainer c) {
        Surface s = surface;
        surface = null;
        if (s == null) return;
        log.i("screen gone");
        if (frame != null) frame.show(null, 0, 0);
        if (ours) dex.parkInCar(frame != null ? frame.input() : s);
        s.release();
    }

    @Override
    public void onVisibleAreaChanged(@NonNull Rect visibleArea) {
        log.i("visible " + visibleArea.toShortString());
    }

    @Override
    public void onStableAreaChanged(@NonNull Rect stableArea) {
        log.i("stable " + stableArea.toShortString());
    }

    // ---- touches ----

    /** True while DeX shows on the car's screen and takes its touches. */
    private boolean live() {
        return ours && surface != null && dex.state() == DexController.State.ON && dex.inCar();
    }

    @Override
    public void onClick(float x, float y) {
        // Not in the column beside DeX.
        if (!live() || x >= width) return;
        stopGlide();
        endSwipe();
        taps(x, y, 1);
    }

    /**
     * A swipe moves the content under the finger as the mouse wheel would: over the window the
     * user works in, which CarGestures.scrollSpot finds when the swipe starts.
     */
    @Override
    public void onScroll(float distanceX, float distanceY) {
        if (!live()) return;
        stopGlide();
        long now = SystemClock.uptimeMillis();
        if (spot == null || now - swipeAt > SWIPE_GAP_MS) {
            endSwipe();
            int[] windows = dex.appWindows();
            spot = CarGestures.scrollSpot(lastX, lastY, windows, width, height, dpi());
            log.i("swipe at " + Math.round(spot[0]) + "," + Math.round(spot[1]) + " (tapped "
                    + Math.round(lastX) + "," + Math.round(lastY) + ", windows " + Arrays.toString(windows) + ")");
        }
        swipeAt = now;
        moves++;
        swipedX += distanceX;
        swipedY += distanceY;
        wheel(distanceX, distanceY);
    }

    /** The finger left the screen moving: the content glides on, slowing down, as a list's does. */
    @Override
    public void onFling(float velocityX, float velocityY) {
        if (!live() || spot == null) {
            log.i("fling " + Math.round(velocityX) + "," + Math.round(velocityY) + " without a swipe");
            return;
        }
        stopGlide();
        glideX = CarGestures.glideSpeed(velocityX, swipedX);
        glideY = CarGestures.glideSpeed(velocityY, swipedY);
        int dpi = dpi();
        glideMs = Math.min(2000, Math.max(CarGestures.glideMs(glideX, dpi), CarGestures.glideMs(glideY, dpi)));
        log.i("fling " + Math.round(velocityX) + "," + Math.round(velocityY) + ": glides "
                + Math.round(glideX) + "," + Math.round(glideY) + " px/s for " + glideMs + " ms");
        endSwipe();
        if (glideMs <= 0) return;
        glideStart = SystemClock.uptimeMillis();
        glideDone = 0;
        main.postDelayed(glide, GLIDE_STEP_MS);
    }

    private void glideOn() {
        if (!live() || spot == null) return;
        long t = Math.min(glideMs, SystemClock.uptimeMillis() - glideStart);
        wheel(CarGestures.glide(glideX, glideDone, t), CarGestures.glide(glideY, glideDone, t));
        glideDone = t;
        if (t < glideMs) main.postDelayed(glide, GLIDE_STEP_MS);
    }

    private void stopGlide() {
        main.removeCallbacks(glide);
    }

    /** Logs the swipe that ended, if any. */
    private void endSwipe() {
        if (moves == 0) return;
        log.i("swiped " + moves + " moves, " + Math.round(swipedX) + "," + Math.round(swipedY) + " px");
        moves = 0;
        swipedX = 0;
        swipedY = 0;
    }

    /** The mouse wheel at the swipe's spot, turned to move the content {@code dx}, {@code dy} pixels (as onScroll's). */
    private void wheel(float dx, float dy) {
        float[] notches = CarGestures.wheel(dx, dy, dpi());
        long now = SystemClock.uptimeMillis();
        MotionEvent.PointerProperties props = new MotionEvent.PointerProperties();
        props.id = 0;
        props.toolType = MotionEvent.TOOL_TYPE_MOUSE;
        MotionEvent.PointerCoords coords = new MotionEvent.PointerCoords();
        coords.x = spot[0];
        coords.y = spot[1];
        coords.setAxisValue(MotionEvent.AXIS_HSCROLL, notches[0]);
        coords.setAxisValue(MotionEvent.AXIS_VSCROLL, notches[1]);
        MotionEvent ev = MotionEvent.obtain(now, now, MotionEvent.ACTION_SCROLL, 1,
                new MotionEvent.PointerProperties[]{props}, new MotionEvent.PointerCoords[]{coords},
                0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_MOUSE, 0);
        dex.injectMotion(ev);
        ev.recycle();
    }

    @Override
    public void onScale(float focusX, float focusY, float scaleFactor) {
        if (!live() || focusX >= width) return;
        stopGlide();
        endSwipe();
        log.i("scale " + Math.round(focusX) + "," + Math.round(focusY) + " x" + scaleFactor);
        if (!gestures.scale(SystemClock.uptimeMillis(), focusX, focusY, scaleFactor)) return;
        main.postDelayed(() -> {
            if (live() && gestures.settled(SystemClock.uptimeMillis())) taps(focusX, focusY, 2);
        }, CarGestures.SETTLE_MS);
    }

    /** {@code count} quick touches at a spot on the car's screen. */
    private void taps(float x, float y, int count) {
        float px = CarGestures.clamp(x, width);
        float py = CarGestures.clamp(y, height);
        lastX = px;
        lastY = py;
        log.i("tap " + Math.round(px) + "," + Math.round(py) + (count > 1 ? " x" + count : ""));
        long start = SystemClock.uptimeMillis();
        for (int i = 0; i < count; i++) {
            long down = start + i * (TAP_MS + TAP_GAP_MS);
            main.postAtTime(() -> touch(MotionEvent.ACTION_DOWN, down, down, px, py), down);
            main.postAtTime(() -> touch(MotionEvent.ACTION_UP, down, down + TAP_MS, px, py), down + TAP_MS);
        }
    }

    private void touch(int action, long downTime, long time, float x, float y) {
        MotionEvent.PointerProperties props = new MotionEvent.PointerProperties();
        props.id = 0;
        props.toolType = MotionEvent.TOOL_TYPE_FINGER;
        MotionEvent.PointerCoords coords = new MotionEvent.PointerCoords();
        coords.x = x;
        coords.y = y;
        coords.pressure = 1f;
        coords.size = 0.1f;
        MotionEvent ev = MotionEvent.obtain(downTime, time, action, 1,
                new MotionEvent.PointerProperties[]{props}, new MotionEvent.PointerCoords[]{coords},
                0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0);
        dex.injectMotion(ev);
        ev.recycle();
    }
}
