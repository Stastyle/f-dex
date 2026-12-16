package com.stastyle.fdex;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;

/**
 * The CastMessage protobuf of the Cast v2 control channel (cast_channel.proto), written by hand
 * so the app needs no protobuf library. Only string payloads are used; binary ones are skipped.
 */
final class CastProto {

    private CastProto() {}

    /** One control message; the payload is a JSON string. */
    static final class Message {
        final String source;
        final String destination;
        final String namespace;
        final String payload;

        Message(String source, String destination, String namespace, String payload) {
            this.source = source;
            this.destination = destination;
            this.namespace = namespace;
            this.payload = payload;
        }
    }

    static byte[] encode(String source, String destination, String namespace, String payload) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(64 + payload.length());
        out.write(1 << 3);  // protocol_version = CASTV2_1_0 (0)
        out.write(0);
        writeString(out, 2, source);
        writeString(out, 3, destination);
        writeString(out, 4, namespace);
        out.write(5 << 3);  // payload_type = STRING (0)
        out.write(0);
        writeString(out, 6, payload);
        return out.toByteArray();
    }

    /** Parses a message; null if it carries a binary payload. */
    static Message decode(byte[] b) {
        int[] pos = {0};
        String source = "", destination = "", namespace = "", payload = null;
        while (pos[0] < b.length) {
            long key = readVarint(b, pos);
            int field = (int) (key >>> 3);
            switch ((int) (key & 7)) {
                case 0:
                    readVarint(b, pos);
                    break;
                case 1:
                    skip(b, pos, 8);
                    break;
                case 5:
                    skip(b, pos, 4);
                    break;
                case 2: {
                    long len = readVarint(b, pos);
                    if (len < 0 || len > b.length - pos[0]) throw new IllegalArgumentException("truncated field " + field);
                    String s = field >= 2 && field <= 6
                            ? new String(b, pos[0], (int) len, StandardCharsets.UTF_8) : null;
                    if (field == 2) source = s;
                    else if (field == 3) destination = s;
                    else if (field == 4) namespace = s;
                    else if (field == 6) payload = s;
                    pos[0] += (int) len;
                    break;
                }
                default:
                    throw new IllegalArgumentException("wire type " + (key & 7));
            }
        }
        return payload == null ? null : new Message(source, destination, namespace, payload);
    }

    private static void writeString(ByteArrayOutputStream out, int field, String s) {
        byte[] b = s.getBytes(StandardCharsets.UTF_8);
        out.write(field << 3 | 2);
        long v = b.length;
        while ((v & ~0x7FL) != 0) {
            out.write((int) (v & 0x7F) | 0x80);
            v >>>= 7;
        }
        out.write((int) v);
        out.write(b, 0, b.length);
    }

    private static long readVarint(byte[] b, int[] pos) {
        long v = 0;
        for (int shift = 0; shift < 64; shift += 7) {
            if (pos[0] >= b.length) throw new IllegalArgumentException("truncated varint");
            int x = b[pos[0]++] & 0xFF;
            v |= (long) (x & 0x7F) << shift;
            if ((x & 0x80) == 0) return v;
        }
        throw new IllegalArgumentException("varint too long");
    }

    private static void skip(byte[] b, int[] pos, int n) {
        if (n > b.length - pos[0]) throw new IllegalArgumentException("truncated");
        pos[0] += n;
    }
}
