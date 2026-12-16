package com.stastyle.fdex;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.fail;

import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

public class WebSocketTest {

    /** A frame as a browser sends it: masked. */
    private static byte[] masked(boolean fin, int opcode, byte[] payload) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write((fin ? 0x80 : 0) | opcode);
        int n = payload.length;
        if (n < 126) {
            out.write(0x80 | n);
        } else if (n < 65536) {
            out.write(0x80 | 126);
            out.write(n >> 8);
            out.write(n);
        } else {
            out.write(0x80 | 127);
            for (int i = 7; i >= 0; i--) out.write((int) ((long) n >> (8 * i)));
        }
        byte[] mask = {0x37, (byte) 0xFA, 0x21, 0x3D};
        out.write(mask, 0, 4);
        for (int i = 0; i < n; i++) out.write(payload[i] ^ mask[i & 3]);
        return out.toByteArray();
    }

    private static byte[] concat(byte[]... parts) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (byte[] p : parts) out.write(p, 0, p.length);
        return out.toByteArray();
    }

    @Test
    public void acceptKeyMatchesTheRfcExample() {
        assertEquals("s3pPLMBiTxaQ9kYGzzhZRbK+xOo=", WebSocket.accept("dGhlIHNhbXBsZSBub25jZQ=="));
    }

    @Test
    public void readsAMaskedTextFrame() throws IOException {
        byte[] in = masked(true, WebSocket.TEXT, "Hello".getBytes(StandardCharsets.UTF_8));
        WebSocket.Frame f = WebSocket.read(new ByteArrayInputStream(in), 1000);
        assertEquals(WebSocket.TEXT, f.opcode());
        assertEquals("Hello", f.text());
    }

    @Test
    public void readsHebrewText() throws IOException {
        String json = "{\"t\":\"text\",\"s\":\"שלום\"}";
        byte[] in = masked(true, WebSocket.TEXT, json.getBytes(StandardCharsets.UTF_8));
        assertEquals(json, WebSocket.read(new ByteArrayInputStream(in), 1000).text());
    }

    @Test
    public void readsExtendedLengths() throws IOException {
        byte[] mid = new byte[300], big = new byte[70_000];
        for (int i = 0; i < big.length; i++) big[i] = (byte) i;
        ByteArrayInputStream in = new ByteArrayInputStream(concat(masked(true, WebSocket.BINARY, mid),
                masked(true, WebSocket.BINARY, big)));
        assertEquals(300, WebSocket.read(in, 100_000).payload().length);
        assertArrayEquals(big, WebSocket.read(in, 100_000).payload());
    }

    @Test
    public void joinsFragments() throws IOException {
        ByteArrayInputStream in = new ByteArrayInputStream(concat(
                masked(false, WebSocket.TEXT, "Hel".getBytes(StandardCharsets.UTF_8)),
                masked(true, 0, "lo".getBytes(StandardCharsets.UTF_8))));
        assertEquals("Hello", WebSocket.read(in, 1000).text());
    }

    @Test
    public void aControlFrameBetweenFragmentsComesBackAtOnce() throws IOException {
        ByteArrayInputStream in = new ByteArrayInputStream(concat(
                masked(false, WebSocket.TEXT, "Hel".getBytes(StandardCharsets.UTF_8)),
                masked(true, WebSocket.PING, new byte[]{1, 2})));
        WebSocket.Frame ping = WebSocket.read(in, 1000);
        assertEquals(WebSocket.PING, ping.opcode());
        assertArrayEquals(new byte[]{1, 2}, ping.payload());
    }

    @Test
    public void refusesBadFrames() {
        expectFailure(new byte[]{(byte) 0x81, 0x02, 'h', 'i'}, 1000);  // unmasked
        expectFailure(masked(true, WebSocket.BINARY, new byte[2000]), 1000);  // too long
        expectFailure(masked(true, 0x3, new byte[1]), 1000);  // unknown opcode
        expectFailure(masked(true, 0, new byte[1]), 1000);  // continuation of nothing
        expectFailure(masked(false, WebSocket.PING, new byte[1]), 1000);  // fragmented control
        expectFailure(new byte[]{(byte) 0xC1, (byte) 0x80, 0, 0, 0, 0}, 1000);  // reserved bit
    }

    private static void expectFailure(byte[] bytes, int max) {
        try {
            WebSocket.read(new ByteArrayInputStream(bytes), max);
            fail("read should have failed");
        } catch (IOException expected) {
            // as it should
        }
    }

    @Test
    public void writesHeadersOfEveryLength() throws IOException {
        assertArrayEquals(new byte[]{(byte) 0x82, 5}, WebSocket.header(WebSocket.BINARY, 5));
        assertArrayEquals(new byte[]{(byte) 0x81, 126, 0x01, 0x00}, WebSocket.header(WebSocket.TEXT, 256));
        byte[] h = WebSocket.header(WebSocket.BINARY, 70_000);
        assertEquals(10, h.length);
        assertEquals(127, h[1]);
        assertEquals(70_000, ((h[7] & 0xFF) << 16) | ((h[8] & 0xFF) << 8) | (h[9] & 0xFF));

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        WebSocket.write(out, WebSocket.BINARY, new byte[]{9}, new byte[]{1, 2, 3, 4}, 3);
        assertArrayEquals(new byte[]{(byte) 0x82, 4, 9, 1, 2, 3}, out.toByteArray());
    }

    @Test
    public void closePayloadHasTheCodeFirst() {
        assertArrayEquals(new byte[]{0x03, (byte) 0xE8, 'b', 'y', 'e'}, WebSocket.closePayload(1000, "bye"));
    }
}
