package com.stastyle.fdex;

import java.util.ArrayDeque;

/**
 * What waits to go to the computer, in order: messages, and video frames and sound packets as
 * long as the network keeps up. When frames pile up (the Wi-Fi is slower than the picture) a new
 * one is dropped, and every one after it until the next key frame, so the picture jumps to now
 * instead of lagging further and further behind. Sound packets are small and go even then, unless
 * {@link #MAX_SOUND} of them already wait (the network stalled). Messages are never dropped; once
 * the close is queued, the picture and sound still waiting go, so the page hears why at once.
 * Thread-safe; pure, so it is unit-tested.
 */
final class PcQueue {

    /** Sound packets that may wait, 20 ms each: half a second. */
    static final int MAX_SOUND = 25;

    /** One WebSocket message: {@code prefix} then {@code data}, {@code length} bytes of it. */
    record Item(int opcode, byte[] prefix, byte[] data, int length, boolean video, boolean sound) {}

    private final int maxBytes;
    private final int maxFrames;
    private final ArrayDeque<Item> items = new ArrayDeque<>();
    private int frames;
    private long frameBytes;
    private int sounds;
    /** Dropping until a key frame. */
    private boolean dropping;
    private long dropped;
    private boolean closed;
    /** The close is queued: nothing more goes after it. */
    private boolean finishing;

    PcQueue(int maxBytes, int maxFrames) {
        this.maxBytes = maxBytes;
        this.maxFrames = maxFrames;
    }

    synchronized void message(int opcode, byte[] data) {
        if (closed || finishing) return;
        if (opcode == WebSocket.CLOSE) {
            finishing = true;
            items.removeIf(it -> it.video() || it.sound());
            frames = 0;
            frameBytes = 0;
            sounds = 0;
        }
        items.add(new Item(opcode, null, data, data.length, false, false));
        notifyAll();
    }

    /**
     * Queues a frame; false if it was dropped (the queue is full, or a key frame is awaited), and
     * a key frame should be asked for.
     */
    synchronized boolean frame(byte[] prefix, byte[] data, int length, boolean key) {
        if (closed || finishing) return false;
        // One frame always fits, however big: a key frame of a large window must get through.
        boolean full = frames > 0 && (frames >= maxFrames || frameBytes + length > maxBytes);
        if (full || (dropping && !key)) {
            dropping = true;
            dropped++;
            return false;
        }
        dropping = false;
        items.add(new Item(WebSocket.BINARY, prefix, data, length, true, false));
        frames++;
        frameBytes += length;
        notifyAll();
        return true;
    }

    /** Queues a sound packet; false if it was dropped, {@link #MAX_SOUND} waiting already. */
    synchronized boolean sound(byte[] prefix, byte[] data, int length) {
        if (closed || finishing || sounds >= MAX_SOUND) return false;
        items.add(new Item(WebSocket.BINARY, prefix, data, length, false, true));
        sounds++;
        notifyAll();
        return true;
    }

    /** The next item, waiting up to {@code timeoutMs}; null on timeout or once closed. */
    synchronized Item take(long timeoutMs) throws InterruptedException {
        long end = System.nanoTime() + timeoutMs * 1_000_000L;
        while (items.isEmpty() && !closed) {
            long left = (end - System.nanoTime()) / 1_000_000L;
            if (left <= 0) return null;
            wait(left);
        }
        if (closed) return null;
        Item it = items.poll();
        if (it.video()) {
            frames--;
            frameBytes -= it.length();
        } else if (it.sound()) {
            sounds--;
        }
        return it;
    }

    /** Frames dropped so far. */
    synchronized long dropped() {
        return dropped;
    }

    synchronized boolean dropping() {
        return dropping;
    }

    synchronized void close() {
        closed = true;
        items.clear();
        notifyAll();
    }
}
