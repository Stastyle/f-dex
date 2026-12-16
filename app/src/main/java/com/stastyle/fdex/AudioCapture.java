package com.stastyle.fdex;

import android.annotation.SuppressLint;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioPlaybackCaptureConfiguration;
import android.media.AudioRecord;
import android.media.MediaCodec;
import android.media.MediaFormat;
import android.media.projection.MediaProjection;
import android.os.ParcelFileDescriptor;
import android.util.Log;

import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;

/**
 * The phone's media sound (apps that allow playback capture: video, music, games) as 48 kHz
 * stereo Opus, one frame per 20 ms Opus packet (an RTP frame for the TV, a WebSocket message for
 * a computer). Runs on its own thread. The sound comes from the screen capture, or with DeX on
 * the TV or a computer from the Shizuku service (see ShellSound).
 */
final class AudioCapture {

    static final int RATE = 48_000;
    static final int CHANNELS = 2;
    static final int BIT_RATE = 128_000;
    private static final String TAG = FdexDisplayService.TAG;
    private static final int CHUNK_FRAMES = RATE / 50;  // 20 ms
    private static final int BYTES_PER_FRAME = 2 * CHANNELS;
    /** A read that ends this much later than the sample count says means capture stalled; move on. */
    private static final long STALL_NS = 200_000_000L;

    private final MediaProjection projection;
    private VideoCapture.Sink sender;
    /** The screen capture's sound; null once the service's is used instead. */
    private AudioRecord record;
    /** The service's sound, PCM like record's; null while record is used. */
    private ParcelFileDescriptor shellPcm;
    private MediaCodec codec;
    private Thread thread;
    private volatile boolean running;

    AudioCapture(MediaProjection projection) {
        this.projection = projection;
    }

    /** The Shizuku service's sound (see DexController.soundOn), encoded; this owns {@code pcm}. */
    static AudioCapture fromShell(ParcelFileDescriptor pcm) throws IOException {
        AudioCapture a = new AudioCapture(null);
        a.shellPcm = pcm;
        try {
            a.openCodec();
        } catch (IOException | RuntimeException e) {
            a.stop();
            throw e;
        }
        return a;
    }

