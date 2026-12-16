package com.stastyle.fdex;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Before;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

public class RtpSenderTest {

    private static final int SSRC = 600_123;
    private static final int RECEIVER_SSRC = 600_124;
    private static final long T0 = 5_000_000_000L;
    private static final long MS = 1_000_000L;

    private final byte[] key = new byte[16];
    private final byte[] ivMask = new byte[16];
    private final List<byte[]> sent = new ArrayList<>();
    private RtpSender sender;

    @Before
    public void setUp() {
        for (int i = 0; i < 16; i++) {
            key[i] = (byte) (i * 7 + 1);
            ivMask[i] = (byte) (0xF0 - i);
        }
        sender = new RtpSender(SSRC, 96, RtpSender.TIMEBASE_VIDEO, key, ivMask, 65_534, T0,
                1_700_000_000_000L, (p, n) -> sent.add(Arrays.copyOf(p, n)));
        sender.setReceiverSsrc(RECEIVER_SSRC);
    }

    private static byte[] frame(int size, int seed) {
        byte[] b = new byte[size];
        for (int i = 0; i < size; i++) b[i] = (byte) (i * 31 + seed);
        return b;
    }

    private List<byte[]> rtpPackets() {
        List<byte[]> rtp = new ArrayList<>();
        for (byte[] p : sent) {
            if ((p[1] & 0xFF) != RtpSender.RTCP_SR) rtp.add(p);
        }
        return rtp;
    }

    @Test
    public void firstFrameIsPrecededByASenderReport() {
        sender.sendFrame(frame(100, 1), 100, true, T0, T0);
        byte[] sr = sent.get(0);
        assertEquals(28, sr.length);
        assertEquals(0x80, sr[0] & 0xFF);
        assertEquals(RtpSender.RTCP_SR, sr[1] & 0xFF);
        assertEquals(6, ByteBuffer.wrap(sr).getShort(2));
        assertEquals(SSRC, ByteBuffer.wrap(sr).getInt(4));
        assertEquals(2, sent.size());
    }

    @Test
    public void keyFrameIsSplitIntoCastPackets() {
        byte[] data = frame(3000, 3);
        assertEquals(0, sender.sendFrame(data, data.length, true, T0, T0));
        List<byte[]> rtp = rtpPackets();
        assertEquals(3, rtp.size());
        int[] sizes = {1400, 1400, 200};
        for (int i = 0; i < 3; i++) {
            ByteBuffer p = ByteBuffer.wrap(rtp.get(i));
            assertEquals(RtpSender.HEADER_SIZE + sizes[i], rtp.get(i).length);
            assertEquals(0x80, p.get(0) & 0xFF);
            assertEquals((i == 2 ? 0x80 : 0) | 96, p.get(1) & 0xFF);
            assertEquals((65_534 + i) & 0xFFFF, p.getShort(2) & 0xFFFF);
            assertEquals(90_000, p.getInt(4));  // one second after RTP time 0
            assertEquals(SSRC, p.getInt(8));
            assertEquals(0xC0, p.get(12) & 0xFF);  // key frame, has reference id
            assertEquals(0, p.get(13));            // frame id
            assertEquals(i, p.getShort(14));       // packet id
            assertEquals(2, p.getShort(16));       // max packet id
            assertEquals(0, p.get(18));            // a key frame references itself
        }
    }

    @Test
    public void deltaFrameReferencesThePreviousFrame() {
        sender.sendFrame(frame(10, 1), 10, true, T0, T0);
        sent.clear();
        assertEquals(1, sender.sendFrame(frame(10, 2), 10, false, T0 + 33 * MS, T0 + 33 * MS));
        ByteBuffer p = ByteBuffer.wrap(sent.get(0));
        assertEquals(0x40, p.get(12) & 0xFF);
        assertEquals(1, p.get(13));
        assertEquals(0, p.get(18));
        assertEquals(90_000 + 2970, p.getInt(4));
    }

    @Test
    public void payloadIsAesCtrWithTheFrameIdNonce() throws Exception {
        byte[] first = frame(10, 9);
        sender.sendFrame(first, first.length, true, T0, T0);
        byte[] data = frame(2000, 5);
        sender.sendFrame(data, data.length, false, T0, T0);
        ByteArrayOutputStream payload = new ByteArrayOutputStream();
        for (byte[] p : rtpPackets()) {
            if (p[13] == 1) payload.write(p, RtpSender.HEADER_SIZE, p.length - RtpSender.HEADER_SIZE);
        }
        byte[] nonce = new byte[16];
        nonce[11] = 1;  // frame id 1, big-endian at bytes 8..11
        for (int i = 0; i < 16; i++) nonce[i] ^= ivMask[i];
        Cipher c = Cipher.getInstance("AES/CTR/NoPadding");
        c.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"), new IvParameterSpec(nonce));
        assertArrayEquals(data, c.doFinal(payload.toByteArray()));
        assertArrayEquals(data, sender.crypt(1, sender.crypt(1, data, data.length), data.length));
    }

