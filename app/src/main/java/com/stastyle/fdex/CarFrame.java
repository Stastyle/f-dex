package com.stastyle.fdex;

import android.graphics.SurfaceTexture;
import android.opengl.EGL14;
import android.opengl.EGLConfig;
import android.opengl.EGLContext;
import android.opengl.EGLDisplay;
import android.opengl.EGLSurface;
import android.opengl.GLES11Ext;
import android.opengl.GLES20;
import android.os.Handler;
import android.os.HandlerThread;
import android.util.Log;
import android.view.Surface;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * DeX's picture on the car's screen, left of a black column where Android Auto draws its buttons
 * (a navigation app must have at least one), so that nothing covers DeX. The DeX display draws
 * into {@link #input()}; each frame is copied with OpenGL, pixel for pixel, to the top left of
 * the car's surface. All GL work is on the frame's own thread.
 */
final class CarFrame {

    private static final String TAG = "FDex";
    /** How long the car's thread waits for the frame's thread to set up, or to let go of a surface. */
    private static final long WAIT_MS = 1000;

    private static final String VERTEX = "attribute vec4 pos;\n"
            + "attribute vec4 coord;\n"
            + "uniform mat4 tex;\n"
            + "varying vec2 uv;\n"
            + "void main() {\n"
            + "  gl_Position = pos;\n"
            + "  uv = (tex * coord).xy;\n"
            + "}\n";
    // highp: mediump cannot tell the texels of a picture over 1024 wide apart.
    private static final String FRAGMENT = "#extension GL_OES_EGL_image_external : require\n"
            + "precision highp float;\n"
            + "uniform samplerExternalOES frame;\n"
            + "varying vec2 uv;\n"
            + "void main() {\n"
            + "  gl_FragColor = vec4(texture2D(frame, uv).rgb, 1.0);\n"
            + "}\n";
    /** The whole viewport, as a strip of two triangles: x, y, then u, v. */
    private static final float[] QUAD = {
            -1, -1, 0, 0,
            1, -1, 1, 0,
            -1, 1, 0, 1,
            1, 1, 1, 1,
    };

    private final HandlerThread thread = new HandlerThread("fdex-car-frame");
    private final Handler gl;
    private final float[] matrix = new float[16];
    private final FloatBuffer quad = ByteBuffer.allocateDirect(QUAD.length * 4)
            .order(ByteOrder.nativeOrder()).asFloatBuffer().put(QUAD);

    // Only on the frame's thread:
    private EGLDisplay display = EGL14.EGL_NO_DISPLAY;
    private EGLContext context = EGL14.EGL_NO_CONTEXT;
    private EGLConfig config;
    /** A 1x1 pixel buffer to make the context current on while there is no car surface. */
    private EGLSurface idle = EGL14.EGL_NO_SURFACE;
    /** The car's surface, and its size; EGL_NO_SURFACE while there is none. */
    private EGLSurface out = EGL14.EGL_NO_SURFACE;
    private int outWidth;
    private int outHeight;
    private int program;
    private int texture;
    private SurfaceTexture frames;
    /** DeX's size, and whether a frame of it has come. */
    private int width;
    private int height;
    private boolean framed;

    /** What the DeX display draws into. */
    private volatile Surface input;

    /** Sets up for DeX at {@code width} x {@code height}; throws if OpenGL cannot. */
    CarFrame(int width, int height) {
        thread.start();
        gl = new Handler(thread.getLooper());
        CountDownLatch ready = new CountDownLatch(1);
        gl.post(() -> {
            try {
                setUp(width, height);
            } catch (RuntimeException e) {
                Log.w(TAG, "car frame: " + e);
                tearDown();
            } finally {
                ready.countDown();
            }
        });
        if (!await(ready) || input == null) {
            release();
            throw new IllegalStateException("OpenGL is not available for the car's screen");
        }
    }

    /** The surface the DeX display draws into. */
    Surface input() {
        return input;
    }

    /** DeX is now {@code width} x {@code height}. */
    void resize(int width, int height) {
        gl.post(() -> {
            if (frames == null) return;
            this.width = width;
            this.height = height;
            frames.setDefaultBufferSize(width, height);
        });
    }

    /**
     * Draws on the car's surface {@code s}, {@code w} x {@code h}, from now on; null stops, and
     * then returns only once the frame let go of the old one, which is released next.
     */
    void show(Surface s, int w, int h) {
        CountDownLatch done = new CountDownLatch(1);
        gl.post(() -> {
            try {
                drop();
                if (s != null && frames != null) attach(s, w, h);
            } finally {
                done.countDown();
            }
        });
        if (s == null) await(done);
    }

    /** Ends it all; the DeX display should have let go of {@link #input()} first. */
    void release() {
        gl.post(() -> {
            tearDown();
            thread.quitSafely();
        });
    }

    // ---- on the frame's thread ----

    private void setUp(int w, int h) {
        display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY);
        int[] version = new int[2];
        if (!EGL14.eglInitialize(display, version, 0, version, 1)) throw egl("eglInitialize");
        int[] attributes = {
                EGL14.EGL_RED_SIZE, 8,
                EGL14.EGL_GREEN_SIZE, 8,
                EGL14.EGL_BLUE_SIZE, 8,
                EGL14.EGL_ALPHA_SIZE, 8,
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT | EGL14.EGL_PBUFFER_BIT,
                EGL14.EGL_NONE,
        };
        EGLConfig[] configs = new EGLConfig[1];
        int[] found = new int[1];
        if (!EGL14.eglChooseConfig(display, attributes, 0, configs, 0, 1, found, 0) || found[0] == 0) {
            throw egl("eglChooseConfig");
        }
        config = configs[0];
        context = EGL14.eglCreateContext(display, config, EGL14.EGL_NO_CONTEXT,
                new int[]{EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE}, 0);
        if (context == EGL14.EGL_NO_CONTEXT) throw egl("eglCreateContext");
        idle = EGL14.eglCreatePbufferSurface(display, config,
                new int[]{EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE}, 0);
        if (idle == EGL14.EGL_NO_SURFACE) throw egl("eglCreatePbufferSurface");
        if (!EGL14.eglMakeCurrent(display, idle, idle, context)) throw egl("eglMakeCurrent");

        program = program();
        int[] names = new int[1];
        GLES20.glGenTextures(1, names, 0);
        texture = names[0];
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, texture);
        // Pixel for pixel: nothing to smooth.
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_NEAREST);
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_NEAREST);
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE);
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE);

        width = w;
        height = h;
        frames = new SurfaceTexture(texture);
        frames.setDefaultBufferSize(w, h);
        frames.setOnFrameAvailableListener(t -> frame(), gl);
        input = new Surface(frames);
    }

    private void attach(Surface s, int w, int h) {
        try {
            out = EGL14.eglCreateWindowSurface(display, config, s, new int[]{EGL14.EGL_NONE}, 0);
        } catch (IllegalArgumentException e) {
            out = EGL14.EGL_NO_SURFACE;
        }
        if (out == EGL14.EGL_NO_SURFACE) {
            Log.w(TAG, "car frame: no window surface, error 0x" + Integer.toHexString(EGL14.eglGetError()));
            return;
        }
        outWidth = w;
        outHeight = h;
        current();
        paint();
    }

    private void drop() {
        if (out == EGL14.EGL_NO_SURFACE) return;
        EGL14.eglMakeCurrent(display, idle, idle, context);
        EGL14.eglDestroySurface(display, out);
        out = EGL14.EGL_NO_SURFACE;
    }

    /** DeX drew a frame: take it (even with nowhere to show it, so the display never waits), and show it. */
    private void frame() {
        if (frames == null) return;
        current();
        try {
            frames.updateTexImage();
        } catch (RuntimeException e) {
            Log.w(TAG, "car frame: " + e);
            return;
        }
        frames.getTransformMatrix(matrix);
        framed = true;
        paint();
    }

    private void current() {
        EGLSurface s = out != EGL14.EGL_NO_SURFACE ? out : idle;
        EGL14.eglMakeCurrent(display, s, s, context);
    }

    /** The car's surface black, with DeX's last frame at its top left. */
    private void paint() {
        if (out == EGL14.EGL_NO_SURFACE) return;
        GLES20.glViewport(0, 0, outWidth, outHeight);
        GLES20.glClearColor(0, 0, 0, 1);
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT);
        if (framed) {
            // GL counts up from the bottom.
            GLES20.glViewport(0, outHeight - height, width, height);
            GLES20.glUseProgram(program);
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, texture);
            GLES20.glUniform1i(GLES20.glGetUniformLocation(program, "frame"), 0);
            GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(program, "tex"), 1, false, matrix, 0);
            int pos = GLES20.glGetAttribLocation(program, "pos");
            int coord = GLES20.glGetAttribLocation(program, "coord");
            quad.position(0);
            GLES20.glVertexAttribPointer(pos, 2, GLES20.GL_FLOAT, false, 16, quad);
            GLES20.glEnableVertexAttribArray(pos);
            quad.position(2);
            GLES20.glVertexAttribPointer(coord, 2, GLES20.GL_FLOAT, false, 16, quad);
            GLES20.glEnableVertexAttribArray(coord);
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4);
        }
        if (!EGL14.eglSwapBuffers(display, out)) {
            Log.w(TAG, "car frame: swap failed, error 0x" + Integer.toHexString(EGL14.eglGetError()));
        }
    }

    private void tearDown() {
        drop();
        if (input != null) input.release();
        input = null;
        if (frames != null) frames.release();
        frames = null;
        if (display != EGL14.EGL_NO_DISPLAY) {
            if (context != EGL14.EGL_NO_CONTEXT && idle != EGL14.EGL_NO_SURFACE) {
                EGL14.eglMakeCurrent(display, idle, idle, context);
                if (program != 0) GLES20.glDeleteProgram(program);
                if (texture != 0) GLES20.glDeleteTextures(1, new int[]{texture}, 0);
            }
            EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT);
            if (idle != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, idle);
            if (context != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, context);
            // Not eglTerminate: the display is the whole app's.
        }
        idle = EGL14.EGL_NO_SURFACE;
        context = EGL14.EGL_NO_CONTEXT;
        display = EGL14.EGL_NO_DISPLAY;
        program = 0;
        texture = 0;
    }

    private static int program() {
        int p = GLES20.glCreateProgram();
        GLES20.glAttachShader(p, shader(GLES20.GL_VERTEX_SHADER, VERTEX));
        GLES20.glAttachShader(p, shader(GLES20.GL_FRAGMENT_SHADER, FRAGMENT));
        GLES20.glLinkProgram(p);
        int[] ok = new int[1];
        GLES20.glGetProgramiv(p, GLES20.GL_LINK_STATUS, ok, 0);
        if (ok[0] == 0) throw new IllegalStateException("link: " + GLES20.glGetProgramInfoLog(p));
        return p;
    }

    private static int shader(int type, String source) {
        int s = GLES20.glCreateShader(type);
        GLES20.glShaderSource(s, source);
        GLES20.glCompileShader(s);
        int[] ok = new int[1];
        GLES20.glGetShaderiv(s, GLES20.GL_COMPILE_STATUS, ok, 0);
        if (ok[0] == 0) throw new IllegalStateException("compile: " + GLES20.glGetShaderInfoLog(s));
        return s;
    }

    private static IllegalStateException egl(String what) {
        return new IllegalStateException(what + " failed, error 0x" + Integer.toHexString(EGL14.eglGetError()));
    }

    private static boolean await(CountDownLatch latch) {
        try {
            return latch.await(WAIT_MS, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }
}
