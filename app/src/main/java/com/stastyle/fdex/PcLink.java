package com.stastyle.fdex;

import android.util.Log;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;

/**
 * One WebSocket to a computer's page. What goes out waits in a {@link PcQueue} for its own
 * thread, so a slow network drops video frames (and sound, if it stalls) instead of holding up
 * DeX's encoders or the input coming in; the connection's own thread reads the page's messages.
 */
final class PcLink {

    /** The page pings every 2 s; this long without a word, it is gone. */
    static final int READ_TIMEOUT_MS = 10_000;
    /**
     * While its tab is hidden: the browser can hold the page's timers back for a minute (Chrome
     * does after five minutes hidden), and its pings with them.
     */
    static final int HIDDEN_READ_TIMEOUT_MS = 75_000;
    /**
     * The page's messages are small (a key, a move, a few characters of text) but for text it
     * copied, of up to ShellClipboard.MAX_TEXT characters, each up to six bytes in JSON.
     */
    private static final int MAX_MESSAGE = 1024 * 1024;
    /** About four frames, at most: the picture lags no more than that behind DeX. */
    private static final int QUEUE_BYTES = 1_500_000;
    private static final int QUEUE_FRAMES = 4;
    static final int CLOSE_NORMAL = 1000;
    static final int CLOSE_POLICY = 1008;
    private static final String TAG = FdexDisplayService.TAG;

    /** The computer's address, as the phone shows it. */
    final String address;
    private final Socket socket;
    private final InputStream in;
    private final OutputStream out;
    private final PcQueue queue = new PcQueue(QUEUE_BYTES, QUEUE_FRAMES);
    private volatile boolean closed;
    private volatile Runnable onLost;

    PcLink(Socket socket, InputStream in, OutputStream out, String address) {
        this.socket = socket;
        this.in = in;
        this.out = out;
        this.address = address;
    }

    /** Starts sending. */
    void start() {
        new Thread(this::write, "fdex-pc-send").start();
    }

    /** Runs once the sending side breaks (the network, or the page went away). */
    void onLost(Runnable r) {
        onLost = r;
    }

    /**
     * The page's next message; null once it closed the socket. Pings are answered here. Throws
     * on a broken connection, and when the page has been silent for {@link #READ_TIMEOUT_MS}.
     */
    JSONObject next() throws IOException {
        while (true) {
            WebSocket.Frame f = WebSocket.read(in, MAX_MESSAGE);
            switch (f.opcode()) {
                case WebSocket.PING:
                    queue.message(WebSocket.PONG, f.payload());
                    break;
                case WebSocket.CLOSE:
                    return null;
                case WebSocket.TEXT:
                    try {
                        return new JSONObject(f.text());
                    } catch (JSONException e) {
                        throw new IOException("not a message: " + e.getMessage());
                    }
                default:
                    break;  // pongs; the page sends no binary messages
            }
        }
    }

    /** How long the page may be silent from now on; the connection's thread, between reads. */
    void readTimeout(int ms) {
        try {
            socket.setSoTimeout(ms);
        } catch (IOException e) {
            Log.i(TAG, "computer " + address + ": read timeout: " + e);
        }
    }

    void send(JSONObject message) {
        queue.message(WebSocket.TEXT, message.toString().getBytes(StandardCharsets.UTF_8));
    }

    /** Sends {@code {"t": type}}. */
    void send(String type) {
        send(PcSession.message(type));
    }

    /** Queues a video frame; false if it was dropped. */
    boolean frame(byte[] prefix, byte[] data, int length, boolean key) {
        return queue.frame(prefix, data, length, key);
    }

    /** Queues a sound packet; false if it was dropped. */
    boolean sound(byte[] prefix, byte[] data, int length) {
        return queue.sound(prefix, data, length);
    }

    /** Closes the socket after what is queued so far, as a WebSocket close with {@code reason}. */
    void finish(int code, String reason) {
        queue.message(WebSocket.CLOSE, WebSocket.closePayload(code, reason));
    }

    /** Closes the socket at once. */
    void close() {
        if (closed) return;
        closed = true;
        queue.close();
        try {
            socket.close();
        } catch (IOException ignored) {
            // closed anyway
        }
    }

    boolean closed() {
        return closed;
    }

    private void write() {
        try {
            while (!closed) {
                PcQueue.Item it = queue.take(1000);
                if (it == null) continue;
                WebSocket.write(out, it.opcode(), it.prefix(), it.data(), it.length());
                out.flush();
                if (it.opcode() == WebSocket.CLOSE) break;
            }
        } catch (IOException e) {
            if (!closed) Log.i(TAG, "computer " + address + ": send: " + e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        close();
        Runnable r = onLost;
        if (r != null) r.run();
    }
}
