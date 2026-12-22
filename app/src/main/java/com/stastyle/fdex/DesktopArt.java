package com.stastyle.fdex;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.util.AttributeSet;
import android.view.View;

/**
 * A made-up desktop, drawn: a Files and a Notes window side by side on the open foldable, a TV, a
 * computer's browser or a car's screen. Nothing in it is real, so it shows no one's files. Its text and
 * icons follow a desktop size level, the way DeX's own do: smaller ones fit more.
 */
public final class DesktopArt extends View {
    static final int FOLDABLE = 0, SCREEN = 1, TV_SEPARATE = 2, TV_MIRROR = 3, LAPTOP = 4, CAR = 5;

    /** Width over height of each picture, frame and all. */
    private static final float[] ASPECT = {1.25f, 1.6f, 1.95f, 1.95f, 1.6f, 2.1f};
    private static final String[] FOLDERS = {"Documents", "Photos", "Music", "Work", "Travel", "Recipes",
            "Projects", "Receipts", "School", "Videos", "Backups", "Garden", "Ideas", "Design", "Books",
            "Games", "Archive", "Drafts", "Family", "Taxes"};
    private static final String[] PLACES = {"Recent", "Favorites", "Phone", "Downloads", "Cloud", "Trash"};
    private static final String[] TASKS = {"Review plans", "Send estimate", "Book site visit", "Order samples",
            "Call the bank", "Share photos", "Update budget", "Plan next week", "Pay invoices", "Renew insurance"};
    private static final int[] APP_COLORS = {0xFF7CB8FF, 0xFFFFC857, 0xFF7CE0A6, 0xFFFF8A80, 0xFFB39DDB,
            0xFF4FC3F7, 0xFFFFAB76, 0xFF80CBC4};

    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Typeface regular = Typeface.create("sans-serif", Typeface.NORMAL);
    private final Typeface medium = Typeface.create("sans-serif-medium", Typeface.NORMAL);
    private final Path path = new Path();
    private final RectF r = new RectF();
    private final Drawable gear, wifi;
    private final int frame, frameEdge;
    private final float dp;
    private int mode = FOLDABLE;
    /** The size of text and icons against Normal. */
    private float k = 1f;
    private ValueAnimator anim;
    /** The most of the screen's height the drawing may take. */
    private float most = 0.4f;

    public DesktopArt(Context context) {
        this(context, null);
    }

    public DesktopArt(Context context, AttributeSet attrs) {
        super(context, attrs);
        dp = getResources().getDisplayMetrics().density;
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeCap(Paint.Cap.ROUND);
        line.setStrokeJoin(Paint.Join.ROUND);
        gear = context.getDrawable(R.drawable.ic_settings).mutate();
        wifi = context.getDrawable(R.drawable.ic_wifi).mutate();
        frame = context.getColor(R.color.art_frame);
        frameEdge = context.getColor(R.color.art_frame_edge);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
    }

    /** The most of the screen's height the drawing takes, as a share of it. */
    void setMostOfScreen(float share) {
        most = share;
        requestLayout();
    }

    void setMode(int mode) {
        if (this.mode == mode) return;
        this.mode = mode;
        requestLayout();
        invalidate();
    }

