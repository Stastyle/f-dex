package com.stastyle.fdex;

import android.content.Context;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
import android.system.StructPollfd;
import android.util.Log;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;

/**
 * The phone's small web server for DeX on a computer: HTTPS with the phone's own certificate
 * (see PcCert) on a random five-digit port (see PcPort), serving the page's three files and its
 * WebSocket. Only computers on the phone's local network get an answer; plain HTTP to the same port
 * gets sent on to HTTPS, so typing the address without "https://" works too. One thread per
 * connection.
 */
final class PcServer {

    /** A page opened its WebSocket; runs on the connection's thread for as long as the socket lives. */
    interface Hooks {
        void serve(PcLink link);
    }

    /** Random ports tried before giving up. */
    private static final int PORT_TRIES = 20;
    /** The page needs two or three at a time; more is someone knocking. */
    private static final int MAX_CONNECTIONS = 16;
    /** For the first bytes and the TLS handshake. */
    private static final int HANDSHAKE_TIMEOUT_MS = 10_000;
    /** A browser keeps an idle connection for its next request this long. */
    private static final int IDLE_TIMEOUT_MS = 30_000;
    /** The first byte of a TLS handshake record. */
    private static final int TLS_HANDSHAKE = 0x16;
    /** A page's last words ("stopped") get this long to go out before its socket closes. */
    private static final int LINGER_MS = 1000;
    private static final String[] FILES = {"index.html", "app.js", "app.css"};
    private static final String TAG = FdexDisplayService.TAG;

    private final SSLContext tls;
    private final Hooks hooks;
    private final Map<String, byte[]> files = new HashMap<>();
    private final ServerSocket server;
    private final AtomicInteger connections = new AtomicInteger();
    private final Set<Socket> open = ConcurrentHashMap.newKeySet();
    private volatile boolean closed;

