package com.stastyle.fdex;

import java.nio.ByteBuffer;
import java.security.GeneralSecurityException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.TreeMap;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * The sending side of one Cast Streaming RTP stream (audio or video), after openscreen's
 * cast/streaming sender:
 * <ul>
 * <li>each encoded frame gets the next frame id and is encrypted whole with AES-128-CTR, the
 * nonce being the frame id (big-endian, bytes 8..11) XOR the stream's IV mask;</li>
 * <li>the result is cut into Cast RTP packets (RTP header + 7-byte Cast header);</li>
 * <li>frames stay in a history until the receiver's checkpoint passes them, so NACKed packets
 * can be sent again;</li>
 * <li>RTCP Sender Reports tie RTP time to the sender's clock, which the receiver needs for
 * playout.</li>
 * </ul>
 * Frame times are {@code System.nanoTime()} nanoseconds (the clock of MediaCodec's surface
 * timestamps). All methods are thread-safe.
 */
final class RtpSender {

    /** Where finished packets go (the session's UDP socket). */
    interface Output {
        void send(byte[] packet, int length);
    }

    static final int TIMEBASE_VIDEO = 90_000;
    static final int TIMEBASE_AUDIO = 48_000;
    /** Payload bytes per packet; with the 19-byte header this stays well under 1472. */
    static final int MAX_PAYLOAD = 1400;
    static final int HEADER_SIZE = 12 + 7;
    /** The receiver drops packets of frames this far past its checkpoint; stay below. */
    static final int MAX_UNACKED_FRAMES = 100;
    static final int ALL_PACKETS = 0xFFFF;
    static final int RTCP_SR = 200;
    static final int RTCP_PSFB = 206;
    static final int RTCP_APP = 204;
    /** APP subtype of the receiver's event log. */
    static final int APP_RECEIVER_LOG = 2;
    static final int FMT_PLI = 1;
    static final int FMT_CAST = 15;
    private static final int CAST = 0x43415354;  // "CAST"
    private static final int CST2 = 0x43535432;  // "CST2"
    private static final long RESEND_GAP_NS = 20_000_000L;
    /** Seconds between 1900 (NTP epoch) and 1970. */
    private static final long NTP_EPOCH_OFFSET = 2_208_988_800L;

    final int ssrc;
    final int payloadType;
    final int timebase;
    private volatile int receiverSsrc;
    private final Output output;
    private final SecretKeySpec key;
    private final byte[] ivMask;
    private final Cipher cipher;
    /** RTP time 0; a little in the past so no frame time maps below it. */
    private final long baseNs;
    private final long wallBaseMs;
    private final long monoBaseNs;

    private int sequence;
    private int lastFrameId = -1;
    private int checkpoint = -1;
    private boolean needKeyFrame = true;
    private long packetCount;
    private long octetCount;
    private boolean reported;
    private final TreeMap<Integer, Frame> history = new TreeMap<>();

    // Counters for the periodic log line.
    long statFrames, statDropped, statResent, statNacks, statPli;
    /** The playout delay the receiver last reported, in ms. */
    int statPlayoutDelayMs;
    // From the receiver's event log, since the last stats line: frames shown and how early (ms).
    private int shown, late, earlyMin, earlyMax;
    private long earlySum;
    private boolean anyShown;
    private int lastShownRtp;
    // Time between the captures of consecutive frames sent, since the last stats line, while the
    // picture moves (gaps over GAP_MAX_NS are pauses): uneven gaps show as a jerky picture.
    private static final long GAP_MAX_NS = 100_000_000L;
    private long lastCaptureNs = Long.MIN_VALUE;
    private int gaps;
    private long gapSum, gapMin, gapMax;

    private static final class Frame {
        final byte[][] packets;
        final long[] sentNs;

        Frame(byte[][] packets, long now) {
            this.packets = packets;
            this.sentNs = new long[packets.length];
            Arrays.fill(sentNs, now);
        }
    }

