package com.stastyle.fdex;

import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

/**
 * The files going between the phone and the computer showing DeX, each by a ticket: an
 * unguessable link the page gets over its WebSocket, for the browser to download a file shared
 * from the phone (GET /f/id) or to upload one dropped on DeX (POST /u/id). A ticket works once,
 * only from the computer it was made for, and only soon after.
 */
final class PcTransfers {

    /** A download not started this soon is dropped (ms). */
    static final long DOWNLOAD_MS = 5 * 60_000;
    /** The page uploads at once once it has the link (ms). */
    static final long UPLOAD_MS = 60_000;
    /** File names are kept this short (characters). */
    static final int MAX_NAME = 120;

    static final class Ticket {
        final String id;
        final boolean upload;
        final Object owner;
        final String address;
        final String name;
        /** In bytes; -1 if unknown (a download only). */
        final long size;
        final String type;
        /** What a download reads from; null for an upload. */
        final InputStream source;
        final long expires;
        volatile boolean cancelled;
        private boolean taken;

        private Ticket(String id, boolean upload, Object owner, String address, String name, long size,
                       String type, InputStream source, long expires) {
            this.id = id;
            this.upload = upload;
            this.owner = owner;
            this.address = address;
            this.name = name;
            this.size = size;
            this.type = type;
            this.source = source;
            this.expires = expires;
        }
    }

    private final SecureRandom random;
    private final Map<String, Ticket> tickets = new HashMap<>();

    PcTransfers(SecureRandom random) {
        this.random = random;
    }

    /** A ticket for the computer at {@code address} to download {@code source}, which it then owns. */
    synchronized Ticket download(Object owner, String address, String name, long size, String type,
                                 InputStream source, long now) {
        return add(new Ticket(newId(), false, owner, address, safeName(name), size, type, source,
                now + DOWNLOAD_MS), now);
    }

    /** A ticket for the computer at {@code address} to upload a file of {@code size} bytes. */
    synchronized Ticket upload(Object owner, String address, String name, long size, String type, long now) {
        return add(new Ticket(newId(), true, owner, address, safeName(name), size, type, null,
                now + UPLOAD_MS), now);
    }

    private Ticket add(Ticket t, long now) {
        sweep(now);
        tickets.put(t.id, t);
        return t;
    }

    /**
     * The ticket {@code id} for its one transfer, if the computer at {@code address} asks for it
     * in time and the right way; null otherwise. It stays until {@link #done}.
     */
    synchronized Ticket take(String id, String address, boolean upload, long now) {
        sweep(now);
        Ticket t = id == null ? null : tickets.get(id);
        if (t == null || t.taken || t.cancelled || t.upload != upload || !t.address.equals(address)) return null;
        t.taken = true;
        return t;
    }

    /** The ticket's transfer ended, done or not; closes what a download read. */
    synchronized void done(Ticket t) {
        tickets.remove(t.id);
        quietly(t.source);
    }

    /** Drops the tickets of {@code owner} not taken yet, and if {@code runningToo} stops the others. */
    void cancel(Object owner, boolean runningToo) {
        List<Ticket> gone = new ArrayList<>();
        synchronized (this) {
            for (Iterator<Ticket> i = tickets.values().iterator(); i.hasNext(); ) {
                Ticket t = i.next();
                if (owner != null && t.owner != owner) continue;
                if (t.taken && !runningToo) continue;
                t.cancelled = true;
                if (!t.taken) i.remove();
                gone.add(t);
            }
        }
        // A running download stops as its source closes; a running upload sees cancelled.
        for (Ticket t : gone) quietly(t.source);
    }

    /** Every ticket, as the server stops. */
    void cancelAll() {
        cancel(null, true);
    }

    synchronized int count() {
        return tickets.size();
    }

    /** True while a file is on its way. */
    synchronized boolean running() {
        for (Ticket t : tickets.values()) {
            if (t.taken) return true;
        }
        return false;
    }

    private void sweep(long now) {
        for (Iterator<Ticket> i = tickets.values().iterator(); i.hasNext(); ) {
            Ticket t = i.next();
            if (t.taken || now < t.expires) continue;
            i.remove();
            quietly(t.source);
        }
    }

    private String newId() {
        byte[] b = new byte[16];
        random.nextBytes(b);
        StringBuilder s = new StringBuilder(32);
        for (byte x : b) s.append(Character.forDigit((x >> 4) & 15, 16)).append(Character.forDigit(x & 15, 16));
        return s.toString();
    }

    /** Whether {@code id} looks like a ticket's (32 lowercase hex digits). */
    static boolean isId(String id) {
        if (id == null || id.length() != 32) return false;
        for (int i = 0; i < 32; i++) {
            char c = id.charAt(i);
            if ((c < '0' || c > '9') && (c < 'a' || c > 'f')) return false;
        }
        return true;
    }

    /**
     * {@code name} fit to save as on the phone or a computer: no folders, nothing Windows or
     * Android refuses, not too long (keeping the extension); "file" if nothing is left.
     */
    static String safeName(String name) {
        if (name == null) return "file";
        int slash = Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\'));
        String s = name.substring(slash + 1);
        StringBuilder b = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c < 0x20 || c == 0x7f || "\"*/:<>?\\|".indexOf(c) >= 0) continue;
            if (Character.getType(c) == Character.FORMAT) continue;  // no invisible direction tricks
            b.append(c);
        }
        s = trim(b.toString());
        if (s.length() > MAX_NAME) {
            int dot = s.lastIndexOf('.');
            String ext = dot > 0 && s.length() - dot <= 16 ? s.substring(dot) : "";
            int keep = MAX_NAME - ext.length();
            if (Character.isHighSurrogate(s.charAt(keep - 1))) keep--;
            s = trim(s.substring(0, keep)) + ext;
        }
        return s.isEmpty() || s.equals(".") || s.equals("..") ? "file" : s;
    }

    private static String trim(String s) {
        int a = 0, z = s.length();
        while (a < z && (s.charAt(a) == ' ' || s.charAt(a) == '.')) a++;
        while (z > a && (s.charAt(z - 1) == ' ' || s.charAt(z - 1) == '.')) z--;
        return s.substring(a, z);
    }

    /** A Content-Disposition that saves as {@code name}, in any script (RFC 6266). */
    static String attachment(String name) {
        StringBuilder ascii = new StringBuilder();
        StringBuilder pct = new StringBuilder();
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            ascii.append(c >= 0x20 && c < 0x7f && c != '"' && c != '\\' ? c : '_');
        }
        for (byte x : name.getBytes(StandardCharsets.UTF_8)) {
            int v = x & 0xff;
            if ((v >= '0' && v <= '9') || (v >= 'a' && v <= 'z') || (v >= 'A' && v <= 'Z')
                    || "!#$&+-.^_`|~".indexOf(v) >= 0) {
                pct.append((char) v);
            } else {
                pct.append('%').append(Character.toUpperCase(Character.forDigit(v >> 4, 16)))
                        .append(Character.toUpperCase(Character.forDigit(v & 15, 16)));
            }
        }
        return "attachment; filename=\"" + ascii + "\"; filename*=UTF-8''" + pct;
    }

    private static void quietly(Closeable c) {
        if (c == null) return;
        try {
            c.close();
        } catch (IOException | RuntimeException ignored) {
            // closed anyway
        }
    }
}
