package com.stastyle.fdex;

import android.annotation.SuppressLint;
import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.os.ParcelFileDescriptor;
import android.util.Log;

import java.io.IOException;
import java.io.OutputStream;
import java.lang.reflect.Method;

/**
 * The phone's media sound for the cast, captured in the Shizuku service (which holds
 * MODIFY_AUDIO_ROUTING and CAPTURE_AUDIO_OUTPUT) by an audio policy, as scrcpy does, instead of
 * through the app's screen capture: while a screen capture runs, Android hides the pointer from
 * the TV over apps that show private content, so the app ends it once DeX is on the TV.
 *
 * <p>The same sound as playback capture (media, games and unknown usages of apps that allow
 * capture); the phone keeps playing it for the TV, but not for a computer, which plays it in the
 * phone's place (as scrcpy does without --audio-dup). Interleaved 16-bit stereo PCM goes into a pipe until
 * {@link #stop} or the app closes its end (SIGPIPE is blocked in Android's runtime, so the write
 * fails instead).
 */
final class ShellSound {

    private static final String TAG = FdexDisplayService.TAG;
    private static final int[] USAGES = {
            AudioAttributes.USAGE_MEDIA, AudioAttributes.USAGE_GAME, AudioAttributes.USAGE_UNKNOWN};

    private final Context shell;
    private final Object policy;
    private final AudioRecord record;
    private final ParcelFileDescriptor out;
    private final byte[] chunk;
    private volatile boolean running = true;
    private boolean released;

    private ShellSound(Context shell, Object policy, AudioRecord record, ParcelFileDescriptor out, int chunkBytes) {
        this.shell = shell;
        this.policy = policy;
        this.record = record;
        this.out = out;
        this.chunk = new byte[chunkBytes];
    }