    /** Shows text and icons at a desktop size level; animates from the last one if asked. */
    void setLevel(int level, boolean animate) {
        if (level < 0 || level >= Density.FACTORS.length) level = Density.DEFAULT_LEVEL;
        float to = Density.FACTORS[level] / Density.FACTORS[Density.DEFAULT_LEVEL];
        if (anim != null) anim.cancel();
        if (!animate || !isLaidOut() || to == k) {
            k = to;
            invalidate();
            return;
        }
        anim = ValueAnimator.ofFloat(k, to).setDuration(240);
        anim.addUpdateListener(a -> {
            k = (float) a.getAnimatedValue();
            invalidate();
        });
        anim.start();
    }

    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        int w = MeasureSpec.getSize(widthSpec);
        int h = Math.round(w / ASPECT[mode] * 1.04f);
        // Never more than a share of the screen's height, so what is under it stays in sight.
        setMeasuredDimension(w, Math.min(h, Math.round(getResources().getDisplayMetrics().heightPixels * most)));
    }

    @Override
    protected void onDraw(Canvas c) {
        float pad = 2 * dp;
        float w = getWidth() - 2 * pad, h = getHeight() - 2 * pad;
        float dw = Math.min(w, h * ASPECT[mode]), dh = dw / ASPECT[mode];
        RectF box = new RectF(0, 0, dw, dh);
        box.offset(pad + (w - dw) / 2, pad + (h - dh) / 2);
        switch (mode) {
            case SCREEN -> drawScreen(c, box);
            case TV_SEPARATE, TV_MIRROR -> drawTv(c, box, mode == TV_SEPARATE);
            case LAPTOP -> drawLaptop(c, box);
            case CAR -> drawCar(c, box);
            default -> drawFoldable(c, box);
        }
    }

    // ---- Devices.

    private void framed(Canvas c, RectF b, float radius, int color) {
        fill.setShader(null);
        fill.setColor(color);
        c.drawRoundRect(b, radius, radius, fill);
        line.setColor(frameEdge);
        line.setStrokeWidth(1.2f * dp);
        c.drawRoundRect(b, radius, radius, line);
    }

    private void drawFoldable(Canvas c, RectF b) {
        float wd = b.width();
        framed(c, b, wd * 0.05f, frame);
        RectF s = inset(b, wd * 0.03f);
        drawDesktop(c, s, wd * 0.03f);
        // The fold: a crease down the middle of the screen and notches in the frame.
        fill.setColor(0x26000000);
        c.drawRect(s.centerX() - 0.6f * dp, s.top, s.centerX() + 0.6f * dp, s.bottom, fill);
        line.setColor(frameEdge);
        line.setStrokeWidth(1.6f * dp);
        c.drawLine(b.centerX(), b.top + 1, b.centerX(), s.top - 1, line);
        c.drawLine(b.centerX(), s.bottom + 1, b.centerX(), b.bottom - 1, line);
    }

    private void drawScreen(Canvas c, RectF b) {
        float wd = b.width();
        framed(c, b, wd * 0.03f, frame);
        drawDesktop(c, inset(b, wd * 0.018f), wd * 0.02f);
    }

    /** The TV, and the phone beside it: its own home screen when apart, the same as the TV's when not. */
    private void drawTv(Canvas c, RectF b, boolean separate) {
        float wd = b.width();
        RectF tv = new RectF(b.left, b.top, b.left + wd * 0.76f, b.top + wd * 0.76f * 9 / 16);
        // The stand.
        fill.setShader(null);
        fill.setColor(frame);
        float neck = wd * 0.025f;
        c.drawRect(tv.centerX() - neck, tv.bottom, tv.centerX() + neck, b.bottom - wd * 0.012f, fill);
        r.set(tv.centerX() - wd * 0.12f, b.bottom - wd * 0.016f, tv.centerX() + wd * 0.12f, b.bottom);
        c.drawRoundRect(r, wd * 0.008f, wd * 0.008f, fill);
        framed(c, tv, wd * 0.012f, 0xFF070B12);
        RectF screen = inset(tv, wd * 0.012f);
        RectF phone = new RectF(0, 0, wd * 0.2f, wd * 0.2f * 2.1f);
        phone.offsetTo(b.right - phone.width(), b.bottom - phone.height());
        if (separate) {
            drawDesktop(c, screen, wd * 0.004f);
        } else {
            fill.setColor(0xFF000000);
            c.drawRect(screen, fill);
            RectF mirrored = new RectF(0, 0, screen.height() / 2.1f, screen.height());
            mirrored.offsetTo(screen.centerX() - mirrored.width() / 2, screen.top);
            drawPhoneHome(c, mirrored, 0);
        }
        drawPhone(c, phone);
    }

    private void drawPhone(Canvas c, RectF p) {
        float wd = p.width();
        framed(c, p, wd * 0.16f, frame);
        RectF s = inset(p, wd * 0.05f);
        drawPhoneHome(c, s, wd * 0.12f);
        fill.setShader(null);
        fill.setColor(0xFF070B12);
        c.drawCircle(s.centerX(), s.top + wd * 0.07f, wd * 0.025f, fill);
    }

    /** A computer: the desktop in a browser tab, with no address shown. */
    private void drawLaptop(Canvas c, RectF b) {
        float wd = b.width();
        RectF lid = new RectF(b.left + wd * 0.08f, b.top, b.right - wd * 0.08f, b.bottom - wd * 0.045f);
        framed(c, lid, wd * 0.025f, 0xFF0A0F18);
        RectF s = inset(lid, wd * 0.02f);
        // The base.
        fill.setShader(null);
        fill.setColor(frame);
        path.reset();
        path.moveTo(b.left + wd * 0.04f, lid.bottom);
        path.lineTo(b.right - wd * 0.04f, lid.bottom);
        path.lineTo(b.right, b.bottom - wd * 0.012f);
        path.quadTo(b.right, b.bottom, b.right - wd * 0.012f, b.bottom);
        path.lineTo(b.left + wd * 0.012f, b.bottom);
        path.quadTo(b.left, b.bottom, b.left, b.bottom - wd * 0.012f);
        path.close();
        c.drawPath(path, fill);
        fill.setColor(frameEdge);
        r.set(b.centerX() - wd * 0.07f, lid.bottom, b.centerX() + wd * 0.07f, lid.bottom + wd * 0.012f);
        c.drawRoundRect(r, wd * 0.006f, wd * 0.006f, fill);
        // The browser: a tab, an empty address field, then the page.
        float bar = Math.max(s.height() * 0.11f, 10 * dp * k * 0.6f);
        fill.setColor(0xFF1E2636);
        c.drawRect(s.left, s.top, s.right, s.top + bar, fill);
        fill.setColor(0xFF2C3850);
        r.set(s.left + bar * 0.3f, s.top + bar * 0.22f, s.left + s.width() * 0.3f, s.top + bar);
        c.drawRoundRect(r, bar * 0.2f, bar * 0.2f, fill);
        r.set(s.left + s.width() * 0.34f, s.top + bar * 0.28f, s.right - bar * 0.4f, s.top + bar * 0.76f);
        c.drawRoundRect(r, bar * 0.3f, bar * 0.3f, fill);
        drawDesktop(c, new RectF(s.left, s.top + bar, s.right, s.bottom), 0);
    }

    /** A car's dashboard, with DeX on its screen. */
    private void drawCar(Canvas c, RectF b) {
        float wd = b.width();
        fill.setShader(null);
        fill.setColor(0xFF111A2B);
        path.reset();
        path.moveTo(b.left, b.top + b.height() * 0.3f);
        path.quadTo(b.centerX(), b.top - b.height() * 0.05f, b.right, b.top + b.height() * 0.3f);
        path.lineTo(b.right, b.bottom);
        path.lineTo(b.left, b.bottom);
        path.close();
        c.drawPath(path, fill);
        line.setColor(frameEdge);
        line.setStrokeWidth(1.2f * dp);
        c.drawPath(path, line);
        RectF screen = new RectF(0, 0, wd * 0.6f, wd * 0.6f / 2);
        screen.offsetTo(b.centerX() - screen.width() / 2, b.top + b.height() * 0.2f);
        framed(c, screen, wd * 0.02f, 0xFF070B12);
        drawDesktop(c, inset(screen, wd * 0.01f), wd * 0.014f);
        // Air vents either side.
        line.setColor(0xFF2E3D5C);
        line.setStrokeWidth(2.2f * dp);
        for (int i = 0; i < 3; i++) {
            float y = screen.top + screen.height() * (0.35f + 0.13f * i);
            c.drawLine(b.left + wd * 0.06f, y, screen.left - wd * 0.04f, y, line);
            c.drawLine(screen.right + wd * 0.04f, y, b.right - wd * 0.06f, y, line);
        }
    }

    // ---- Screens.

    /** The desktop: a wallpaper, a light Files window, a dark Notes window and the taskbar. */
    private void drawDesktop(Canvas c, RectF s, float radius) {
        c.save();
        path.reset();
        path.addRoundRect(s, radius, radius, Path.Direction.CW);
        c.clipPath(path);
        float w = s.width(), h = s.height();
        fill.setShader(new LinearGradient(0, s.top, 0, s.bottom, 0xFF16356A, 0xFF0A1630, Shader.TileMode.CLAMP));
        c.drawRect(s, fill);
        fill.setShader(null);
        wave(c, s, 0.62f, 0.38f, 0x504FC3F7);
        wave(c, s, 0.74f, 0.52f, 0x4026C6DA);
        wave(c, s, 0.86f, 0.66f, 0x503D5AFE);

        float u = w / 100f * k;
        float bar = Math.min(6.4f * u, h * 0.16f);
        float bottom = s.bottom - bar;
        RectF files = new RectF(s.left + w * 0.04f, s.top + h * 0.07f, s.left + w * 0.6f, bottom - h * 0.07f);
        RectF notes = new RectF(s.left + w * 0.53f, s.top + h * 0.17f, s.right - w * 0.04f, bottom - h * 0.11f);
        drawFiles(c, files, u);
        drawNotes(c, notes, u);
        drawTaskbar(c, new RectF(s.left, bottom, s.right, s.bottom), u);
        c.restore();
    }

    private void wave(Canvas c, RectF s, float left, float right, int color) {
        float w = s.width(), h = s.height();
        path.reset();
        path.moveTo(s.left, s.top + h * left);
        path.cubicTo(s.left + w * 0.35f, s.top + h * (left - 0.22f), s.left + w * 0.6f, s.top + h * (right + 0.2f),
                s.right, s.top + h * right);
        path.lineTo(s.right, s.bottom);
        path.lineTo(s.left, s.bottom);
        path.close();
        fill.setColor(color);
        c.drawPath(path, fill);
    }

    private void window(Canvas c, RectF b, float u, int body, int titleBar, int titleColor, String title) {
        float rad = 1.2f * u;
        fill.setColor(0x55000000);
        r.set(b);
        r.offset(0, 0.6f * u);
        c.drawRoundRect(r, rad, rad, fill);
        fill.setColor(body);
        c.drawRoundRect(b, rad, rad, fill);
        float tb = 4.6f * u;
        c.save();
        c.clipRect(b.left, b.top, b.right, b.top + tb);
        fill.setColor(titleBar);
        c.drawRoundRect(b, rad, rad, fill);
        c.restore();
        text(c, title, b.left + 2.2f * u, b.top + tb * 0.68f, 2.3f * u, titleColor, true,
                b.width() - 16 * u);
        // Minimise, maximise, close.
        line.setColor(titleColor);
        line.setStrokeWidth(0.28f * u);
        float cy = b.top + tb / 2, g = 0.85f * u;
        float x = b.right - 2.6f * u;
        c.drawLine(x - g, cy - g, x + g, cy + g, line);
        c.drawLine(x - g, cy + g, x + g, cy - g, line);
        x -= 4f * u;
        c.drawRect(x - g, cy - g, x + g, cy + g, line);
        x -= 4f * u;
        c.drawLine(x - g, cy, x + g, cy, line);
    }

    private void drawFiles(Canvas c, RectF b, float u) {
        window(c, b, u, 0xFFF4F7FB, 0xFFE2E8F1, 0xFF23324D, "My Files");
        float top = b.top + 4.6f * u;
        // Back and forward, and the path.
        line.setColor(0xFF7A8AA6);
        line.setStrokeWidth(0.3f * u);
        float cy = top + 2.4f * u, x = b.left + 2.4f * u, g = 0.8f * u;
        c.drawLine(x + g * 0.5f, cy - g, x - g * 0.5f, cy, line);
        c.drawLine(x - g * 0.5f, cy, x + g * 0.5f, cy + g, line);
        x += 3.4f * u;
        c.drawLine(x - g * 0.5f, cy - g, x + g * 0.5f, cy, line);
        c.drawLine(x + g * 0.5f, cy, x - g * 0.5f, cy + g, line);
        fill.setColor(0xFFE6EBF3);
        r.set(x + 2.6f * u, cy - 1.4f * u, b.right - 2.4f * u, cy + 1.4f * u);
        if (r.width() > 0) c.drawRoundRect(r, 1.4f * u, 1.4f * u, fill);
        top += 4.8f * u;
        // The places down the side.
        float side = Math.min(15 * u, b.width() * 0.3f);
        fill.setColor(0xFFE9EEF5);
        c.drawRect(b.left, top, b.left + side, b.bottom - 1.2f * u, fill);
        for (int i = 0; i < PLACES.length; i++) {
            float y = top + 2.2f * u + i * 4.2f * u;
            if (y + 2 * u > b.bottom - 1.2f * u) break;
            fill.setColor(i == 2 ? 0xFF4FA3E0 : 0xFF9AA9C2);
            r.set(b.left + 1.6f * u, y, b.left + 3.4f * u, y + 1.8f * u);
            c.drawRoundRect(r, 0.4f * u, 0.4f * u, fill);
            text(c, PLACES[i], b.left + 4.4f * u, y + 1.55f * u, 1.75f * u, 0xFF3A4864, false,
                    side - 5.2f * u);
        }
        // The folders: as many as fit.
        RectF grid = new RectF(b.left + side + 1.6f * u, top + 1.4f * u, b.right - 1.6f * u, b.bottom - 1.2f * u);
        float cw = 11.2f * u, ch = 10.6f * u;
        int cols = Math.max(1, (int) (grid.width() / cw)), rows = (int) (grid.height() / ch);
        float x0 = grid.left + (grid.width() - cols * cw) / 2;
        for (int row = 0; row < rows; row++) {
            for (int col = 0; col < cols; col++) {
                int i = row * cols + col;
                float fx = x0 + col * cw + cw / 2, fy = grid.top + row * ch;
                folder(c, fx, fy + 3.4f * u, 7f * u);
                String name = FOLDERS[i % FOLDERS.length];
                text.setTextSize(1.75f * u);
                text.setTypeface(regular);
                String fit = fit(name, cw - 1.2f * u);
                text(c, fit, fx - text.measureText(fit) / 2, fy + 9f * u, 1.75f * u, 0xFF33415C, false, cw);
            }
        }
    }

    /** A folder, centred on x with its top at y. */
    private void folder(Canvas c, float x, float y, float size) {
        float h = size * 0.74f, l = x - size / 2;
        fill.setColor(0xFFE9A92E);
        r.set(l, y - size * 0.1f, l + size * 0.42f, y + size * 0.2f);
        c.drawRoundRect(r, size * 0.07f, size * 0.07f, fill);
        r.set(l, y, l + size, y + h);
        c.drawRoundRect(r, size * 0.08f, size * 0.08f, fill);
        fill.setColor(0xFFFFC857);
        r.set(l, y + size * 0.16f, l + size, y + h);
        c.drawRoundRect(r, size * 0.08f, size * 0.08f, fill);
    }

    private void drawNotes(Canvas c, RectF b, float u) {
        window(c, b, u, 0xFF1C2740, 0xFF26344F, 0xFFC9D6EA, "Notes");
        line.setColor(0xFF33456A);
        line.setStrokeWidth(0.15f * u);
        c.drawRoundRect(b, 1.2f * u, 1.2f * u, line);
        float x = b.left + 3f * u, y = b.top + 4.6f * u + 4.6f * u;
        text(c, "Meeting notes", x, y, 2.9f * u, 0xFFF2F6FC, true, b.width() - 6 * u);
        y += 2.4f * u;
        for (int i = 0; i < TASKS.length; i++) {
            float top = y + i * 4.4f * u;
            if (top + 3 * u > b.bottom - 1.2f * u) break;
            r.set(x, top + 0.6f * u, x + 2.3f * u, top + 2.9f * u);
            if (i < 2) {
                fill.setColor(0xFF4FC3F7);
                c.drawRoundRect(r, 0.5f * u, 0.5f * u, fill);
                line.setColor(0xFF0B1424);
                line.setStrokeWidth(0.36f * u);
                path.reset();
                path.moveTo(r.left + 0.5f * u, r.centerY());
                path.lineTo(r.left + 1f * u, r.centerY() + 0.5f * u);
                path.lineTo(r.right - 0.45f * u, r.top + 0.65f * u);
                c.drawPath(path, line);
            } else {
                line.setColor(0xFF7F95BA);
                line.setStrokeWidth(0.26f * u);
                c.drawRoundRect(r, 0.5f * u, 0.5f * u, line);
            }
            text(c, TASKS[i], x + 3.6f * u, top + 2.45f * u, 2.15f * u, i < 2 ? 0xFF8C9BB5 : 0xFFD5DFEE, false,
                    b.right - x - 5.6f * u);
        }
    }

    private void drawTaskbar(Canvas c, RectF b, float u) {
        fill.setColor(0xF00C1628);
        c.drawRect(b, fill);
        fill.setColor(0x22FFFFFF);
        c.drawRect(b.left, b.top, b.right, b.top + Math.max(1, 0.12f * u), fill);
        float size = Math.min(3.4f * u, b.height() * 0.62f), cy = b.centerY(), x = b.left + 2.6f * u;
        // Apps.
        fill.setColor(0xFFEAF1FB);
        for (int i = 0; i < 3; i++) {
            for (int j = 0; j < 3; j++) {
                c.drawCircle(x + size * (0.17f + 0.33f * i), cy - size * 0.33f + size * 0.33f * j, size * 0.09f, fill);
            }
        }
        x += size + 2.4f * u;
        // Files, running.
        folder(c, x + size / 2, cy - size * 0.36f, size);
        running(c, x + size / 2, b.bottom, u);
        x += size + 2.4f * u;
        // A browser.
        line.setColor(0xFF4FC3F7);
        line.setStrokeWidth(0.36f * u);
        c.drawCircle(x + size / 2, cy, size * 0.45f, line);
        c.drawLine(x + size * 0.05f, cy, x + size * 0.95f, cy, line);
        r.set(x + size * 0.3f, cy - size * 0.45f, x + size * 0.7f, cy + size * 0.45f);
        c.drawOval(r, line);
        x += size + 2.4f * u;
        // A gallery.
        fill.setColor(0xFF7CB8FF);
        r.set(x, cy - size * 0.45f, x + size, cy + size * 0.45f);
        c.drawRoundRect(r, size * 0.15f, size * 0.15f, fill);
        fill.setColor(0xFFEAF1FB);
        path.reset();
        path.moveTo(x + size * 0.12f, cy + size * 0.35f);
        path.lineTo(x + size * 0.42f, cy - size * 0.05f);
        path.lineTo(x + size * 0.62f, cy + size * 0.2f);
        path.lineTo(x + size * 0.74f, cy + size * 0.08f);
        path.lineTo(x + size * 0.9f, cy + size * 0.35f);
        path.close();
        c.drawPath(path, fill);
        x += size + 2.4f * u;
        // Notes, running.
        fill.setColor(0xFFFFE08A);
        r.set(x + size * 0.12f, cy - size * 0.48f, x + size * 0.88f, cy + size * 0.48f);
        c.drawRoundRect(r, size * 0.12f, size * 0.12f, fill);
        line.setColor(0xFFB58B1E);
        line.setStrokeWidth(0.24f * u);
        for (int i = 0; i < 3; i++) {
            float y = cy - size * 0.2f + i * size * 0.2f;
            c.drawLine(x + size * 0.3f, y, x + size * 0.7f, y, line);
        }
        running(c, x + size / 2, b.bottom, u);
        x += size + 2.4f * u;
        // Settings.
        gear.setBounds((int) x, (int) (cy - size / 2), (int) (x + size), (int) (cy + size / 2));
        gear.draw(c);
        // The clock and the network.
        text.setTextSize(2.2f * u);
        text.setTypeface(medium);
        float tw = text.measureText("10:30");
        float tx = b.right - 2.6f * u - tw;
        text(c, "10:30", tx, cy + 0.8f * u, 2.2f * u, 0xFFEAF1FB, true, tw + 1);
        float ws = size * 0.9f;
        wifi.setBounds((int) (tx - 1.6f * u - ws), (int) (cy - ws / 2), (int) (tx - 1.6f * u), (int) (cy + ws / 2));
        wifi.draw(c);
    }

    private void running(Canvas c, float x, float bottom, float u) {
        fill.setColor(0xFF4FC3F7);
        r.set(x - 0.9f * u, bottom - 0.75f * u, x + 0.9f * u, bottom - 0.3f * u);
        c.drawRoundRect(r, 0.3f * u, 0.3f * u, fill);
    }

    /** A phone's home screen: a clock and app icons, nothing personal. */
    private void drawPhoneHome(Canvas c, RectF s, float radius) {
        c.save();
        path.reset();
        path.addRoundRect(s, radius, radius, Path.Direction.CW);
        c.clipPath(path);
        float w = s.width(), h = s.height();
        fill.setShader(new LinearGradient(0, s.top, 0, s.bottom, 0xFF3B2A78, 0xFF0E4A63, Shader.TileMode.CLAMP));
        c.drawRect(s, fill);
        fill.setShader(null);
        text.setTextSize(w * 0.2f);
        text.setTypeface(regular);
        float tw = text.measureText("10:30");
        text(c, "10:30", s.centerX() - tw / 2, s.top + h * 0.2f, w * 0.2f, 0xFFFFFFFF, false, w);
        fill.setColor(0x66FFFFFF);
        r.set(s.centerX() - w * 0.2f, s.top + h * 0.25f, s.centerX() + w * 0.2f, s.top + h * 0.27f);
        c.drawRoundRect(r, h * 0.01f, h * 0.01f, fill);
        float cell = w / 4, rad = w * 0.075f;
        for (int row = 0; row < 3; row++) {
            for (int col = 0; col < 4; col++) {
                fill.setColor(APP_COLORS[(row * 4 + col) % APP_COLORS.length]);
                c.drawCircle(s.left + cell * (col + 0.5f), s.top + h * (0.48f + 0.11f * row), rad, fill);
            }
        }
        fill.setColor(0x33FFFFFF);
        r.set(s.left + w * 0.06f, s.top + h * 0.86f, s.right - w * 0.06f, s.top + h * 0.95f);
        c.drawRoundRect(r, h * 0.045f, h * 0.045f, fill);
        for (int col = 0; col < 4; col++) {
            fill.setColor(APP_COLORS[(col + 3) % APP_COLORS.length]);
            c.drawCircle(s.left + cell * (col + 0.5f), s.top + h * 0.905f, rad * 0.85f, fill);
        }
        c.restore();
    }

    // ---- Helpers.

    private void text(Canvas c, String s, float x, float baseline, float size, int color, boolean bold, float max) {
        // Text too small to read is drawn as a soft bar instead, the way it looks from afar.
        text.setTypeface(bold ? medium : regular);
        text.setTextSize(size);
        String shown = fit(s, max);
        if (shown.isEmpty()) return;
        if (size < 5 * dp * 0.75f) {
            fill.setColor((color & 0x00FFFFFF) | 0x99000000);
            float tw = text.measureText(shown);
            r.set(x, baseline - size * 0.62f, x + tw, baseline - size * 0.12f);
            c.drawRoundRect(r, size * 0.25f, size * 0.25f, fill);
            return;
        }
        text.setColor(color);
        c.drawText(shown, x, baseline, text);
    }

    /** The text, cut with an ellipsis to fit the width; nothing if not even a letter does. */
    private String fit(String s, float max) {
        if (max <= 0) return "";
        if (text.measureText(s) <= max) return s;
        int n = text.breakText(s, true, max - text.measureText("…"), null);
        return n <= 0 ? "" : s.substring(0, n) + "…";
    }

    private static RectF inset(RectF b, float by) {
        return new RectF(b.left + by, b.top + by, b.right - by, b.bottom - by);
    }
}
