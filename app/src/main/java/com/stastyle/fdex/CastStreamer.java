package com.stastyle.fdex;

import android.util.Log;

import java.io.Closeable;
import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetSocketAddress;
import java.net.SocketException;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * The UDP side of a cast session: one socket carries every stream's RTP and RTCP to the
 * receiver's port, Sender Reports go out every 500 ms, and the receiver's RTCP comes back on
 * the same socket.
 */
final class CastStreamer implements Closeable {

    private static final String TAG = FdexDisplayService.TAG;
    private static final long REPORT_MS = 500;
    private static final long STATS_MS = 10_000;

    private final DatagramSocket socket;
    private final InetSocketAddress receiver;
    private final List<RtpSender> senders = new CopyOnWriteArrayList<>();
    private final ScheduledExecutorService timer =
            Executors.newSingleThreadScheduledExecutor(r -> new Thread(r, "fdex-cast-rtcp-out"));
    private final Consumer<RtpSender> keyFrameNeeded;
    private volatile boolean closed;
    private volatile long lastFeedbackNs;

    CastStreamer(String host, int port, Consumer<RtpSender> keyFrameNeeded) throws SocketException {
        this.socket = new DatagramSocket();
        this.receiver = new InetSocketAddress(host, port);
        this.keyFrameNeeded = keyFrameNeeded;
        socket.setSendBufferSize(1 << 20);
        socket.setReceiveBufferSize(1 << 18);
    }

    /** Sends packets through this socket; used as the senders' output. */
    void send(byte[] packet, int length) {
        if (closed) return;
        try {
            socket.send(new DatagramPacket(packet, length, receiver));
        } catch (IOException e) {
            if (!closed) Log.w(TAG, "udp send: " + e);
        }
    }

    void add(RtpSender sender) {
        senders.add(sender);
    }

    void start() {
        new Thread(this::readLoop, "fdex-cast-rtcp-in").start();
        timer.scheduleWithFixedDelay(() -> {
            long now = System.nanoTime();
            for (RtpSender s : senders) s.sendReport(now);
        }, REPORT_MS, REPORT_MS, TimeUnit.MILLISECONDS);
        timer.scheduleWithFixedDelay(this::logStats, STATS_MS, STATS_MS, TimeUnit.MILLISECONDS);
    }

    /** Nanotime of the last RTCP packet from the receiver; 0 if none yet. */
    long lastFeedbackNs() {
        return lastFeedbackNs;
    }

    private void readLoop() {
        byte[] buf = new byte[2048];
        DatagramPacket p = new DatagramPacket(buf, buf.length);
        while (!closed) {
            try {
                p.setLength(buf.length);
                socket.receive(p);
                long now = System.nanoTime();
                lastFeedbackNs = now;
                for (RtpSender s : RtpSender.dispatch(buf, p.getLength(), senders, now)) {
                    keyFrameNeeded.accept(s);
                }
            } catch (IOException e) {
                if (!closed) Log.w(TAG, "udp receive: " + e);
                return;
            } catch (RuntimeException e) {
                Log.w(TAG, "bad rtcp packet: " + e);
            }
        }
    }

    private void logStats() {
        for (RtpSender s : senders) {
            Log.i(TAG, "cast stream ssrc=" + s.ssrc + " frames=" + s.statFrames + " dropped=" + s.statDropped
                    + " nacks=" + s.statNacks + " resent=" + s.statResent + " pli=" + s.statPli
                    + " delay=" + s.statPlayoutDelayMs + "ms"
                    + " last=" + s.lastFrameId() + " checkpoint=" + s.checkpoint() + " kept=" + s.framesInHistory()
                    + s.takeGapStats() + s.takeShownStats());
        }
    }

    @Override
    public void close() {
        closed = true;
        timer.shutdownNow();
        socket.close();
    }
}
