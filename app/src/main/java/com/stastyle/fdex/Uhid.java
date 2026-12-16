package com.stastyle.fdex;

import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;

import java.io.FileDescriptor;
import java.io.InterruptedIOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/**
 * A USB HID device made with the kernel's uhid driver, which the shell user may use (group uhid):
 * Android takes it for a real one. Not thread-safe.
 */
final class Uhid {

    // linux/uhid.h: struct uhid_event is a u32 type and a packed union, in the CPU's (little) endian.
    private static final int UHID_DESTROY = 1;
    private static final int UHID_CREATE2 = 11;
    private static final int UHID_INPUT2 = 12;
    /** uhid_create2_req up to rd_data: name[128] phys[64] uniq[64] rd_size bus vendor product version country. */
    static final int CREATE2_HEADER = 4 + 128 + 64 + 64 + 2 + 2 + 4 * 4;
    private static final int BUS_USB = 0x03;

    private FileDescriptor fd;

    /** Plugs the device in: {@code name} and {@code phys} (its location), its HID descriptor and country code. */
    void open(String name, String phys, byte[] descriptor, int country) throws ErrnoException, InterruptedIOException {
        FileDescriptor f = Os.open("/dev/uhid", OsConstants.O_RDWR | OsConstants.O_CLOEXEC, 0);
        try {
            write(f, create2(name, phys, descriptor, country));
        } catch (ErrnoException | InterruptedIOException e) {
            closeQuietly(f);
            throw e;
        }
        fd = f;
    }

    /** Sends one input report. */
    void send(byte[] report) throws ErrnoException, InterruptedIOException {
        if (fd != null) write(fd, input2(report));
    }

    /** Unplugs the device (closing it alone would too). */
    void close() {
        if (fd == null) return;
        try {
            write(fd, ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(UHID_DESTROY).array());
        } catch (ErrnoException | InterruptedIOException ignored) {
            // closing unplugs it anyway
        }
        closeQuietly(fd);
        fd = null;
    }

    static byte[] create2(String name, String phys, byte[] descriptor, int country) {
        ByteBuffer b = ByteBuffer.allocate(CREATE2_HEADER + descriptor.length).order(ByteOrder.LITTLE_ENDIAN);
        b.putInt(UHID_CREATE2);
        b.put(fixed(name, 128));
        b.put(fixed(phys, 64));
        b.put(new byte[64]);                      // uniq
        b.putShort((short) descriptor.length);    // rd_size
        b.putShort((short) BUS_USB);
        b.putInt(0);                              // vendor
        b.putInt(0);                              // product
        b.putInt(0);                              // version
        b.putInt(country);
        b.put(descriptor);
        return b.array();
    }

    static byte[] input2(byte[] report) {
        return ByteBuffer.allocate(4 + 2 + report.length).order(ByteOrder.LITTLE_ENDIAN)
                .putInt(UHID_INPUT2)
                .putShort((short) report.length)
                .put(report)
                .array();
    }

    /**
     * Android's descriptor of a device made here, known before it is plugged in (EventHub's
     * generateDescriptor: no vendor, product or uniq, so it goes by the name), as long as no other
     * device has the same name.
     */
    static String androidDescriptor(String name) {
        try {
            byte[] sha1 = MessageDigest.getInstance("SHA-1")
                    .digest((":0000:0000:name:" + name).getBytes(StandardCharsets.UTF_8));
            StringBuilder s = new StringBuilder(40);
            for (byte b : sha1) s.append(Character.forDigit((b >> 4) & 0xF, 16)).append(Character.forDigit(b & 0xF, 16));
            return s.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void write(FileDescriptor f, byte[] event) throws ErrnoException, InterruptedIOException {
        Os.write(f, event, 0, event.length);
    }

    private static void closeQuietly(FileDescriptor f) {
        try {
            Os.close(f);
        } catch (ErrnoException ignored) {
            // nothing left to do
        }
    }

    private static byte[] fixed(String s, int size) {
        byte[] out = new byte[size];
        byte[] in = s.getBytes(StandardCharsets.US_ASCII);
        System.arraycopy(in, 0, out, 0, Math.min(in.length, size - 1));
        return out;
    }

    static byte[] bytes(int... v) {
        byte[] out = new byte[v.length];
        for (int i = 0; i < v.length; i++) out[i] = (byte) v[i];
        return out;
    }
}