    @Test
    public void waitsForAKeyFrameFirst() {
        assertEquals(-1, sender.sendFrame(frame(10, 1), 10, false, T0, T0));
        assertTrue(sent.isEmpty());
        assertEquals(0, sender.sendFrame(frame(10, 1), 10, true, T0, T0));
    }

    @Test
    public void dropsUntilAKeyFrameWhenTooManyAreUnacknowledged() {
        sender.sendFrame(frame(10, 1), 10, true, T0, T0);
        for (int i = 1; i < RtpSender.MAX_UNACKED_FRAMES; i++) {
            assertEquals(i, sender.sendFrame(frame(10, i), 10, false, T0, T0));
        }
        // Frames 0..99 are out and none acknowledged.
        assertEquals(-1, sender.sendFrame(frame(10, 0), 10, false, T0, T0));
        // The receiver catches up, but delta frames still wait for a key frame.
        sender.onFeedback(feedback(RtpSender.MAX_UNACKED_FRAMES - 1), T0);
        assertEquals(-1, sender.sendFrame(frame(10, 0), 10, false, T0, T0));
        assertEquals(RtpSender.MAX_UNACKED_FRAMES, sender.sendFrame(frame(10, 0), 10, true, T0, T0));
    }

    /** Cast feedback body: "CAST", checkpoint, loss count, delay, loss fields (frame, packet, bits). */
    private static ByteBuffer feedback(int checkpoint, int... losses) {
        ByteBuffer b = ByteBuffer.allocate(8 + losses.length / 3 * 4);
        b.putInt(0x43415354).put((byte) checkpoint).put((byte) (losses.length / 3)).putShort((short) 400);
        for (int i = 0; i < losses.length; i += 3) {
            b.put((byte) losses[i]).putShort((short) losses[i + 1]).put((byte) losses[i + 2]);
        }
        b.flip();
        return b;
    }

    @Test
    public void checkpointForgetsAcknowledgedFrames() {
        for (int i = 0; i < 4; i++) sender.sendFrame(frame(10, i), 10, i == 0, T0, T0);
        assertFalse(sender.onFeedback(feedback(1), T0));
        assertEquals(1, sender.checkpoint());
        assertEquals(Arrays.asList(2, 3), sender.keptFrames());
        // An older checkpoint arriving late changes nothing.
        sender.onFeedback(feedback(0), T0);
        assertEquals(1, sender.checkpoint());
    }

    @Test
    public void nackedPacketsAreSentAgain() {
        byte[] data = frame(5000, 2);  // 4 packets
        sender.sendFrame(data, data.length, true, T0, T0);
        List<byte[]> original = rtpPackets();
        sent.clear();
        // Receiver lost packet 1 and (bitmask bit 1) packet 3 of frame 0; checkpoint still -1.
        assertFalse(sender.onFeedback(feedback(0xFF, 0, 1, 0b10), T0 + 30 * MS));
        assertEquals(2, sent.size());
        assertArrayEquals(original.get(1), sent.get(0));
        assertArrayEquals(original.get(3), sent.get(1));
        // Asked again right away: not resent within 20 ms.
        sent.clear();
        sender.onFeedback(feedback(0xFF, 0, 1, 0), T0 + 35 * MS);
        assertTrue(sent.isEmpty());
        // A whole frame.
        sender.onFeedback(feedback(0xFF, 0, RtpSender.ALL_PACKETS, 0), T0 + 100 * MS);
        assertEquals(4, sent.size());
    }

    @Test
    public void lossOfAForgottenFrameAsksForAKeyFrame() {
        for (int i = 0; i < 3; i++) sender.sendFrame(frame(10, i), 10, i == 0, T0, T0);
        // CST2 says frame 2 arrived; then the receiver reports frame 2 lost after all.
        ByteBuffer b = ByteBuffer.allocate(8 + 6 + 1);
        b.putInt(0x43415354).put((byte) 0).put((byte) 0).putShort((short) 400);
        b.putInt(0x43535432).put((byte) 1).put((byte) 1).put((byte) 0b1);
        b.flip();
        sender.onFeedback(b, T0);
        assertEquals(Collections.singletonList(1), sender.keptFrames());
        assertTrue(sender.onFeedback(feedback(0, 2, 0, 0), T0 + 50 * MS));
    }