    /** Opens playback capture; the caller has checked RECORD_AUDIO. */
    @SuppressLint("MissingPermission")
    private static AudioRecord openRecord(MediaProjection projection) {
        AudioPlaybackCaptureConfiguration config = new AudioPlaybackCaptureConfiguration.Builder(projection)
                .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                .addMatchingUsage(AudioAttributes.USAGE_GAME)
                .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                .build();
        AudioFormat format = new AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(RATE)
                .setChannelMask(AudioFormat.CHANNEL_IN_STEREO)
                .build();
        int min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_STEREO, AudioFormat.ENCODING_PCM_16BIT);
        AudioRecord r = new AudioRecord.Builder()
                .setAudioFormat(format)
                .setBufferSizeInBytes(Math.max(min, CHUNK_FRAMES * BYTES_PER_FRAME * 8))
                .setAudioPlaybackCaptureConfig(config)
                .build();
        if (r.getState() != AudioRecord.STATE_INITIALIZED) {
            r.release();
            throw new IllegalStateException("audio capture not initialized");
        }
        return r;
    }

    /**
     * Opens capture and the encoder, before the offer: if either is unavailable the cast is
     * offered without sound rather than with a silent audio stream.
     */
    void prepare() throws IOException {
        record = openRecord(projection);
        openCodec();
    }

    private void openCodec() throws IOException {
        MediaFormat f = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_OPUS, RATE, CHANNELS);
        f.setInteger(MediaFormat.KEY_BIT_RATE, BIT_RATE);
        f.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, CHUNK_FRAMES * BYTES_PER_FRAME);
        try {
            codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_OPUS);
            codec.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
            codec.start();
        } catch (IOException | RuntimeException e) {
            release();
            throw e;
        }
    }

    /**
     * Takes the sound from the Shizuku service instead (see DexController.soundOn), so that the
     * screen capture can end; this owns {@code pcm} from now on. Before start.
     */
    void useShellSound(ParcelFileDescriptor pcm) {
        if (record != null) {
            record.release();
            record = null;
        }
        shellPcm = pcm;
    }

    boolean fromShell() {
        return shellPcm != null;
    }

    /** Starts recording; every encoded packet goes to {@code sender}. */
    void start(VideoCapture.Sink sender) {
        this.sender = sender;
        if (record != null) record.startRecording();
        running = true;
        thread = new Thread(this::loop, "fdex-cast-audio");
        thread.start();
        Log.i(TAG, "audio capture opus " + RATE + " Hz via " + codec.getName()
                + (shellPcm != null ? " from the Shizuku service" : ""));
    }

    private void loop() {
        byte[] pcm = new byte[CHUNK_FRAMES * BYTES_PER_FRAME];
        InputStream shell = shellPcm == null ? null : new FileInputStream(shellPcm.getFileDescriptor());
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        long anchorNs = -1;
        long frames = 0;
        try {
            while (running) {
                int n;
                if (shell != null) {
                    if (!readFully(shell, pcm)) {
                        if (running) Log.w(TAG, "the Shizuku service stopped the sound");
                        return;
                    }
                    n = pcm.length;
                } else {
                    n = record.read(pcm, 0, pcm.length);
                    if (n <= 0) {
                        if (n < 0) Log.w(TAG, "audio read: " + n);
                        continue;
                    }
                }
                long now = System.nanoTime();
                int chunk = n / BYTES_PER_FRAME;
                if (anchorNs < 0) anchorNs = now - samplesToNs(chunk);
                // The samples just read end about now; if they are far behind, capture stalled.
                long expectedEnd = anchorNs + samplesToNs(frames + chunk);
                if (now - expectedEnd > STALL_NS) anchorNs += now - expectedEnd;
                long ptsUs = (anchorNs + samplesToNs(frames)) / 1000L;
                frames += chunk;
                int in = codec.dequeueInputBuffer(20_000);
                if (in >= 0) {
                    ByteBuffer buf = codec.getInputBuffer(in);
                    if (buf != null) {
                        buf.clear();
                        buf.put(pcm, 0, n);
                        codec.queueInputBuffer(in, 0, n, ptsUs, 0);
                    }
                }
                drain(info);
            }
        } catch (IOException | RuntimeException e) {
            if (running) Log.w(TAG, "audio capture stopped: " + e);
        }
    }

    /** Fills {@code b} from {@code in}; false at its end. */
    private static boolean readFully(InputStream in, byte[] b) throws IOException {
        for (int n = 0; n < b.length; ) {
            int r = in.read(b, n, b.length - n);
            if (r < 0) return false;
            n += r;
        }
        return true;
    }

    private void drain(MediaCodec.BufferInfo info) {
        int out;
        while ((out = codec.dequeueOutputBuffer(info, 0)) >= 0) {
            ByteBuffer b = codec.getOutputBuffer(out);
            if (b != null && info.size > 0 && (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                byte[] frame = new byte[info.size];
                b.position(info.offset);
                b.get(frame);
                sender.sendFrame(frame, frame.length, true, info.presentationTimeUs * 1000L, System.nanoTime());
            }
            codec.releaseOutputBuffer(out, false);
        }
    }

    private static long samplesToNs(long samples) {
        return samples * 1_000_000_000L / RATE;
    }

    void stop() {
        running = false;
        if (record != null) {
            try {
                record.stop();
            } catch (IllegalStateException ignored) {
            }
        }
        if (shellPcm != null) {
            // Ends a read in progress, and the service's capture with its next write.
            try {
                shellPcm.close();
            } catch (IOException ignored) {
            }
        }
        if (thread != null) {
            try {
                thread.join(500);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        release();
    }

    private void release() {
        if (codec != null) {
            try {
                codec.stop();
            } catch (IllegalStateException ignored) {
            }
            codec.release();
            codec = null;
        }
        if (record != null) {
            record.release();
            record = null;
        }
    }
}
