package com.stastyle.fdex;

import android.Manifest;
import android.annotation.SuppressLint;
import android.content.ComponentName;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.media.projection.MediaProjection;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.service.quicksettings.TileService;
import android.util.Log;
import android.view.Surface;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArraySet;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Casting to a Chromecast by its IP address, so it works over the phone's own hotspot (where
 * Android's Cast discovery finds nothing). A session is the Cast Streaming mirroring protocol,
 * sender side: Cast v2 control channel, launch the mirroring receiver app, OFFER / ANSWER, then
 * encrypted RTP over UDP.
 *
 * <p>The TV gets its own DeX desktop at 1920 x 1080, drawn straight into the video encoder, and
 * the phone stays a phone (like Samsung's Wireless DeX); without Shizuku, or with DeX turned off
 * for casting, the TV mirrors the phone's screen instead.
 *
 * <p>State and listener callbacks are on the main thread; each session connects on its own
 * thread and closes on another.
 */
final class CastController {

    enum State { OFF, CONNECTING, ON }

    interface Listener {
        void onCastStateChanged(State state);
    }

    /** Chrome's audio + video mirroring receiver, then Android's screen mirroring receiver. */
    static final String[] APP_IDS = {"0F5096E8", "674A0243"};
    /** Binding the Shizuku service and starting DeX, when it is not running yet. */
    private static final long DEX_WAIT_MS = 20_000;
    private static final int CONNECT_TIMEOUT_MS = 5000;
    /** Launching the receiver app can take several seconds on an idle TV. */
    private static final long REPLY_TIMEOUT_MS = 15_000;
    private static final int PT_AUDIO = 127;  // payload types every Cast receiver accepts
    private static final int PT_VIDEO = 96;

    static final String CONNECT_FAILED = "cast_connect_failed";
    static final String LAUNCH_FAILED = "cast_launch_failed";
    static final String REJECTED = "cast_rejected";
    static final String ENDED_BY_TV = "cast_ended_by_tv";
    static final String CONNECTION_LOST = "cast_connection_lost";
    static final String NO_PROJECTION = "cast_no_projection";
    static final String DEX_ENDED = "cast_dex_ended";

    static final String PREFS = "cast";
    static final String PREF_HOST = "host";
    static final String PREF_NAME = "name";
    static final String PREF_AUDIO = "audio";
    static final String PREF_DEX = "dex";

    private static final String TAG = FdexDisplayService.TAG;

    @SuppressLint("StaticFieldLeak") // holds the application context only
    private static CastController instance;

    static synchronized CastController get(Context context) {
        if (instance == null) instance = new CastController(context.getApplicationContext());
        return instance;
    }

    private final Context app;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final CopyOnWriteArraySet<Listener> listeners = new CopyOnWriteArraySet<>();
    private State state = State.OFF;
    private String lastError;
    private String deviceName;
    private Session session;
    /** When the TV began to show the cast (elapsedRealtime). */
    private long since;

    private CastController(Context app) {
        this.app = app;
    }

    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /** Sound goes to the TV when the user wants it and RECORD_AUDIO is granted. */
    static boolean audioWanted(Context c) {
        return prefs(c).getBoolean(PREF_AUDIO, true)
                && c.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
    }

    /** DeX goes to the TV when the user wants it and Shizuku can do it without asking. */
    static boolean dexWanted(Context c) {
        return prefs(c).getBoolean(PREF_DEX, true) && ShizukuLink.granted();
    }

    State state() {
        return state;
    }

    boolean isActive() {
        return state != State.OFF;
    }

    /** Why the last cast failed or ended from the TV side; null if it did not. */
    String lastError() {
        return lastError;
    }

    String deviceName() {
        return deviceName;
    }

    /** Forgets the last failure: the user has seen it and moved on. */
    void clearError() {
        lastError = null;
    }

    /** When the TV began to show the cast (elapsedRealtime); 0 unless it does. */
    long since() {
        return state == State.ON ? since : 0;
    }

    /** True while the phone's sound goes to the TV: asked for, and the stream has it. */
    boolean sound() {
        Session s = session;
        return state == State.ON && s != null && s.hasSound();
    }

    void addListener(Listener l) {
        listeners.add(l);
    }

    void removeListener(Listener l) {
        listeners.remove(l);
    }

    /** Starts casting through {@code projection}, which this session now owns (main thread). */
    void start(MediaProjection projection, String host, String name) {
        if (session != null) {
            // Replaced, not ended: no OFF in between, or the service would leave the foreground.
            Session old = session;
            session = null;
            new Thread(old::close, "fdex-cast-close").start();
        }
        lastError = null;
        deviceName = name;
        Session s = new Session(projection, host, audioWanted(app), dexWanted(app));
        session = s;
        setState(State.CONNECTING);
        new Thread(s::run, "fdex-cast-connect").start();
    }

    /** No screen capture to cast from (the user declined, or the system refused). */
    void startFailed(String reason) {
        if (session != null) return;  // the running cast goes on
        lastError = reason;
        setState(State.OFF);
    }

    void stop() {
        if (session == null) return;
        Log.i(TAG, "cast stop");
        end(session, null);
    }

    private void started(Session s) {
        if (s != session) return;
        Log.i(TAG, "casting to " + deviceName + " (" + s.host + ")");
        prefs(app).edit().putString(PREF_HOST, s.host).putString(PREF_NAME, deviceName).apply();
        since = SystemClock.elapsedRealtime();
        setState(State.ON);
    }

    private void failed(Session s, String reason) {
        if (s != session) return;
        Log.w(TAG, "cast failed: " + reason);
        end(s, reason);
    }

    private void end(Session s, String reason) {
        session = null;
        lastError = reason;
        new Thread(s::close, "fdex-cast-close").start();
        setState(State.OFF);
    }

    private void setState(State s) {
        state = s;
        for (Listener l : listeners) l.onCastStateChanged(s);
        TileService.requestListeningState(app, new ComponentName(app, CastTileService.class));
    }

    /** A failure with a reason code for the user. */
    private static final class CastException extends Exception {
        CastException(String reason) {
            super(reason);
        }
    }

    /** One stream as offered: codec, SSRC and keys. */
    private static final class Offered {
        final int index;
        final boolean audio;
        final String codec;
        final int ssrc;
        final byte[] key = new byte[16];
        final byte[] ivMask = new byte[16];

        Offered(int index, boolean audio, String codec, SecureRandom rnd) {
            this.index = index;
            this.audio = audio;
            this.codec = codec;
            // Chrome's ranges: audio SSRCs below video ones, both positive.
            this.ssrc = audio ? 1 + rnd.nextInt(500_000) : 500_001 + rnd.nextInt(500_000);
            rnd.nextBytes(key);
            rnd.nextBytes(ivMask);
        }

        JSONObject toJson(CastTuning tuning) throws JSONException {
            JSONObject o = new JSONObject()
                    .put("index", index)
                    .put("type", audio ? "audio_source" : "video_source")
                    .put("codecName", codec)
                    .put("rtpProfile", "cast")
                    .put("rtpPayloadType", audio ? PT_AUDIO : PT_VIDEO)
                    .put("ssrc", ssrc)
                    .put("targetDelay", tuning.delayMs)
                    .put("aesKey", hex(key))
                    .put("aesIvMask", hex(ivMask))
                    .put("receiverRtcpEventLog", tuning.eventLog)
                    .put("codecParameter", "")
                    .put("timeBase", "1/" + (audio ? RtpSender.TIMEBASE_AUDIO : RtpSender.TIMEBASE_VIDEO))
                    .put("channels", audio ? AudioCapture.CHANNELS : 1);
            if (audio) {
                o.put("bitRate", AudioCapture.BIT_RATE);
            } else {
                o.put("maxFrameRate", String.valueOf(tuning.fps))
                        .put("maxBitRate", tuning.bitRate)
                        .put("resolutions", new JSONArray().put(new JSONObject()
                                .put("width", VideoCapture.WIDTH).put("height", VideoCapture.HEIGHT)))
                        .put("profile", "")
                        .put("level", "")
                        .put("protection", "")
                        .put("errorRecoveryMode", "");
            }
            return o;
        }
    }

    static String hex(byte[] b) {
        StringBuilder sb = new StringBuilder(b.length * 2);
        for (byte x : b) sb.append(Character.forDigit(x >> 4 & 0xF, 16)).append(Character.forDigit(x & 0xF, 16));
        return sb.toString();
    }

    private final class Session implements CastChannel.Listener {
        final MediaProjection projection;
        final String host;
        final boolean wantAudio;
        final boolean wantDex;
        private final DexController dex = DexController.get(app);
        private final SecureRandom rnd = new SecureRandom();
        private final AtomicInteger requestIds = new AtomicInteger(1);
        private final Map<Integer, CompletableFuture<JSONObject>> requests = new ConcurrentHashMap<>();
        private final Map<Integer, CompletableFuture<JSONObject>> offers = new ConcurrentHashMap<>();
        private final MediaProjection.Callback projectionCallback = new MediaProjection.Callback() {
            @Override
            public void onStop() {
                Log.i(TAG, "screen capture stopped");
                main.post(() -> {
                    if (session == Session.this) end(Session.this, null);
                });
            }
        };
        /** DeX left the TV (stopped from its tile, or Shizuku went away): the cast ends with it. */
        private final DexController.Listener dexListener = state -> {
            if (!dex.onTv()) failed(this, DEX_ENDED);
        };
        private boolean closed;
        private boolean captureEnded;
        private CastChannel channel;
        private volatile String transportId;
        private volatile String sessionId;
        private CastStreamer streamer;
        private VideoCapture video;
        private AudioCapture audio;
        private RtpSender videoSender;
        private CastTuning tuning = CastTuning.DEFAULT;

        Session(MediaProjection projection, String host, boolean wantAudio, boolean wantDex) {
            this.projection = projection;
            this.host = host;
            this.wantAudio = wantAudio;
            this.wantDex = wantDex;
        }

        private synchronized boolean isClosed() {
            return closed;
        }

        synchronized boolean hasSound() {
            return audio != null;
        }

        void run() {
            try {
                projection.registerCallback(projectionCallback, main);
                CastChannel ch = CastChannel.open(host, CONNECT_TIMEOUT_MS, this);
                synchronized (this) {
                    if (closed) {
                        ch.close();
                        return;
                    }
                    channel = ch;
                }
                ch.send(CastChannel.RECEIVER_ID, CastChannel.NS_CONNECTION, connect());
                JSONObject receiverApp = launch();
                transportId = receiverApp.getString("transportId");
                sessionId = receiverApp.optString("sessionId", null);
                Log.i(TAG, "cast app " + receiverApp.optString("appId") + " transport=" + transportId);
                ch.send(transportId, CastChannel.NS_CONNECTION, connect());
                negotiate();
                main.post(() -> started(this));
            } catch (CastException e) {
                main.post(() -> failed(this, e.getMessage()));
            } catch (Exception e) {
                Log.w(TAG, "cast session", e);
                String reason = (channel == null ? CONNECT_FAILED : CONNECTION_LOST) + ": " + e.getMessage();
                main.post(() -> failed(this, reason));
            }
        }

        private String connect() throws JSONException {
            return new JSONObject().put("type", "CONNECT").put("origin", new JSONObject())
                    .put("userAgent", "F-Dex/" + BuildConfig.VERSION_NAME).toString();
        }

        private JSONObject launch() throws Exception {
            for (String appId : APP_IDS) {
                int id = requestIds.getAndIncrement();
                JSONObject reply = await(requests, id, CastChannel.RECEIVER_ID, CastChannel.NS_RECEIVER,
                        new JSONObject().put("type", "LAUNCH").put("appId", appId).put("requestId", id));
                JSONObject a = findApp(reply, appId, null);
                if (a != null && a.has("transportId")) return a;
                Log.w(TAG, "launch " + appId + " failed: " + reply);
            }
            throw new CastException(LAUNCH_FAILED);
        }

        /** OFFER H.264 first, VP8 if the receiver will not take H.264; then start the streams. */
        private void negotiate() throws Exception {
            tuning = CastTuning.read();
            Log.i(TAG, "cast tuning " + tuning);
            AudioCapture a = null;
            if (wantAudio && tuning.audio) {
                a = new AudioCapture(projection);
                try {
                    a.prepare();
                } catch (Exception e) {
                    Log.w(TAG, "no sound for this cast: " + e);
                    a = null;
                }
            }
            synchronized (this) {
                if (closed) {
                    if (a != null) a.stop();
                    throw new CastException(CONNECTION_LOST);
                }
                audio = a;
            }
            for (String codec : new String[]{VideoCapture.H264, VideoCapture.VP8}) {
                List<Offered> streams = new ArrayList<>();
                if (audio != null) streams.add(new Offered(0, true, "opus", rnd));
                streams.add(new Offered(1, false, codec, rnd));
                JSONArray supported = new JSONArray();
                for (Offered o : streams) supported.put(o.toJson(tuning));
                int seq = requestIds.getAndIncrement();
                JSONObject reply = await(offers, seq, transportId, CastChannel.NS_WEBRTC, new JSONObject()
                        .put("type", "OFFER").put("seqNum", seq)
                        .put("offer", new JSONObject().put("castMode", "mirroring").put("supportedStreams", supported)));
                JSONObject answer = reply.optJSONObject("answer");
                if (!"ok".equals(reply.optString("result")) || answer == null) {
                    Log.w(TAG, "offer " + codec + " rejected: " + reply);
                    continue;
                }
                Log.i(TAG, "answer " + answer);
                if (startStreams(streams, answer)) return;
                Log.w(TAG, "receiver took no " + codec + " video");
            }
            throw new CastException(REJECTED);
        }

        private boolean startStreams(List<Offered> streams, JSONObject answer) throws Exception {
            JSONArray indexes = answer.getJSONArray("sendIndexes");
            JSONArray ssrcs = answer.getJSONArray("ssrcs");
            Offered videoOffer = null, audioOffer = null;
            int videoReceiverSsrc = 0, audioReceiverSsrc = 0;
            for (int i = 0; i < indexes.length(); i++) {
                for (Offered o : streams) {
                    if (o.index != indexes.getInt(i)) continue;
                    if (o.audio) {
                        audioOffer = o;
                        audioReceiverSsrc = (int) ssrcs.optLong(i);
                    } else {
                        videoOffer = o;
                        videoReceiverSsrc = (int) ssrcs.optLong(i);
                    }
                }
            }
            if (videoOffer == null) return false;
            CastStreamer st = new CastStreamer(host, answer.getInt("udpPort"), this::keyFrameNeeded);
            long now = System.nanoTime();
            long wall = System.currentTimeMillis();
            RtpSender vs = new RtpSender(videoOffer.ssrc, PT_VIDEO, RtpSender.TIMEBASE_VIDEO, videoOffer.key,
                    videoOffer.ivMask, rnd.nextInt(), now, wall, st::send);
            vs.setReceiverSsrc(videoReceiverSsrc);
            st.add(vs);
            RtpSender as = null;
            if (audioOffer != null) {
                as = new RtpSender(audioOffer.ssrc, PT_AUDIO, RtpSender.TIMEBASE_AUDIO, audioOffer.key,
                        audioOffer.ivMask, rnd.nextInt(), now, wall, st::send);
                as.setReceiverSsrc(audioReceiverSsrc);
                st.add(as);
            }
            VideoCapture vc = new VideoCapture(vs, videoOffer.codec, tuning.fps, tuning.bitRate,
                    reason -> main.post(() -> failed(this, reason)));
            synchronized (this) {
                if (closed) {
                    st.close();
                    throw new CastException(CONNECTION_LOST);
                }
                streamer = st;
                videoSender = vs;
                video = vc;
            }
            st.start();
            Surface input = vc.start();
            boolean onTv = wantDex && showDex(input);
            if (isClosed()) throw new CastException(CONNECTION_LOST);
            if (!onTv) vc.mirror(projection, app.getResources().getDisplayMetrics().densityDpi);
            if (as != null) {
                ParcelFileDescriptor pcm = onTv ? dex.soundOn(AudioCapture.RATE) : null;
                synchronized (this) {
                    if (closed) {
                        if (pcm != null) pcm.close();
                        throw new CastException(CONNECTION_LOST);
                    }
                    if (pcm != null) audio.useShellSound(pcm);
                }
                audio.start(as::sendFrame);
            } else if (audio != null) {
                audio.stop();  // offered but not taken
            }
            if (onTv && (as == null || audio.fromShell())) endScreenCapture();
            Log.i(TAG, "streaming " + (onTv ? "DeX" : "the phone screen") + " as " + videoOffer.codec
                    + (as != null ? " + opus audio" : " without sound") + " to " + host + ":" + answer.getInt("udpPort"));
            return true;
        }

        /**
         * Ends the screen capture: with DeX on the TV and the sound from the Shizuku service
         * nothing needs it, and while it runs Android hides the pointer from the TV over apps that
         * show private content (Messages, for one).
         */
        private void endScreenCapture() {
            synchronized (this) {
                if (captureEnded) return;
                captureEnded = true;
            }
            projection.unregisterCallback(projectionCallback);
            projection.stop();
            Log.i(TAG, "screen capture ended");
        }

        /** Puts DeX on the TV, drawing into the encoder's {@code input}; false to mirror the phone instead. */
        private boolean showDex(Surface input) {
            CompletableFuture<Integer> shown = new CompletableFuture<>();
            main.post(() -> dex.showOnTv(input, VideoCapture.WIDTH, VideoCapture.HEIGHT, Density.tvDpi(app))
                    .whenComplete((id, e) -> shown.complete(id == null ? -1 : id)));
            int id;
            try {
                id = shown.get(DEX_WAIT_MS, TimeUnit.MILLISECONDS);
            } catch (Exception e) {
                id = -1;
            }
            if (id < 0) {
                Log.w(TAG, "DeX did not come up on the TV; mirroring the phone instead");
                main.post(() -> dex.leaveTv(input, () -> { }));
                return false;
            }
            Log.i(TAG, "DeX on the TV, display " + id);
            main.post(() -> {
                if (isClosed()) return;  // close() takes DeX back
                if (dex.onTv()) {
                    dex.addListener(dexListener);
                } else {
                    failed(this, DEX_ENDED);
                }
            });
            return true;
        }

        /** Takes DeX off the encoder before the encoder goes (waits up to 2 s). */
        private void leaveDex(Surface input) {
            CountDownLatch done = new CountDownLatch(1);
            main.post(() -> {
                dex.removeListener(dexListener);
                dex.leaveTv(input, done::countDown);
            });
            try {
                done.await(2, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }

        private void keyFrameNeeded(RtpSender s) {
            VideoCapture vc = video;
            if (s == videoSender && vc != null) vc.requestKeyFrame();
        }

        /** Sends {@code message} and waits for the reply that carries {@code id}. */
        private JSONObject await(Map<Integer, CompletableFuture<JSONObject>> pending, int id, String destination,
                                 String namespace, JSONObject message) throws Exception {
            CompletableFuture<JSONObject> reply = new CompletableFuture<>();
            pending.put(id, reply);
            try {
                channel.send(destination, namespace, message.toString());
                return reply.get(REPLY_TIMEOUT_MS, TimeUnit.MILLISECONDS);
            } catch (java.util.concurrent.TimeoutException e) {
                throw new CastException(CONNECT_FAILED + ": no reply to " + message.optString("type"));
            } finally {
                pending.remove(id);
            }
        }

        @Override
        public void onMessage(CastProto.Message m, JSONObject payload) {
            String type = payload.optString("type");
            if (CastChannel.NS_RECEIVER.equals(m.namespace)) {
                CompletableFuture<JSONObject> f = requests.remove(payload.optInt("requestId", 0));
                if (f != null) {
                    f.complete(payload);
                } else if ("RECEIVER_STATUS".equals(type) && sessionId != null && findApp(payload, null, sessionId) == null) {
                    Log.i(TAG, "cast app no longer running on the TV");
                    main.post(() -> failed(this, ENDED_BY_TV));
                }
            } else if (CastChannel.NS_WEBRTC.equals(m.namespace)) {
                CompletableFuture<JSONObject> f = offers.remove(payload.optInt("seqNum", -1));
                if (f != null) {
                    f.complete(payload);
                } else {
                    Log.i(TAG, "cast webrtc message: " + type);
                }
            } else if (CastChannel.NS_CONNECTION.equals(m.namespace) && "CLOSE".equals(type)) {
                Log.i(TAG, "cast connection closed by " + m.source);
                main.post(() -> failed(this, ENDED_BY_TV));
            }
        }

        @Override
        public void onClosed(String reason) {
            main.post(() -> failed(this, CONNECTION_LOST + ": " + reason));
        }

        /** Ends everything: streams, then the receiver app, then the screen capture. */
        void close() {
            CastChannel ch;
            synchronized (this) {
                closed = true;
                ch = channel;
            }
            for (CompletableFuture<JSONObject> f : requests.values()) f.cancel(true);
            for (CompletableFuture<JSONObject> f : offers.values()) f.cancel(true);
            if (audio != null) audio.stop();
            if (video != null) {
                Surface input = video.input();
                if (input != null) leaveDex(input);
                video.stop();
            }
            if (streamer != null) streamer.close();
            if (ch != null) {
                try {
                    if (sessionId != null) {
                        ch.send(CastChannel.RECEIVER_ID, CastChannel.NS_RECEIVER, new JSONObject().put("type", "STOP")
                                .put("sessionId", sessionId).put("requestId", requestIds.getAndIncrement()).toString());
                    }
                    if (transportId != null) ch.send(transportId, CastChannel.NS_CONNECTION, "{\"type\":\"CLOSE\"}");
                    ch.send(CastChannel.RECEIVER_ID, CastChannel.NS_CONNECTION, "{\"type\":\"CLOSE\"}");
                } catch (IOException | JSONException e) {
                    Log.i(TAG, "cast close: " + e);
                }
                ch.close();
            }
            endScreenCapture();
            Log.i(TAG, "cast session closed");
        }
    }

    /** The running app in a RECEIVER_STATUS with this app id or session id, or null. */
    static JSONObject findApp(JSONObject status, String appId, String sessionId) {
        JSONObject s = status.optJSONObject("status");
        JSONArray apps = s == null ? null : s.optJSONArray("applications");
        if (apps == null) return null;
        for (int i = 0; i < apps.length(); i++) {
            JSONObject a = apps.optJSONObject(i);
            if (a == null) continue;
            if (appId != null && appId.equals(a.optString("appId"))) return a;
            if (sessionId != null && sessionId.equals(a.optString("sessionId"))) return a;
        }
        return null;
    }
}