    /**
     * Starts capturing at {@code rate} into {@code out}, 20 ms at a time, the phone playing the
     * sound too if {@code onPhoneToo} (else it is silent until the capture ends); throws if
     * Android refuses the policy or the recording. Once started it owns {@code out}.
     */
    @SuppressLint("MissingPermission")  // the shell holds RECORD_AUDIO
    static ShellSound start(Context shell, int rate, boolean onPhoneToo, ParcelFileDescriptor out) throws Exception {
        AudioFormat format = new AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(rate)
                .setChannelMask(AudioFormat.CHANNEL_IN_STEREO)  // the same mask as CHANNEL_OUT_STEREO
                .build();

        Class<?> ruleClass = Class.forName("android.media.audiopolicy.AudioMixingRule");
        Class<?> ruleBuilderClass = Class.forName("android.media.audiopolicy.AudioMixingRule$Builder");
        Object rb = ruleBuilderClass.getConstructor().newInstance();
        ruleBuilderClass.getMethod("setTargetMixRole", int.class)
                .invoke(rb, ruleClass.getField("MIX_ROLE_PLAYERS").getInt(null));
        Method addRule = ruleBuilderClass.getMethod("addMixRule", int.class, Object.class);
        int byUsage = ruleClass.getField("RULE_MATCH_ATTRIBUTE_USAGE").getInt(null);
        for (int usage : USAGES) addRule.invoke(rb, byUsage, new AudioAttributes.Builder().setUsage(usage).build());
        Object rule = ruleBuilderClass.getMethod("build").invoke(rb);

        Class<?> mixClass = Class.forName("android.media.audiopolicy.AudioMix");
        Class<?> mixBuilderClass = Class.forName("android.media.audiopolicy.AudioMix$Builder");
        Object mb = mixBuilderClass.getConstructor(ruleClass).newInstance(rule);
        mixBuilderClass.getMethod("setFormat", AudioFormat.class).invoke(mb, format);
        mixBuilderClass.getMethod("setRouteFlags", int.class)
                .invoke(mb, mixClass.getField(onPhoneToo ? "ROUTE_FLAG_LOOP_BACK_RENDER" : "ROUTE_FLAG_LOOP_BACK")
                        .getInt(null));
        Object mix = mixBuilderClass.getMethod("build").invoke(mb);

        Class<?> policyClass = Class.forName("android.media.audiopolicy.AudioPolicy");
        Class<?> policyBuilderClass = Class.forName("android.media.audiopolicy.AudioPolicy$Builder");
        Object pb = policyBuilderClass.getConstructor(Context.class).newInstance(shell);
        policyBuilderClass.getMethod("addMix", mixClass).invoke(pb, mix);
        Object policy = policyBuilderClass.getMethod("build").invoke(pb);
        Method register = AudioManager.class.getDeclaredMethod("registerAudioPolicyStatic", policyClass);
        register.setAccessible(true);
        int error = (int) register.invoke(null, policy);
        if (error != 0) throw new IllegalStateException("audio policy refused: " + error);

        // As AudioPolicy.createAudioRecordSink, but with the shell's identity: that one takes it
        // from the process's application, which here is the system's.
        int chunkBytes = rate / 50 * 4;  // 20 ms
        AudioRecord record;
        try {
            AudioAttributes.Builder ab = new AudioAttributes.Builder();
            AudioAttributes.Builder.class.getMethod("setInternalCapturePreset", int.class)
                    .invoke(ab, MediaRecorder.AudioSource.REMOTE_SUBMIX);
            Method addTag = AudioAttributes.Builder.class.getMethod("addTag", String.class);
            addTag.invoke(ab, "addr=" + mixClass.getMethod("getRegistration").invoke(mix));
            addTag.invoke(ab, "fixedVolume");  // AudioRecord.SUBMIX_FIXED_VOLUME
            int min = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_STEREO, AudioFormat.ENCODING_PCM_16BIT);
            AudioRecord.Builder b = new AudioRecord.Builder()
                    .setContext(shell)
                    .setAudioFormat(format)
                    .setBufferSizeInBytes(Math.max(min, chunkBytes * 8));
            AudioRecord.Builder.class.getMethod("setAudioAttributes", AudioAttributes.class).invoke(b, ab.build());
            record = b.build();
        } catch (Exception | Error e) {
            unregister(shell, policy);
            throw e;
        }
        try {
            if (record.getState() != AudioRecord.STATE_INITIALIZED) {
                throw new IllegalStateException("sound capture not initialized");
            }
            record.startRecording();
        } catch (RuntimeException e) {
            record.release();
            unregister(shell, policy);
            throw e;
        }
        ShellSound s = new ShellSound(shell, policy, record, out, chunkBytes);
        new Thread(s::pump, "fdex-sound").start();
        return s;
    }

    /**
     * Unregisters the policy, through the public system call: AudioRecord's own way of doing it on
     * release (unregisterAudioPolicyOnRelease) is not public and differs between Android versions.
     */
    private static void unregister(Context shell, Object policy) {
        try {
            AudioManager.class.getMethod("unregisterAudioPolicy", policy.getClass())
                    .invoke(shell.getSystemService(AudioManager.class), policy);
        } catch (ReflectiveOperationException | RuntimeException e) {
            Log.w(TAG, "sound policy left registered: " + e);
        }
    }

    private void pump() {
        try (OutputStream o = new ParcelFileDescriptor.AutoCloseOutputStream(out)) {
            while (running) {
                int n = record.read(chunk, 0, chunk.length);
                if (n < 0) throw new IOException("read " + n);
                if (n > 0) o.write(chunk, 0, n);
            }
        } catch (IOException e) {
            if (running) Log.i(TAG, "sound no longer read: " + e.getMessage());
        } finally {
            synchronized (this) {
                released = true;
                record.release();
            }
            unregister(shell, policy);
            Log.i(TAG, "sound capture ended");
        }
    }

    /** Ends the capture; the app's end of the pipe then ends too. */
    void stop() {
        running = false;
        synchronized (this) {
            if (released) return;
            try {
                record.stop();  // ends a read in progress
            } catch (IllegalStateException ignored) {
            }
        }
    }
}
