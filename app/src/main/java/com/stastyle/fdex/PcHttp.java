package com.stastyle.fdex;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Just enough HTTP/1.1 for the computer's page: reading a request's head, writing a response,
 * and the checks a WebSocket upgrade must pass. Pure, so it is unit-tested.
 */
final class PcHttp {

    /** A request head is never longer than this; the page's are a few hundred bytes. */
    static final int MAX_HEAD = 8192;
    /** A Host header the page can come from: an IPv4 or bracketed IPv6 address or a name, and a port. */
    private static final Pattern HOST = Pattern.compile("[A-Za-z0-9.\\-]{1,253}(:\\d{1,5})?|\\[[0-9A-Fa-f:.%]{2,64}](:\\d{1,5})?");

    private PcHttp() {
    }

    /** A request line and its headers, names in lower case. */
    record Request(String method, String path, Map<String, String> headers) {
        String header(String name) {
            return headers.get(name.toLowerCase(Locale.ROOT));
        }

        boolean keepAlive() {
            String c = header("connection");
            return c == null || !c.toLowerCase(Locale.ROOT).contains("close");
        }
    }

    /**
     * Reads the next request's head; null if the connection closed before one began. Requests with
     * a body are not expected (the page only GETs) and are refused by the caller.
     */
    static Request read(InputStream in) throws IOException {
        ByteArrayOutputStream head = new ByteArrayOutputStream(512);
        int state = 0;  // how much of CR LF CR LF has been seen
        while (state < 4) {
            int b = in.read();
            if (b < 0) {
                if (head.size() == 0) return null;
                throw new IOException("connection closed inside a request");
            }
            if (head.size() >= MAX_HEAD) throw new IOException("request head too long");
            head.write(b);
            if (b == '\r' && (state == 0 || state == 2)) {
                state++;
            } else if (b == '\n' && (state == 1 || state == 3)) {
                state++;
            } else if (b == '\n' && state == 0 && head.size() == 1) {
                head.reset();  // a stray line break between requests
            } else {
                state = b == '\r' ? 1 : 0;
            }
        }
        return parse(head.toString(StandardCharsets.ISO_8859_1));
    }

    static Request parse(String head) throws IOException {
        String[] lines = head.split("\r\n");
        String[] first = lines[0].split(" ");
        if (first.length != 3 || !first[2].startsWith("HTTP/1.")) throw new IOException("bad request line");
        Map<String, String> headers = new LinkedHashMap<>();
        for (int i = 1; i < lines.length; i++) {
            if (lines[i].isEmpty()) break;
            int colon = lines[i].indexOf(':');
            if (colon <= 0) throw new IOException("bad header line");
            headers.put(lines[i].substring(0, colon).trim().toLowerCase(Locale.ROOT), lines[i].substring(colon + 1).trim());
        }
        return new Request(first[0], first[1], headers);
    }

    /** True if {@code r} asks to open a WebSocket, as the page's does. */
    static boolean isUpgrade(Request r) {
        String upgrade = r.header("upgrade");
        String connection = r.header("connection");
        return "GET".equals(r.method()) && upgrade != null && "websocket".equalsIgnoreCase(upgrade.trim())
                && connection != null && connection.toLowerCase(Locale.ROOT).contains("upgrade")
                && "13".equals(r.header("sec-websocket-version")) && r.header("sec-websocket-key") != null;
    }

    /** The request's Host if it is a well-formed host and port; null otherwise. */
    static String host(Request r) {
        String host = r.header("host");
        return host != null && HOST.matcher(host).matches() ? host : null;
    }

    /**
     * True if a WebSocket request comes from this server's own page: a browser always sends the
     * page's origin, so a page of another site cannot open a socket to the phone in the user's name.
     */
    static boolean sameOrigin(Request r) {
        String host = host(r);
        String origin = r.header("origin");
        return host != null && origin != null && origin.equalsIgnoreCase("https://" + host);
    }

    /** A whole response; {@code body} may be empty. */
    static byte[] response(int status, String reason, Map<String, String> headers, byte[] body) {
        StringBuilder sb = new StringBuilder(256);
        sb.append("HTTP/1.1 ").append(status).append(' ').append(reason).append("\r\n");
        for (Map.Entry<String, String> h : headers.entrySet()) {
            sb.append(h.getKey()).append(": ").append(h.getValue()).append("\r\n");
        }
        if (body != null) sb.append("Content-Length: ").append(body.length).append("\r\n");
        sb.append("\r\n");
        byte[] head = sb.toString().getBytes(StandardCharsets.ISO_8859_1);
        if (body == null || body.length == 0) return head;
        byte[] all = new byte[head.length + body.length];
        System.arraycopy(head, 0, all, 0, head.length);
        System.arraycopy(body, 0, all, head.length, body.length);
        return all;
    }

    /** The 101 that opens the WebSocket of {@code r}. */
    static byte[] upgrade(Request r) {
        Map<String, String> h = new LinkedHashMap<>();
        h.put("Upgrade", "websocket");
        h.put("Connection", "Upgrade");
        h.put("Sec-WebSocket-Accept", WebSocket.accept(r.header("sec-websocket-key")));
        return response(101, "Switching Protocols", h, null);
    }

    /** Headers for the page's own files: never cached, never framed, only its own scripts and socket. */
    static Map<String, String> pageHeaders(String contentType, String host) {
        Map<String, String> h = new LinkedHashMap<>();
        h.put("Content-Type", contentType);
        h.put("Cache-Control", "no-store");
        h.put("X-Content-Type-Options", "nosniff");
        h.put("X-Frame-Options", "DENY");
        // Not no-referrer: then a POST from the page itself (an upload) says Origin: null.
        h.put("Referrer-Policy", "same-origin");
        h.put("Content-Security-Policy", "default-src 'none'; script-src 'self'; style-src 'self'; img-src 'self' data:; "
                + "connect-src 'self' wss://" + host + "; base-uri 'none'; form-action 'none'; frame-ancestors 'none'");
        return h;
    }

    /** The content type of a file the page serves, by its name. */
    static String contentType(String name) {
        if (name.endsWith(".html")) return "text/html; charset=utf-8";
        if (name.endsWith(".js")) return "text/javascript; charset=utf-8";
        if (name.endsWith(".css")) return "text/css; charset=utf-8";
        if (name.endsWith(".svg")) return "image/svg+xml";
        return "application/octet-stream";
    }
}
