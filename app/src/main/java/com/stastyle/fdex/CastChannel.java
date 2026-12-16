package com.stastyle.fdex;

import android.util.Log;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.Closeable;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.security.cert.X509Certificate;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;

/**
 * A Cast v2 control connection: TLS to port 8009, 4-byte length + {@link CastProto} message,
 * and the heartbeat (we ping every 5 s and answer the receiver's pings).
 */
final class CastChannel implements Closeable {

    static final int PORT = 8009;
    static final String NS_CONNECTION = "urn:x-cast:com.google.cast.tp.connection";
    static final String NS_HEARTBEAT = "urn:x-cast:com.google.cast.tp.heartbeat";
    static final String NS_RECEIVER = "urn:x-cast:com.google.cast.receiver";
    static final String NS_WEBRTC = "urn:x-cast:com.google.cast.webrtc";
    static final String SENDER_ID = "sender-fdex";
    static final String RECEIVER_ID = "receiver-0";

    private static final String TAG = FdexDisplayService.TAG;
    private static final int MAX_MESSAGE = 1 << 16;
    private static final long PING_MS = 5000;
    /** No message at all (not even a pong) for this long means the receiver is gone. */
    private static final int READ_TIMEOUT_MS = 15_000;

    interface Listener {
        /** A message from the receiver, on the reader thread. Heartbeats are handled here. */
        void onMessage(CastProto.Message message, JSONObject payload);

        /** The connection ended without {@link #close()}; called once, on the reader thread. */
        void onClosed(String reason);
    }

    private final SSLSocket socket;
    private final DataOutputStream out;
    private final Listener listener;
    private final ScheduledExecutorService pinger =
            Executors.newSingleThreadScheduledExecutor(r -> new Thread(r, "fdex-cast-ping"));
    private volatile boolean closed;

    /**
     * Connects and starts reading. The receiver's certificate is self-signed per device, so it is
     * not checked: the target is a device the user picked on their own local network.
     */
    static CastChannel open(String host, int timeoutMs, Listener listener) throws IOException {
        SSLSocket s;
        try {
            s = (SSLSocket) anyCertificate().createSocket();
        } catch (Exception e) {
            throw new IOException("tls: " + e, e);
        }
        try {
            s.connect(new InetSocketAddress(host, PORT), timeoutMs);
            s.setSoTimeout(READ_TIMEOUT_MS);
            s.setTcpNoDelay(true);
            s.startHandshake();
        } catch (IOException e) {
            try {
                s.close();
            } catch (IOException ignored) {
            }
            throw e;
        }
        return new CastChannel(s, listener);
    }

    private CastChannel(SSLSocket socket, Listener listener) throws IOException {
        this.socket = socket;
        this.out = new DataOutputStream(socket.getOutputStream());
        this.listener = listener;
        new Thread(this::readLoop, "fdex-cast-control").start();
        pinger.scheduleWithFixedDelay(() -> sendQuietly(RECEIVER_ID, NS_HEARTBEAT, "{\"type\":\"PING\"}"),
                PING_MS, PING_MS, TimeUnit.MILLISECONDS);
    }

    synchronized void send(String destination, String namespace, String json) throws IOException {
        if (closed) throw new IOException("channel closed");
        byte[] m = CastProto.encode(SENDER_ID, destination, namespace, json);
        out.writeInt(m.length);
        out.write(m);
        out.flush();
    }

    void sendQuietly(String destination, String namespace, String json) {
        try {
            send(destination, namespace, json);
        } catch (IOException e) {
            if (!closed) Log.w(TAG, "cast send failed: " + e);
        }
    }

    private void readLoop() {
        String reason = "closed by the receiver";
        try {
            DataInputStream in = new DataInputStream(new BufferedInputStream(socket.getInputStream()));
            while (!closed) {
                int len = in.readInt();
                if (len < 0 || len > MAX_MESSAGE) throw new IOException("bad message length " + len);
                byte[] b = new byte[len];
                in.readFully(b);
                CastProto.Message m = CastProto.decode(b);
                if (m == null) continue;
                JSONObject payload;
                try {
                    payload = new JSONObject(m.payload);
                } catch (JSONException e) {
                    Log.w(TAG, "cast: non-JSON message on " + m.namespace);
                    continue;
                }
                if (NS_HEARTBEAT.equals(m.namespace)) {
                    if ("PING".equals(payload.optString("type"))) {
                        sendQuietly(m.source, NS_HEARTBEAT, "{\"type\":\"PONG\"}");
                    }
                    continue;
                }
                listener.onMessage(m, payload);
            }
        } catch (Exception e) {
            reason = e.getClass().getSimpleName() + (e.getMessage() == null ? "" : " " + e.getMessage());
        }
        boolean wasClosed = closed;
        shutdown();
        if (!wasClosed) listener.onClosed(reason);
    }

    @Override
    public void close() {
        shutdown();
    }

    private void shutdown() {
        closed = true;
        pinger.shutdownNow();
        try {
            socket.close();
        } catch (IOException ignored) {
        }
    }

    /** TLS that takes any certificate: each Cast device's own is self-signed. */
    static SSLSocketFactory anyCertificate() throws GeneralSecurityException {
        SSLContext ctx = SSLContext.getInstance("TLS");
        ctx.init(null, new TrustManager[]{new AnyCertificate()}, new SecureRandom());
        return ctx.getSocketFactory();
    }

    @SuppressWarnings("CustomX509TrustManager")
    private static final class AnyCertificate implements X509TrustManager {
        @Override
        public void checkClientTrusted(X509Certificate[] chain, String authType) {
        }

        @Override
        public void checkServerTrusted(X509Certificate[] chain, String authType) {
        }

        @Override
        public X509Certificate[] getAcceptedIssuers() {
            return new X509Certificate[0];
        }
    }
}
