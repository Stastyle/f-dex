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
 * The TV picture: a hardware video encoder whose input surface the DeX display draws into at
 * the TV's own 1920 x 1080 (or, without DeX, a mirror of the phone's screen with black bars),
 * handing every encoded frame to the stream's {@link RtpSender}; or, for DeX on a computer, at the
 * browser window's size, to its {@link PcSession}. Tuned for delay over size: no frame
 * reordering, no frames held back in the encoder, and a steady frame rate even when the picture
 * stands still so the last change never waits for the next one.
 */
final class VideoCapture {

    /** Where the encoded frames go. */
    interface Sink {
        /**
         * One encoded frame (Annex B for H.264, key frames with their SPS and PPS); below 0 if
         * it was dropped, so the next key frame is asked for.
         */
        int sendFrame(byte[] frame, int length, boolean keyFrame, long captureNs, long nowNs);
    }

    static final String H264 = "h264";
    static final String VP8 = "vp8";
    static final int WIDTH = 1920;
    static final int HEIGHT = 1080;
    private static final String TAG = FdexDisplayService.TAG;
    private static final long KEY_REQUEST_GAP_NS = 300_000_000L;

    private final Sink sender;
    private final String codecName;
    private final int width, height;
    private final int fps;
    private final int bitRate;
    private final Consumer<String> failed;
    private HandlerThread thread;
    private Handler handler;
    private volatile MediaCodec codec;
    private Surface input;
    private VirtualDisplay display;
    /** SPS + PPS, put in front of key frames that do not carry them. */
    private byte[] config;
    private volatile long lastKeyRequestNs;
    /** When a key frame was asked for that has not come yet (nanoTime); 0 if none. */
    private volatile long keyAskedNs;
    private volatile boolean stopped;

    VideoCapture(RtpSender sender, String codecName, int fps, int bitRate, Consumer<String> failed) {
        this(sender::sendFrame, codecName, WIDTH, HEIGHT, fps, bitRate, failed);
    }

    VideoCapture(Sink sender, String codecName, int width, int height, int fps, int bitRate, Consumer<String> failed) {
        this.sender = sender;
        this.codecName = codecName;
        this.width = width;
        this.height = height;
        this.fps = fps;
        this.bitRate = bitRate;
        this.failed = failed;
    }

    static String mime(String codecName) {
        return VP8.equals(codecName) ? MediaFormat.MIMETYPE_VIDEO_VP8 : MediaFormat.MIMETYPE_VIDEO_AVC;
    }

    /** Starts the encoder; returns the surface to draw the TV picture into. */
    synchronized Surface start() throws IOException {
        if (stopped) throw new IOException("stopped");
        thread = new HandlerThread("fdex-cast-video");
        thread.start();
        handler = new Handler(thread.getLooper());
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
            Log.w(TAG, "encoder refused the tuning, using its defaults: " + e);
            codec.reset();
            codec.setCallback(callback, handler);
            codec.configure(format(mime, false), null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
        }
        input = codec.createInputSurface();
        codec.start();
        Log.i(TAG, "video encoder " + width + "x" + height + " " + fps + " fps " + bitRate / 1000 + " kbps "
                + mime + " via " + codec.getName());
        return input;
    }

    /** Mirrors the phone's screen into the encoder, for when DeX cannot be shown on the TV. */
    synchronized void mirror(MediaProjection projection, int dpi) {
        if (stopped) return;
        display = projection.createVirtualDisplay("F-Dex cast", width, height, dpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, input, null, handler);
        Log.i(TAG, "video mirrors the phone screen");
    }

    /** The encoder's input surface; null before {@link #start} and after {@link #stop}. */
    synchronized Surface input() {
        return input;
    }

    private MediaFormat format(String mime, boolean tuned) {
        MediaFormat f = MediaFormat.createVideoFormat(mime, width, height);
        f.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
        f.setInteger(MediaFormat.KEY_BIT_RATE, bitRate);
        f.setInteger(MediaFormat.KEY_FRAME_RATE, fps);
        f.setFloat(MediaFormat.KEY_MAX_FPS_TO_ENCODER, fps);
        f.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 5);
        // A still screen produces no frames; repeating the last one every frame time keeps the
        // stream going and pushes the final frame of a change out of an encoder that holds some.
        f.setLong(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER, 1_000_000 / fps);
        f.setInteger(MediaFormat.KEY_PRIORITY, 0);  // real time
        if (!tuned) return f;
        // Out after one frame in, not four (the Qualcomm encoder's default).
        f.setInteger(MediaFormat.KEY_LATENCY, 1);
        f.setInteger("vendor.qti-ext-enc-low-latency.enable", 1);
        if (MediaFormat.MIMETYPE_VIDEO_AVC.equals(mime)) {
            // Baseline: no frame reordering, so the TV's decoder shows each frame as it arrives.
            f.setInteger(MediaFormat.KEY_PROFILE, MediaCodecInfo.CodecProfileLevel.AVCProfileBaseline);
            f.setInteger(MediaFormat.KEY_LEVEL, avcLevel(width, height, fps));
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
                    long asked = keyAskedNs;
                    if (key && asked != 0) {
                        keyAskedNs = 0;
                        Log.i(TAG, "key frame " + (now - asked) / 1_000_000 + " ms after asked");
                    }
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

    /**
     * The lowest H.264 level from 4.1 up whose limits hold {@code width} x {@code height} at
     * {@code fps}: 4.1 for 1080p30, 4.2 for 1080p60, 5.1 for 2560 x 1600 at 60.
     */
    static int avcLevel(int width, int height, int fps) {
        long frameMbs = (long) ((width + 15) / 16) * ((height + 15) / 16);
        long rate = frameMbs * fps;
        // Level, MaxFS (macroblocks a frame), MaxMBPS (macroblocks a second): H.264 Table A-1.
        long[][] levels = {
                {MediaCodecInfo.CodecProfileLevel.AVCLevel41, 8192, 245760},
                {MediaCodecInfo.CodecProfileLevel.AVCLevel42, 8704, 522240},
                {MediaCodecInfo.CodecProfileLevel.AVCLevel5, 22080, 589824},
                {MediaCodecInfo.CodecProfileLevel.AVCLevel51, 36864, 983040},
        };
        for (long[] l : levels) {
            if (frameMbs <= l[1] && rate <= l[2]) return (int) l[0];
        }
        return MediaCodecInfo.CodecProfileLevel.AVCLevel52;
    }

    /** Changes the bit rate on the fly, for a computer's Wi-Fi that cannot keep up (or can again). */
    void setBitRate(int bitRate) {
        MediaCodec c = codec;
        if (c == null || stopped) return;
        Bundle b = new Bundle();
        b.putInt(MediaCodec.PARAMETER_KEY_VIDEO_BITRATE, bitRate);
        try {
            c.setParameters(b);
        } catch (IllegalStateException e) {
            Log.w(TAG, "bit rate: " + e);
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
            if (keyAskedNs == 0) keyAskedNs = now;
        } catch (IllegalStateException e) {
            Log.w(TAG, "key frame request: " + e);
        }
    }

    synchronized void stop() {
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