    @Test
    public void frameIdsExpandFromTheirLowBits() {
        assertEquals(298, RtpSender.expandAtOrBelow(300, 42));
        assertEquals(64, RtpSender.expandAtOrBelow(300, 64));
        assertEquals(-1, RtpSender.expandAtOrBelow(5, 0xFF));
        assertEquals(300, RtpSender.expandAtOrBelow(300, 300 & 0xFF));
        assertEquals(306, RtpSender.expandAbove(300, 50));
        assertEquals(556, RtpSender.expandAbove(300, 300 & 0xFF));
        assertEquals(0, RtpSender.expandAbove(-1, 0));
    }

    @Test
    public void dispatchRoutesFeedbackBySsrc() {
        RtpSender other = new RtpSender(123, 127, RtpSender.TIMEBASE_AUDIO, key, ivMask, 0, T0, 0, (p, n) -> { });
        sender.sendFrame(frame(10, 1), 10, true, T0, T0);
        ByteBuffer b = ByteBuffer.allocate(8 + 12 + 12 + 8);
        // Receiver report with no blocks, then a picture loss for the video stream.
        b.put((byte) 0x80).put((byte) 201).putShort((short) 1).putInt(RECEIVER_SSRC);
        b.put((byte) (0x80 | RtpSender.FMT_PLI)).put((byte) RtpSender.RTCP_PSFB).putShort((short) 2)
                .putInt(RECEIVER_SSRC).putInt(SSRC);
        // Cast feedback for the video stream: checkpoint 0.
        b.put((byte) (0x80 | RtpSender.FMT_CAST)).put((byte) RtpSender.RTCP_PSFB).putShort((short) 4)
                .putInt(RECEIVER_SSRC).putInt(SSRC);
        b.putInt(0x43415354).put((byte) 0).put((byte) 0).putShort((short) 400);
        byte[] packet = b.array();
        List<RtpSender> needKey = RtpSender.dispatch(packet, packet.length, Arrays.asList(other, sender), T0);
        assertEquals(Collections.singletonList(sender), needKey);
        assertEquals(1, sender.statPli);
        assertEquals(0, sender.checkpoint());
        assertEquals(-1, other.checkpoint());
    }

    @Test
    public void receiverLogCountsHowEarlyFramesAreShown() {
        // Frame 1000: ack sent, then shown 30 ms early. Frame 4000: shown 5 ms late.
        ByteBuffer b = ByteBuffer.allocate(12 + 16 + 12);
        b.put((byte) (0x80 | RtpSender.APP_RECEIVER_LOG)).put((byte) RtpSender.RTCP_APP).putShort((short) 9)
                .putInt(RECEIVER_SSRC).putInt(0x43415354);
        b.putInt(1000).putInt(1 << 24 | 777).putShort((short) 0).putShort((short) (11 << 12 | 2))
                .putShort((short) 30).putShort((short) (12 << 12 | 9));
        b.putInt(4000).putInt(777).putShort((short) -5).putShort((short) (12 << 12 | 40));
        byte[] packet = b.array();
        RtpSender.dispatch(packet, packet.length, Collections.singletonList(sender), T0);
        // The receiver repeats frames in its next reports; they count once.
        RtpSender.dispatch(packet, packet.length, Collections.singletonList(sender), T0);
        assertEquals(" shown=2 late=1 early=-5/12/30ms", sender.takeShownStats());
        assertEquals("", sender.takeShownStats());
    }

    @Test
    public void gapStatsSkipPauses() {
        assertEquals("", sender.takeGapStats());
        long[] captures = {0, 33, 66, 104, 1104, 1134};  // a pause from 104 to 1104 ms
        for (long t : captures) sender.sendFrame(frame(50, 1), 50, t == 0, T0 + t * MS, T0 + t * MS);
        assertEquals(" gap=30.0/33.5/38.0ms", sender.takeGapStats());
        assertEquals("", sender.takeGapStats());
    }

    @Test
    public void senderReportCarriesNtpAndRtpTime() {
        ByteBuffer sr = ByteBuffer.wrap(sender.senderReport(T0 + 500 * MS));
        long ntp = sr.getLong(8);
        assertEquals(1_700_000_000L + 2_208_988_800L, ntp >>> 32);
        assertEquals(0.5, (ntp & 0xFFFFFFFFL) / 4294967296.0, 1e-6);
        assertEquals(135_000, sr.getInt(16));  // 1.5 s at 90 kHz
    }
}