    RtpSender(int ssrc, int payloadType, int timebase, byte[] aesKey, byte[] aesIvMask, int firstSequence,
              long nowNs, long wallNowMs, Output output) {
        this.ssrc = ssrc;
        this.payloadType = payloadType & 0x7F;
        this.timebase = timebase;
        this.output = output;
        this.key = new SecretKeySpec(aesKey, "AES");
        this.ivMask = aesIvMask.clone();
        this.sequence = firstSequence & 0xFFFF;
        this.baseNs = nowNs - 1_000_000_000L;
        this.monoBaseNs = nowNs;
        this.wallBaseMs = wallNowMs;
        try {
            cipher = Cipher.getInstance("AES/CTR/NoPadding");
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    void setReceiverSsrc(int ssrc) {
        receiverSsrc = ssrc;
    }

    int receiverSsrc() {
        return receiverSsrc;
    }

    /** RTP timestamp of a {@code System.nanoTime()} instant. */
    long rtpTime(long ns) {
        return Math.floorDiv(ns - baseNs, 1000L) * timebase / 1_000_000L & 0xFFFFFFFFL;
    }

    /**
     * Encrypts, packetizes and sends one encoded frame. Returns its frame id, or -1 when it was
     * dropped: too many frames unacknowledged, or waiting for a key frame after a drop. Either
     * way the caller should ask its encoder for a key frame when this returns -1.
     */
    synchronized int sendFrame(byte[] data, int length, boolean keyFrame, long captureNs, long nowNs) {
        if (lastFrameId - checkpoint >= MAX_UNACKED_FRAMES) {
            needKeyFrame = true;
            statDropped++;
            return -1;
        }
        if (needKeyFrame && !keyFrame) {
            statDropped++;
            return -1;
        }
        needKeyFrame = false;
        long gap = captureNs - lastCaptureNs;
        if (lastCaptureNs != Long.MIN_VALUE && gap > 0 && gap <= GAP_MAX_NS) {
            gapMin = gaps == 0 ? gap : Math.min(gapMin, gap);
            gapMax = gaps == 0 ? gap : Math.max(gapMax, gap);
            gapSum += gap;
            gaps++;
        }
        lastCaptureNs = captureNs;
        if (!reported) sendReport(nowNs);
        int frameId = ++lastFrameId;
        byte[] encrypted = crypt(frameId, data, length);
        int count = Math.max(1, (length + MAX_PAYLOAD - 1) / MAX_PAYLOAD);
        byte[][] packets = new byte[count][];
        long rtp = rtpTime(captureNs);
        for (int i = 0; i < count; i++) {
            int off = i * MAX_PAYLOAD;
            int chunk = Math.min(MAX_PAYLOAD, length - off);
            ByteBuffer p = ByteBuffer.allocate(HEADER_SIZE + chunk);
            p.put((byte) 0x80);
            p.put((byte) ((i == count - 1 ? 0x80 : 0) | payloadType));
            p.putShort((short) sequence);
            sequence = (sequence + 1) & 0xFFFF;
            p.putInt((int) rtp);
            p.putInt(ssrc);
            p.put((byte) ((keyFrame ? 0x80 : 0) | 0x40));  // key frame, reference frame id present, no extensions
            p.put((byte) frameId);
            p.putShort((short) i);
            p.putShort((short) (count - 1));
            p.put((byte) (keyFrame ? frameId : frameId - 1));
            p.put(encrypted, off, chunk);
            packets[i] = p.array();
            output.send(packets[i], packets[i].length);
            packetCount++;
            octetCount += chunk;
        }
        history.put(frameId, new Frame(packets, nowNs));
        while (history.size() > MAX_UNACKED_FRAMES + 20) history.pollFirstEntry();
        statFrames++;
        return frameId;
    }

    /** AES-128-CTR over the whole frame; the same call decrypts. */
    byte[] crypt(int frameId, byte[] data, int length) {
        byte[] nonce = new byte[16];
        ByteBuffer.wrap(nonce).putInt(8, frameId);
        for (int i = 0; i < 16; i++) nonce[i] ^= ivMask[i];
        try {
            cipher.init(Cipher.ENCRYPT_MODE, key, new IvParameterSpec(nonce));
            return cipher.doFinal(data, 0, length);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Sends an RTCP Sender Report for now; the session calls this every 500 ms. */
    synchronized void sendReport(long nowNs) {
        byte[] sr = senderReport(nowNs);
        output.send(sr, sr.length);
        reported = true;
    }

    synchronized byte[] senderReport(long nowNs) {
        ByteBuffer b = ByteBuffer.allocate(28);
        b.put((byte) 0x80);
        b.put((byte) RTCP_SR);
        b.putShort((short) 6);  // length in 32-bit words, minus one
        b.putInt(ssrc);
        b.putLong(ntp(nowNs));
        b.putInt((int) rtpTime(nowNs));
        b.putInt((int) packetCount);
        b.putInt((int) octetCount);
        return b.array();
    }

    /** NTP time (1900 epoch, 32.32 fixed point) of a monotonic instant, anchored to the wall clock once. */
    long ntp(long ns) {
        long unixNs = wallBaseMs * 1_000_000L + (ns - monoBaseNs);
        long seconds = Math.floorDiv(unixNs, 1_000_000_000L);
        long fraction = Math.floorMod(unixNs, 1_000_000_000L);
        return (seconds + NTP_EPOCH_OFFSET) << 32 | (fraction << 32) / 1_000_000_000L;
    }

    /**
     * The receiver's event log (RTCP APP "CAST", subtype 2, after the name): per frame an RTP
     * timestamp, then events of 4 bytes each. A playout event carries how long before its
     * playout time the frame was ready (negative: late). Frames are repeated in later packets;
     * only newer ones count.
     */
    synchronized void onReceiverLog(ByteBuffer in) {
        while (in.remaining() >= 8) {
            int rtp = in.getInt();
            int events = (in.get() & 0xFF) + 1;
            in.position(in.position() + 3);  // event time base
            for (int i = 0; i < events && in.remaining() >= 4; i++) {
                short delta = in.getShort();
                int type = (in.getShort() & 0xFFFF) >>> 12;
                boolean playout = type == 12 || type == 7 || type == 2;  // unified, old video, old audio
                if (!playout || anyShown && rtp - lastShownRtp <= 0) continue;
                anyShown = true;
                lastShownRtp = rtp;
                earlyMin = shown == 0 ? delta : Math.min(earlyMin, delta);
                earlyMax = shown == 0 ? delta : Math.max(earlyMax, delta);
                shown++;
                if (delta < 0) late++;
                earlySum += delta;
            }
        }
    }

    /** The event log since the last call, for the stats line; empty if the receiver sent none. */
    synchronized String takeShownStats() {
        if (shown == 0) return "";
        String s = " shown=" + shown + " late=" + late + " early=" + earlyMin + "/" + earlySum / shown + "/" + earlyMax + "ms";
        shown = 0;
        late = 0;
        earlySum = 0;
        return s;
    }

    /** Capture gaps since the last call, for the stats line; empty while the picture stood still. */
    synchronized String takeGapStats() {
        if (gaps == 0) return "";
        String s = String.format(Locale.ROOT, " gap=%.1f/%.1f/%.1fms", gapMin / 1e6, gapSum / 1e6 / gaps, gapMax / 1e6);
        gaps = 0;
        gapSum = 0;
        return s;
    }

    /** A picture loss indication: the receiver cannot decode until the next key frame. */
    synchronized void onPictureLoss() {
        statPli++;
    }

    /**
     * Handles Cast feedback (the payload after the two SSRCs of an RTCP PSFB FMT 15 packet):
     * moves the checkpoint, forgets acknowledged frames and resends what the receiver is missing.
     * Returns true when a missing frame is no longer in the history, i.e. a key frame is needed.
     */
    synchronized boolean onFeedback(ByteBuffer in, long nowNs) {
        if (in.remaining() < 8 || in.getInt() != CAST) return false;
        int newCheckpoint = expandAtOrBelow(lastFrameId, in.get() & 0xFF);
        int losses = in.get() & 0xFF;
        statPlayoutDelayMs = in.getShort() & 0xFFFF;
        if (newCheckpoint < checkpoint) return false;  // stale
        checkpoint = newCheckpoint;
        history.headMap(checkpoint, true).clear();
        boolean keyFrameNeeded = false;
        for (int i = 0; i < losses && in.remaining() >= 4; i++) {
            int frameId = expandAbove(checkpoint, in.get() & 0xFF);
            int packetId = in.getShort() & 0xFFFF;
            int bits = in.get() & 0xFF;
            statNacks++;
            Frame f = history.get(frameId);
            if (f == null) {
                if (frameId <= lastFrameId) keyFrameNeeded = true;
                continue;
            }
            if (packetId == ALL_PACKETS) {
                for (int p = 0; p < f.packets.length; p++) resend(f, p, nowNs);
                continue;
            }
            resend(f, packetId, nowNs);
            for (int p = packetId + 1; bits != 0; p++, bits >>>= 1) {
                if ((bits & 1) != 0) resend(f, p, nowNs);
            }
        }
        // Optional "CST2" block: frames after checkpoint + 1 that arrived complete.
        if (in.remaining() >= 6 && in.getInt() == CST2) {
            in.get();  // feedback count
            int octets = in.get() & 0xFF;
            int start = checkpoint + 2;
            for (int i = 0; i < octets && in.hasRemaining(); i++) {
                int bits = in.get() & 0xFF;
                for (int j = 0; j < 8; j++) {
                    if ((bits & 1 << j) != 0) history.remove(start + i * 8 + j);
                }
            }
        }
        return keyFrameNeeded;
    }

    private void resend(Frame f, int packetId, long nowNs) {
        if (packetId < 0 || packetId >= f.packets.length) return;
        if (nowNs - f.sentNs[packetId] < RESEND_GAP_NS) return;
        f.sentNs[packetId] = nowNs;
        output.send(f.packets[packetId], f.packets[packetId].length);
        statResent++;
    }

    synchronized int checkpoint() {
        return checkpoint;
    }

    synchronized int lastFrameId() {
        return lastFrameId;
    }

    synchronized int framesInHistory() {
        return history.size();
    }

    /** The largest frame id at or below {@code max} whose low 8 bits are {@code low}. */
    static int expandAtOrBelow(int max, int low) {
        int id = (max & ~0xFF) | low;
        return id > max ? id - 256 : id;
    }

    /** The smallest frame id above {@code min} whose low 8 bits are {@code low}. */
    static int expandAbove(int min, int low) {
        int id = (min & ~0xFF) | low;
        return id <= min ? id + 256 : id;
    }

    /**
     * Splits an RTCP compound packet from the receiver and hands each part to the sender whose
     * SSRC it names. Returns the senders that need a key frame (picture loss, or a lost frame
     * that is no longer kept).
     */
    static List<RtpSender> dispatch(byte[] packet, int length, Iterable<RtpSender> senders, long nowNs) {
        List<RtpSender> needKey = new ArrayList<>(2);
        ByteBuffer b = ByteBuffer.wrap(packet, 0, length);
        while (b.remaining() >= 4) {
            int start = b.position();
            int first = b.get() & 0xFF;
            int type = b.get() & 0xFF;
            int size = ((b.getShort() & 0xFFFF) + 1) * 4;
            if ((first & 0xC0) != 0x80 || size > length - start) break;
            int end = start + size;
            if (type == RTCP_PSFB && end - b.position() >= 8) {
                int from = b.getInt();
                int to = b.getInt();
                for (RtpSender s : senders) {
                    if (s.ssrc != to || (s.receiverSsrc != 0 && s.receiverSsrc != from)) continue;
                    int fmt = first & 0x1F;
                    if (fmt == FMT_PLI) {
                        s.onPictureLoss();
                        if (!needKey.contains(s)) needKey.add(s);
                    } else if (fmt == FMT_CAST) {
                        ByteBuffer body = ByteBuffer.wrap(packet, b.position(), end - b.position()).slice();
                        if (s.onFeedback(body, nowNs) && !needKey.contains(s)) needKey.add(s);
                    }
                }
            }
            if (type == RTCP_APP && (first & 0x1F) == APP_RECEIVER_LOG && end - b.position() >= 8) {
                int from = b.getInt();
                if (b.getInt() == CAST) {
                    ByteBuffer body = ByteBuffer.wrap(packet, b.position(), end - b.position()).slice();
                    for (RtpSender s : senders) {
                        if (s.receiverSsrc == from) s.onReceiverLog(body.duplicate());
                    }
                }
            }
            b.position(end);
        }
        return needKey;
    }

    /** For tests: frame ids still kept for retransmission. */
    synchronized List<Integer> keptFrames() {
        return new ArrayList<>(history.keySet());
    }
}