    /** Binds a free random port; {@link #start} then takes connections. */
    PcServer(Context app, SSLContext tls, Hooks hooks) throws IOException {
        this.tls = tls;
        this.hooks = hooks;
        for (String name : FILES) {
            try (InputStream in = app.getAssets().open("pc/" + name)) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] b = new byte[16 * 1024];
                for (int n; (n = in.read(b)) > 0; ) out.write(b, 0, n);
                files.put("/" + name, out.toByteArray());
            }
        }
        files.put("/", files.get("/index.html"));
        ServerSocket s = null;
        IOException last = null;
        SecureRandom random = new SecureRandom();
        for (int i = 0; i < PORT_TRIES && s == null; i++) {
            ServerSocket tryIt = new ServerSocket();
            try {
                tryIt.setReuseAddress(true);
                tryIt.bind(new InetSocketAddress(PcPort.random(random)), 16);
                s = tryIt;
            } catch (IOException e) {
                tryIt.close();
                last = e;
            }
        }
        if (s == null) throw last != null ? last : new IOException("no free port");
        server = s;
    }

    int port() {
        return server.getLocalPort();
    }

    void start() {
        new Thread(this::accept, "fdex-pc-server").start();
        Log.i(TAG, "computer server on port " + port());
    }

    /** Closes the port and every connection. */
    void close() {
        if (closed) return;
        closed = true;
        try {
            server.close();
        } catch (IOException ignored) {
            // closed anyway
        }
        // The connections a moment later, once the pages heard why.
        Socket[] left = open.toArray(new Socket[0]);
        open.clear();
        if (left.length == 0) return;
        new Thread(() -> {
            SystemClock.sleep(LINGER_MS);
            for (Socket s : left) quietly(s);
        }, "fdex-pc-close").start();
    }

    private void accept() {
        while (!closed) {
            Socket s;
            try {
                s = server.accept();
            } catch (IOException e) {
                if (!closed) Log.w(TAG, "computer server: " + e);
                return;
            }
            InetAddress remote = s.getInetAddress();
            if (!PcAccess.allowed(PcAccess.local(s.getLocalAddress()), remote)) {
                Log.i(TAG, "computer server: not from the local network: " + remote);
                quietly(s);
                continue;
            }
            if (connections.incrementAndGet() > MAX_CONNECTIONS) {
                connections.decrementAndGet();
                quietly(s);
                continue;
            }
            open.add(s);
            if (closed) quietly(s);  // close() may have missed it
            new Thread(() -> handle(s), "fdex-pc-http").start();
        }
    }

    private void handle(Socket raw) {
        String address = PcAccess.plain(raw.getInetAddress()).getHostAddress();
        Socket s = raw;
        try {
            raw.setTcpNoDelay(true);
            raw.setSoTimeout(HANDSHAKE_TIMEOUT_MS);
            if (firstByte(raw) != TLS_HANDSHAKE) {
                redirect(raw);
                return;
            }
            SSLSocket ssl = (SSLSocket) tls.getSocketFactory().createSocket(raw, address, raw.getPort(), true);
            s = ssl;
            open.add(ssl);
            ssl.setUseClientMode(false);
            ssl.startHandshake();
            http(ssl, address);
        } catch (IOException | RuntimeException e) {
            // A browser that has not accepted the certificate yet hangs up in the handshake.
            if (!closed) Log.i(TAG, "computer " + address + ": " + e);
        } finally {
            quietly(s);
            open.remove(s);
            open.remove(raw);
            quietly(raw);
            connections.decrementAndGet();
        }
    }

    /** Serves requests on one connection until it closes or becomes the page's WebSocket. */
    private void http(Socket s, String address) throws IOException {
        InputStream in = new BufferedInputStream(s.getInputStream(), 16 * 1024);
        OutputStream out = new BufferedOutputStream(s.getOutputStream(), 64 * 1024);
        s.setSoTimeout(IDLE_TIMEOUT_MS);
        while (!closed) {
            PcHttp.Request r = PcHttp.read(in);
            if (r == null) return;
            String host = PcHttp.host(r);
            String length = r.header("content-length");
            if (host == null || r.header("transfer-encoding") != null || (length != null && !"0".equals(length))) {
                error(out, 400, "Bad Request");
                return;
            }
            String path = r.path();
            int q = path.indexOf('?');
            if (q >= 0) path = path.substring(0, q);
            if ("/ws".equals(path)) {
                if (!PcHttp.isUpgrade(r) || !PcHttp.sameOrigin(r)) {
                    error(out, 403, "Forbidden");
                    return;
                }
                out.write(PcHttp.upgrade(r));
                out.flush();
                s.setSoTimeout(PcLink.READ_TIMEOUT_MS);
                hooks.serve(new PcLink(s, in, out, address));
                return;
            }
            boolean head = "HEAD".equals(r.method());
            if (!head && !"GET".equals(r.method())) {
                error(out, 405, "Method Not Allowed");
                return;
            }
            byte[] body = files.get(path);
            if (body == null) {
                error(out, 404, "Not Found");
                return;
            }
            String name = "/".equals(path) ? "index.html" : path;
            Map<String, String> h = PcHttp.pageHeaders(PcHttp.contentType(name), host);
            if (!r.keepAlive()) h.put("Connection", "close");
            byte[] all = PcHttp.response(200, "OK", h, body);
            out.write(all, 0, head ? all.length - body.length : all.length);
            out.flush();
            if (!r.keepAlive()) return;
        }
    }

    private static void error(OutputStream out, int status, String reason) throws IOException {
        Map<String, String> h = new LinkedHashMap<>();
        h.put("Content-Type", "text/plain; charset=utf-8");
        h.put("Connection", "close");
        out.write(PcHttp.response(status, reason, h, (status + " " + reason + "\n").getBytes(StandardCharsets.UTF_8)));
        out.flush();
    }

    /** Plain HTTP: sends the browser on to the same address over HTTPS. */
    private static void redirect(Socket s) throws IOException {
        PcHttp.Request r = PcHttp.read(new BufferedInputStream(s.getInputStream(), 4096));
        OutputStream out = s.getOutputStream();
        String host = r == null ? null : PcHttp.host(r);
        if (host == null) {
            error(out, 400, "Bad Request");
            return;
        }
        Map<String, String> h = new LinkedHashMap<>();
        h.put("Location", "https://" + host + "/");
        h.put("Content-Type", "text/plain; charset=utf-8");
        h.put("Connection", "close");
        out.write(PcHttp.response(301, "Moved Permanently", h, "https only\n".getBytes(StandardCharsets.UTF_8)));
        out.flush();
    }

    /**
     * The connection's first byte, left in place for whoever reads it next (the TLS handshake);
     * -1 if none came in time.
     */
    private static int firstByte(Socket s) throws IOException {
        try (ParcelFileDescriptor pfd = ParcelFileDescriptor.fromSocket(s)) {
            StructPollfd p = new StructPollfd();
            p.fd = pfd.getFileDescriptor();
            p.events = (short) OsConstants.POLLIN;
            if (Os.poll(new StructPollfd[]{p}, HANDSHAKE_TIMEOUT_MS) <= 0) return -1;
            byte[] b = new byte[1];
            int n = Os.recvfrom(pfd.getFileDescriptor(), b, 0, 1, OsConstants.MSG_PEEK, null);
            return n == 1 ? b[0] & 0xFF : -1;
        } catch (ErrnoException e) {
            throw new IOException(e);
        }
    }

    private static void quietly(Socket s) {
        try {
            s.close();
        } catch (IOException ignored) {
            // closed anyway
        }
    }
}
