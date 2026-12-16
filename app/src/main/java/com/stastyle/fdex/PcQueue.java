package com.stastyle.fdex;

import java.util.ArrayDeque;

/**
 * What waits to go to the computer, in order: messages, and video frames as long as the network
 * keeps up. When frames pile up (the Wi-Fi is slower than the picture) a new one is dropped, and
 * every one after it until the next key frame, so the picture jumps to now instead of lagging
 * further and further behind. Messages are never dropped. Thread-safe; pure, so it is unit-tested.
 */
final class PcQueue {

    /** One WebSocket message: {@code prefix} then {@code data}, {@code length} bytes of it. */
    record Item(int opcode, byte[] prefix, byte[] data, int length, boolean video) {}

    private final int maxBytes;
    private final int maxFrames;
    private final ArrayDeque<Item> items = new ArrayDeque<>();
    private int frames;
    private long frameBytes;
    /** Dropping until a key frame. */
    private boolean dropping;
    private long dropped;
    private boolean closed;

    PcQueue(int maxBytes, int maxFrames) {
        this.maxBytes = maxBytes;
        this.maxFrames = maxFrames;
    }

    synchronized void message(int opcode, byte[] data) {
        if (closed) return;
        items.add(new Item(opcode, null, data, data.length, false));
        notifyAll();
    }

    /**
     * Queues a frame; false if it was dropped (the queue is full, or a key frame is awaited), and
     * a key frame should be asked for.
     */
    synchronized boolean frame(byte[] prefix, byte[] data, int length, boolean key) {
        if (closed) return false;
        // One frame always fits, however big: a key frame of a large window must get through.
        boolean full = frames > 0 && (frames >= maxFrames || frameBytes + length > maxBytes);
        if (full || (dropping && !key)) {
            dropping = true;
            dropped++;
            return false;
        }
        dropping = false;
        items.add(new Item(WebSocket.BINARY, prefix, data, length, true));
        frames++;
        frameBytes += length;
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
