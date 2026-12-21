package com.stastyle.fdex;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.security.SecureRandom;

public class PcTransfersTest {

    private static final String HERE = "192.168.1.30";
    private static final Object OWNER = new Object();

    /** A source that knows whether it was closed. */
    private static final class Source extends ByteArrayInputStream {
        boolean closed;

        Source() {
            super(new byte[]{1, 2, 3});
        }

        @Override
        public void close() throws IOException {
            closed = true;
            super.close();
        }
    }

    @Test
    public void aTicketWorksOnceAndOnlyForItsComputer() {
        PcTransfers p = new PcTransfers(new SecureRandom());
        PcTransfers.Ticket t = p.upload(OWNER, HERE, "a.txt", 3, "text/plain", 0);
        assertTrue(PcTransfers.isId(t.id));
        assertNull(p.take(t.id, "192.168.1.31", true, 1));
        assertNull(p.take(t.id, HERE, false, 1));
        assertSame(t, p.take(t.id, HERE, true, 1));
        assertNull(p.take(t.id, HERE, true, 2));
        assertTrue(p.running());
        p.done(t);
        assertFalse(p.running());
        assertEquals(0, p.count());
    }

    @Test
    public void ticketsDifferAndAreNotGuessed() {
        PcTransfers p = new PcTransfers(new SecureRandom());
        PcTransfers.Ticket a = p.upload(OWNER, HERE, "a", 1, "", 0);
        PcTransfers.Ticket b = p.upload(OWNER, HERE, "b", 1, "", 0);
        assertNotEquals(a.id, b.id);
        assertNull(p.take("0123456789abcdef0123456789abcdef", HERE, true, 1));
        assertNull(p.take(null, HERE, true, 1));
    }

    @Test
    public void aTicketNotUsedInTimeIsGoneAndItsSourceClosed() {
        PcTransfers p = new PcTransfers(new SecureRandom());
        PcTransfers.Ticket up = p.upload(OWNER, HERE, "a", 1, "", 0);
        assertNull(p.take(up.id, HERE, true, PcTransfers.UPLOAD_MS));
        Source s = new Source();
        PcTransfers.Ticket down = p.download(OWNER, HERE, "b", 3, "", s, 0);
        assertSame(down, p.take(down.id, HERE, false, PcTransfers.DOWNLOAD_MS - 1));
        p.done(down);
        assertTrue(s.closed);

        Source late = new Source();
        PcTransfers.Ticket old = p.download(OWNER, HERE, "c", 3, "", late, 0);
        assertNull(p.take(old.id, HERE, false, PcTransfers.DOWNLOAD_MS));
        assertTrue(late.closed);
        assertEquals(0, p.count());
    }

    @Test
    public void aLockDropsOnlyWhatHasNotStarted() {
        PcTransfers p = new PcTransfers(new SecureRandom());
        Source going = new Source();
        Source waiting = new Source();
        PcTransfers.Ticket a = p.download(OWNER, HERE, "a", 3, "", going, 0);
        PcTransfers.Ticket b = p.download(OWNER, HERE, "b", 3, "", waiting, 0);
        PcTransfers.Ticket other = p.upload(new Object(), HERE, "c", 1, "", 0);
        assertSame(a, p.take(a.id, HERE, false, 1));

        p.cancel(OWNER, false);
        assertFalse(a.cancelled);
        assertFalse(going.closed);
        assertTrue(b.cancelled);
        assertTrue(waiting.closed);
        assertNull(p.take(b.id, HERE, false, 2));
        assertFalse(other.cancelled);

        p.cancel(OWNER, true);
        assertTrue(a.cancelled);
        assertTrue(going.closed);
        p.cancelAll();
        assertTrue(other.cancelled);
    }

    @Test
    public void namesLoseFoldersAndWhatWindowsRefuses() {
        assertEquals("b.txt", PcTransfers.safeName("../a/b.txt"));
        assertEquals("b.txt", PcTransfers.safeName("C:\\Users\\a\\b.txt"));
        assertEquals("ab.txt", PcTransfers.safeName("a\"*:<>?|b.txt"));
        assertEquals("ab", PcTransfers.safeName("a\u0000\u001fb"));
        assertEquals("ab", PcTransfers.safeName("  ..ab.. "));
        assertEquals("txt.exe", PcTransfers.safeName("\u202etxt.exe"));
        assertEquals("שלום.pdf", PcTransfers.safeName("שלום.pdf"));
        assertEquals("file", PcTransfers.safeName(null));
        assertEquals("file", PcTransfers.safeName(".."));
        assertEquals("file", PcTransfers.safeName("a/"));
    }

    @Test
    public void aLongNameKeepsItsExtension() {
        String name = PcTransfers.safeName("x".repeat(300) + ".jpeg");
        assertEquals(PcTransfers.MAX_NAME, name.length());
        assertTrue(name.endsWith("x.jpeg"));
        // Not half of a character cut off.
        String emoji = PcTransfers.safeName("a" + "\uD83D\uDE00".repeat(100) + ".png");
        assertFalse(Character.isHighSurrogate(emoji.charAt(emoji.length() - 5)));
    }

    @Test
    public void theAttachmentHeaderNamesTheFileInAnyScript() {
        assertEquals("attachment; filename=\"a b.txt\"; filename*=UTF-8''a%20b.txt",
                PcTransfers.attachment("a b.txt"));
        assertEquals("attachment; filename=\"__.pdf\"; filename*=UTF-8''%D7%90%D7%91.pdf",
                PcTransfers.attachment("אב.pdf"));
    }

    @Test
    public void idsAreThirtyTwoLowercaseHexDigits() {
        assertTrue(PcTransfers.isId("0123456789abcdef0123456789abcdef"));
        assertFalse(PcTransfers.isId("0123456789ABCDEF0123456789abcdef"));
        assertFalse(PcTransfers.isId("0123456789abcdef"));
        assertFalse(PcTransfers.isId("../../../../../../../../etc/pass"));
        assertFalse(PcTransfers.isId(null));
    }
}
