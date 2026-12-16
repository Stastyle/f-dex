package com.stastyle.fdex;

import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;

/**
 * The WebSocket protocol (RFC 6455), server side, as much as the computer's page needs: the
 * handshake's accept key, reading the browser's masked frames, and writing unmasked ones.
 * Pure, so it is unit-tested.
 */
final class WebSocket {

    static final int TEXT = 0x1;
    static final int BINARY = 0x2;
    static final int CLOSE = 0x8;
    static final int PING = 0x9;
    static final int PONG = 0xA;
    private static final int CONTINUATION = 0x0;
    private static final String GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11";

    private WebSocket() {
    }

    /** A whole message (fragments joined), or a control frame. */
    record Frame(int opcode, byte[] payload) {
        String text() {
            return new String(payload, StandardCharsets.UTF_8);
        }
    }

    /** The Sec-WebSocket-Accept value for a client's Sec-WebSocket-Key. */
    static String accept(String key) {
        try {
            MessageDigest sha1 = MessageDigest.getInstance("SHA-1");
            byte[] digest = sha1.digest((key.trim() + GUID).getBytes(StandardCharsets.US_ASCII));
            return Base64.getEncoder().encodeToString(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * Reads the next message from a browser, joining fragments; control frames come back as they
     * arrive, even between fragments. Frames must be masked, as browsers always send them, and no
     * message may be longer than {@code max} bytes.
     */
    static Frame read(InputStream in, int max) throws IOException {
        int opcode = -1;
        byte[] message = null;
        while (true) {
            int b0 = readByte(in);
            int b1 = readByte(in);
            boolean fin = (b0 & 0x80) != 0;
            int op = b0 & 0x0F;
            if ((b0 & 0x70) != 0) throw new IOException("reserved bits set");
            if ((b1 & 0x80) == 0) throw new IOException("unmasked frame from the client");
            long len = b1 & 0x7F;
            if (len == 126) {
                len = (long) readByte(in) << 8 | readByte(in);
            } else if (len == 127) {
                len = 0;
                for (int i = 0; i < 8; i++) len = len << 8 | readByte(in);
            }
            boolean control = (op & 0x8) != 0;
            if (control && (len > 125 || !fin)) throw new IOException("bad control frame");
            int have = message == null ? 0 : message.length;
            if (len < 0 || have + len > max) throw new IOException("message too long: " + (have + len));
            byte[] mask = new byte[4];
            readFully(in, mask);
            byte[] payload = new byte[(int) len];
            readFully(in, payload);
            for (int i = 0; i < payload.length; i++) payload[i] ^= mask[i & 3];
            if (control) return new Frame(op, payload);
            if (op == CONTINUATION) {
                if (message == null) throw new IOException("continuation without a message");
                byte[] joined = new byte[message.length + payload.length];
                System.arraycopy(message, 0, joined, 0, message.length);
                System.arraycopy(payload, 0, joined, message.length, payload.length);
                message = joined;
            } else {
                if (message != null) throw new IOException("new message inside a fragmented one");
                if (op != TEXT && op != BINARY) throw new IOException("unknown opcode " + op);
                opcode = op;
                message = payload;
            }
            if (fin) return new Frame(opcode, message);
        }
    }

    /** The header of an unmasked frame of {@code length} bytes, as the server sends them. */
    static byte[] header(int opcode, int length) {
        byte b0 = (byte) (0x80 | opcode);
        if (length < 126) return new byte[]{b0, (byte) length};
        if (length < 65536) return new byte[]{b0, 126, (byte) (length >> 8), (byte) length};
        byte[] h = new byte[10];
        h[0] = b0;
        h[1] = 127;
        for (int i = 0; i < 8; i++) h[9 - i] = (byte) ((long) length >> (8 * i));
        return h;
    }

    /** Writes one unmasked frame: {@code prefix} then {@code payload} as its data. */
    static void write(OutputStream out, int opcode, byte[] prefix, byte[] payload, int length) throws IOException {
        int p = prefix == null ? 0 : prefix.length;
        out.write(header(opcode, p + length));
        if (p > 0) out.write(prefix);
        out.write(payload, 0, length);
    }

    static void write(OutputStream out, int opcode, byte[] payload) throws IOException {
        write(out, opcode, null, payload, payload.length);
    }

    /** A close frame's payload: the status code, then the reason. */
    static byte[] closePayload(int code, String reason) {
        byte[] r = reason.getBytes(StandardCharsets.UTF_8);
        byte[] p = new byte[2 + Math.min(r.length, 120)];
        p[0] = (byte) (code >> 8);
        p[1] = (byte) code;
        System.arraycopy(r, 0, p, 2, p.length - 2);
        return p;
    }

    private static int readByte(InputStream in) throws IOException {
        int b = in.read();
        if (b < 0) throw new EOFException();
        return b;
    }

    private static void readFully(InputStream in, byte[] b) throws IOException {
        int off = 0;
        while (off < b.length) {
            int n = in.read(b, off, b.length - off);
            if (n < 0) throw new EOFException();
            off += n;
        }
    }
}
