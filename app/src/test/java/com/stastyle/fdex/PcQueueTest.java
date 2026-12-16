package com.stastyle.fdex;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class PcQueueTest {

    private static final byte[] PREFIX = new byte[9];

    @Test
    public void keepsOrder() throws InterruptedException {
        PcQueue q = new PcQueue(1000, 4);
        q.message(WebSocket.TEXT, new byte[]{1});
        assertTrue(q.frame(PREFIX, new byte[10], 10, true));
        q.message(WebSocket.TEXT, new byte[]{2});
        assertEquals(1, q.take(10).data()[0]);
        assertTrue(q.take(10).video());
        assertEquals(2, q.take(10).data()[0]);
        assertNull(q.take(10));
    }

    @Test
    public void dropsUntilAKeyFrameOnceFramesPileUp() throws InterruptedException {
        PcQueue q = new PcQueue(1000, 2);
        assertTrue(q.frame(PREFIX, new byte[10], 10, true));
        assertTrue(q.frame(PREFIX, new byte[10], 10, false));
        assertFalse(q.frame(PREFIX, new byte[10], 10, false));  // two waiting already
        assertTrue(q.dropping());
        q.take(10);
        q.take(10);
        assertFalse(q.frame(PREFIX, new byte[10], 10, false));  // room again, but no key frame yet
        assertTrue(q.frame(PREFIX, new byte[10], 10, true));
        assertFalse(q.dropping());
        assertTrue(q.frame(PREFIX, new byte[10], 10, false));
        assertEquals(2, q.dropped());
    }

    @Test
    public void dropsWhenTooManyBytesWait() {
        PcQueue q = new PcQueue(100, 10);
        assertTrue(q.frame(PREFIX, new byte[80], 80, true));
        assertFalse(q.frame(PREFIX, new byte[30], 30, false));
    }

    @Test
    public void aFrameBiggerThanTheLimitStillGoesAlone() {
        PcQueue q = new PcQueue(100, 10);
        assertTrue(q.frame(PREFIX, new byte[500], 500, true));
        assertFalse(q.frame(PREFIX, new byte[1], 1, false));
    }

    @Test
    public void messagesAreNeverDropped() throws InterruptedException {
        PcQueue q = new PcQueue(10, 1);
        assertTrue(q.frame(PREFIX, new byte[10], 10, true));
        for (int i = 0; i < 50; i++) q.message(WebSocket.TEXT, new byte[]{(byte) i});
        q.take(10);
        for (int i = 0; i < 50; i++) assertEquals(i, q.take(10).data()[0]);
    }

    @Test
    public void soundGoesWhileVideoIsDropped() throws InterruptedException {
        PcQueue q = new PcQueue(100, 1);
        assertTrue(q.frame(PREFIX, new byte[10], 10, true));
        assertFalse(q.frame(PREFIX, new byte[10], 10, false));
        assertTrue(q.sound(PREFIX, new byte[]{7}, 1));
        assertTrue(q.take(10).video());
        PcQueue.Item s = q.take(10);
        assertTrue(s.sound());
        assertFalse(s.video());
        assertEquals(7, s.data()[0]);
        assertTrue(q.dropping());  // sound does not end the wait for a key frame
    }

    @Test
    public void soundIsDroppedOnceTooMuchWaits() throws InterruptedException {
        PcQueue q = new PcQueue(100, 4);
        for (int i = 0; i < PcQueue.MAX_SOUND; i++) assertTrue(q.sound(PREFIX, new byte[1], 1));
        assertFalse(q.sound(PREFIX, new byte[1], 1));
        q.take(10);
        assertTrue(q.sound(PREFIX, new byte[1], 1));
        assertTrue(q.frame(PREFIX, new byte[10], 10, true));  // video counts apart
    }

    @Test
    public void theCloseGoesBeforeWaitingVideoAndSound() throws InterruptedException {
        PcQueue q = new PcQueue(1000, 4);
        assertTrue(q.frame(PREFIX, new byte[10], 10, true));
        assertTrue(q.sound(PREFIX, new byte[1], 1));
        q.message(WebSocket.TEXT, new byte[]{1});
        q.message(WebSocket.CLOSE, new byte[]{2});
        assertFalse(q.frame(PREFIX, new byte[10], 10, true));
        assertFalse(q.sound(PREFIX, new byte[1], 1));
        q.message(WebSocket.TEXT, new byte[]{3});
        assertEquals(1, q.take(10).data()[0]);
        PcQueue.Item close = q.take(10);
        assertEquals(WebSocket.CLOSE, close.opcode());
        assertNull(q.take(10));
    }

    @Test
    public void closingWakesTheSender() throws Exception {
        PcQueue q = new PcQueue(100, 2);
        Thread t = new Thread(() -> {
            try {
                Thread.sleep(50);
            } catch (InterruptedException ignored) {
                // closes anyway
            }
            q.close();
        });
        t.start();
        long start = System.nanoTime();
        assertNull(q.take(5000));
        assertTrue(System.nanoTime() - start < 2_000_000_000L);
        assertFalse(q.frame(PREFIX, new byte[1], 1, true));
        t.join();
    }
}
