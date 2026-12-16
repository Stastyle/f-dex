package com.stastyle.fdex;

import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaFormat;
import android.media.projection.MediaProjection;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.util.Log;
import android.view.Surface;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.function.Consumer;

/**
 * Mirrors the phone's screen into a hardware video encoder and hands every encoded frame to the
 * stream's {@link RtpSender}. The mirror keeps the screen's aspect ratio inside the fixed 16:9
 * frame (black bars), so folding or rotating the phone needs no renegotiation.
 */
final class VideoCapture {

    static final String H264 = "h264";
    static final String VP8 = "vp8";
    static final int WIDTH = 1920;
    static final int HEIGHT = 1080;
    static final int FPS = 30;
    static final int BIT_RATE = 6_000_000;
    private static final String TAG = FdexDisplayService.TAG;
    private static final long KEY_REQUEST_GAP_NS = 300_000_000L;

    private final MediaProjection projection;
    private final RtpSender sender;
    private final String codecName;
    private final Consumer<String> failed;
    private HandlerThread thread;
    private MediaCodec codec;
    private Surface input;
    private VirtualDisplay display;
    /** SPS + PPS, put in front of key frames that do not carry them. */
    private byte[] config;
    private volatile long lastKeyRequestNs;
    private volatile boolean stopped;

    VideoCapture(MediaProjection projection, RtpSender sender, String codecName, Consumer<String> failed) {
        this.projection = projection;
        this.sender = sender;
        this.codecName = codecName;
        this.failed = failed;
    }

    static String mime(String codecName) {
        return VP8.equals(codecName) ? MediaFormat.MIMETYPE_VIDEO_VP8 : MediaFormat.MIMETYPE_VIDEO_AVC;
    }

    void start(int dpi) throws IOException {
        thread = new HandlerThread("fdex-cast-video");
        thread.start();
        Handler handler = new Handler(thread.getLooper());
        String mime = mime(codecName);
        codec = MediaCodec.createEncoderByType(mime);
        MediaCodec.Callback callback = new MediaCodec.Callback() {
            @Override
            public void onInputBufferAvailable(MediaCodec c, int index) {
            }

            @Override
            public void onOutputBufferAvailable(MediaCodec c, int index, MediaCodec.BufferInfo info) {
                onOutput(c, index, info);
            }

            @Override
            public void onError(MediaCodec c, MediaCodec.CodecException e) {
                Log.w(TAG, "video encoder error: " + e);
                if (!stopped) failed.accept("encoder: " + e.getDiagnosticInfo());
            }

            @Override
            public void onOutputFormatChanged(MediaCodec c, MediaFormat format) {
                Log.i(TAG, "video encoder format " + format);
            }
        };
        codec.setCallback(callback, handler);
        try {
            codec.configure(format(mime, true), null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
        } catch (RuntimeException e) {
            Log.w(TAG, "encoder refused the profile, using its defaults: " + e);
            codec.reset();
            codec.setCallback(callback, handler);
            codec.configure(format(mime, false), null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
        }
        input = codec.createInputSurface();
        codec.start();
        display = projection.createVirtualDisplay("F-Dex cast", WIDTH, HEIGHT, dpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, input, null, handler);
        Log.i(TAG, "video capture " + WIDTH + "x" + HEIGHT + " " + mime + " via " + codec.getName());
    }

    private static MediaFormat format(String mime, boolean withProfile) {
        MediaFormat f = MediaFormat.createVideoFormat(mime, WIDTH, HEIGHT);
        f.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
        f.setInteger(MediaFormat.KEY_BIT_RATE, BIT_RATE);
        f.setInteger(MediaFormat.KEY_FRAME_RATE, FPS);
        f.setFloat(MediaFormat.KEY_MAX_FPS_TO_ENCODER, FPS);
        f.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 5);
        // A still screen produces no frames; repeat the last one so the receiver keeps getting video.
        f.setLong(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER, 100_000);
        f.setInteger(MediaFormat.KEY_PRIORITY, 0);  // real time
        if (withProfile && MediaFormat.MIMETYPE_VIDEO_AVC.equals(mime)) {
            // Baseline: no frame reordering, so the TV's decoder shows each frame as it arrives.
            f.setInteger(MediaFormat.KEY_PROFILE, MediaCodecInfo.CodecProfileLevel.AVCProfileBaseline);
            f.setInteger(MediaFormat.KEY_LEVEL, MediaCodecInfo.CodecProfileLevel.AVCLevel41);
            f.setInteger(MediaFormat.KEY_MAX_B_FRAMES, 0);
            f.setInteger(MediaFormat.KEY_PREPEND_HEADER_TO_SYNC_FRAMES, 1);
        }
        return f;
    }

    private void onOutput(MediaCodec c, int index, MediaCodec.BufferInfo info) {
        if (stopped) return;
        try {
            ByteBuffer out = c.getOutputBuffer(index);
            if (out != null && info.size > 0) {
                out.position(info.offset).limit(info.offset + info.size);
                if ((info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) {
                    config = new byte[info.size];
                    out.get(config);
                } else {
                    boolean key = (info.flags & MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0;
                    byte[] frame;
                    if (key && config != null && !hasSps(out)) {
                        frame = new byte[config.length + info.size];
                        System.arraycopy(config, 0, frame, 0, config.length);
                        out.get(frame, config.length, info.size);
                    } else {
                        frame = new byte[info.size];
                        out.get(frame);
                    }
                    long now = System.nanoTime();
                    if (sender.sendFrame(frame, frame.length, key, info.presentationTimeUs * 1000L, now) < 0) {
                        requestKeyFrame();
                    }
                }
            }
            c.releaseOutputBuffer(index, false);
        } catch (IllegalStateException e) {
            if (!stopped) Log.w(TAG, "video output: " + e);
        }
    }

    /** True if an Annex B H.264 frame already starts with (or contains) a sequence parameter set. */
    static boolean hasSps(ByteBuffer frame) {
        int end = Math.min(frame.limit(), frame.position() + 256);
        for (int i = frame.position(); i + 3 < end; i++) {
            if (frame.get(i) == 0 && frame.get(i + 1) == 0 && frame.get(i + 2) == 1
                    && (frame.get(i + 3) & 0x1F) == 7) {
                return true;
            }
        }
        return false;
    }

    /** Asks the encoder for a key frame (at most every 300 ms). */
    void requestKeyFrame() {
        long now = System.nanoTime();
        MediaCodec c = codec;
        if (c == null || stopped || now - lastKeyRequestNs < KEY_REQUEST_GAP_NS) return;
        lastKeyRequestNs = now;
        Bundle b = new Bundle();
        b.putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0);
        try {
            c.setParameters(b);
        } catch (IllegalStateException e) {
            Log.w(TAG, "key frame request: " + e);
        }
    }

    void stop() {
        stopped = true;
        if (display != null) display.release();
        display = null;
        if (codec != null) {
            try {
                codec.stop();
            } catch (IllegalStateException ignored) {
            }
            codec.release();
            codec = null;
        }
        if (input != null) input.release();
        input = null;
        if (thread != null) thread.quitSafely();
    }
}
