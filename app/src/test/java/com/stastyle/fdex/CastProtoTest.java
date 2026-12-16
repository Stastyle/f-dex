package com.stastyle.fdex;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.nio.ByteBuffer;

public class CastProtoTest {

    @Test
    public void roundTrip() {
        String payload = "{\"type\":\"OFFER\",\"name\":\"" + "x".repeat(300) + "\"}";  // length needs a 2-byte varint
        byte[] b = CastProto.encode(CastChannel.SENDER_ID, "web-5", CastChannel.NS_WEBRTC, payload);
        CastProto.Message m = CastProto.decode(b);
        assertEquals(CastChannel.SENDER_ID, m.source);
        assertEquals("web-5", m.destination);
        assertEquals(CastChannel.NS_WEBRTC, m.namespace);
        assertEquals(payload, m.payload);
    }

    @Test
    public void encodesLikeProtobuf() {
        byte[] b = CastProto.encode("s", "d", "n", "p");
        byte[] expected = {0x08, 0, 0x12, 1, 's', 0x1A, 1, 'd', 0x22, 1, 'n', 0x28, 0, 0x32, 1, 'p'};
        assertEquals(ByteBuffer.wrap(expected), ByteBuffer.wrap(b));
    }

    @Test
    public void binaryPayloadIsSkipped() {
        // payload_type BINARY (1) and payload_binary (field 7) instead of a string.
        byte[] b = {0x08, 0, 0x12, 1, 's', 0x1A, 1, 'd', 0x22, 1, 'n', 0x28, 1, 0x3A, 2, 1, 2};
        assertNull(CastProto.decode(b));
    }

    @Test(expected = IllegalArgumentException.class)
    public void truncatedMessageIsRejected() {
        byte[] b = CastProto.encode("s", "d", "n", "payload");
        CastProto.decode(java.util.Arrays.copyOf(b, b.length - 3));
    }

    @Test
    public void cellularInterfacesAreNotScanned() {
        assertTrue(CastDiscovery.skipped("rmnet_data0"));
        assertTrue(CastDiscovery.skipped("lo"));
        assertFalse(CastDiscovery.skipped("swlan0"));
        assertFalse(CastDiscovery.skipped("wlan0"));
    }

    @Test
    public void hexIsLowerCaseTwoDigitsPerByte() {
        assertEquals("00ff0a80", CastController.hex(new byte[]{0, (byte) 0xFF, 0x0A, (byte) 0x80}));
    }

    @Test
    public void spsIsFoundInAnnexBFrames() {
        assertTrue(VideoCapture.hasSps(ByteBuffer.wrap(new byte[]{0, 0, 0, 1, 0x67, 0x42, 0, 0, 1, 0x68})));
        assertFalse(VideoCapture.hasSps(ByteBuffer.wrap(new byte[]{0, 0, 0, 1, 0x65, (byte) 0x88, 0, 0})));
    }
}
