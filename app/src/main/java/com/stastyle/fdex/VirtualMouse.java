package com.stastyle.fdex;

import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;

import java.io.FileDescriptor;
import java.io.InterruptedIOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;

/**
 * A USB mouse made with the kernel's uhid driver, which the shell user may use (group uhid).
 * Android takes it for a real mouse: DeX draws its pointer above every window, and its clicks land
 * as a real mouse's do. The phone's touchpad sends its reports. Not thread-safe.
 */
final class VirtualMouse {

    static final String NAME = "F-Dex touchpad";
    /** The kernel's phys of the mouse, which Android shows as its location. */
    static final String PHYS = "fdex-touchpad";

    // linux/uhid.h: struct uhid_event is a u32 type and a packed union, in the CPU's (little) endian.
    private static final int UHID_DESTROY = 1;
    private static final int UHID_CREATE2 = 11;
    private static final int UHID_INPUT2 = 12;
    /** uhid_create2_req up to rd_data: name[128] phys[64] uniq[64] rd_size bus vendor product version country. */
    static final int CREATE2_HEADER = 4 + 128 + 64 + 64 + 2 + 2 + 4 * 4;
    private static final int BUS_USB = 0x03;

    /**
     * Three buttons, a 16-bit relative X and Y, a wheel and a horizontal wheel (AC Pan): one
     * 7-byte report without a report id.
     */
    static final byte[] DESCRIPTOR = bytes(
            0x05, 0x01,        // Usage Page (Generic Desktop)
            0x09, 0x02,        // Usage (Mouse)
            0xA1, 0x01,        // Collection (Application)
            0x09, 0x01,        //   Usage (Pointer)
            0xA1, 0x00,        //   Collection (Physical)
            0x05, 0x09,        //     Usage Page (Button)
            0x19, 0x01,        //     Usage Minimum (1)
            0x29, 0x03,        //     Usage Maximum (3)
            0x15, 0x00,        //     Logical Minimum (0)
            0x25, 0x01,        //     Logical Maximum (1)
            0x95, 0x03,        //     Report Count (3)
            0x75, 0x01,        //     Report Size (1)
            0x81, 0x02,        //     Input (Data, Variable, Absolute)
            0x95, 0x01,        //     Report Count (1)
            0x75, 0x05,        //     Report Size (5)
            0x81, 0x03,        //     Input (Constant): padding
            0x05, 0x01,        //     Usage Page (Generic Desktop)
            0x09, 0x30,        //     Usage (X)
            0x09, 0x31,        //     Usage (Y)
            0x16, 0x01, 0x80,  //     Logical Minimum (-32767)
            0x26, 0xFF, 0x7F,  //     Logical Maximum (32767)
            0x75, 0x10,        //     Report Size (16)
            0x95, 0x02,        //     Report Count (2)
            0x81, 0x06,        //     Input (Data, Variable, Relative)
            0x09, 0x38,        //     Usage (Wheel)
            0x15, 0x81,        //     Logical Minimum (-127)
            0x25, 0x7F,        //     Logical Maximum (127)
            0x75, 0x08,        //     Report Size (8)
            0x95, 0x01,        //     Report Count (1)
            0x81, 0x06,        //     Input (Data, Variable, Relative)
            0x05, 0x0C,        //     Usage Page (Consumer)
            0x0A, 0x38, 0x02,  //     Usage (AC Pan)
            0x95, 0x01,        //     Report Count (1)
            0x81, 0x06,        //     Input (Data, Variable, Relative)
            0xC0,              //   End Collection
            0xC0);             // End Collection

    private FileDescriptor fd;

    /** Plugs the mouse in. */
    void open() throws ErrnoException, InterruptedIOException {
        FileDescriptor f = Os.open("/dev/uhid", OsConstants.O_RDWR | OsConstants.O_CLOEXEC, 0);
        try {
            write(f, create2());
        } catch (ErrnoException | InterruptedIOException e) {
            closeQuietly(f);
            throw e;
        }
        fd = f;
    }

    /**
     * Sends the buttons held (bit 0 primary, 1 secondary, 2 middle, as MotionEvent's BUTTON_
     * constants), a move in mouse counts, and wheel notches (positive up and right).
     */
    void report(int buttons, int dx, int dy, int wheel, int pan) throws ErrnoException, InterruptedIOException {
        if (fd != null) write(fd, input2(report7(buttons, dx, dy, wheel, pan)));
    }

    /** Unplugs the mouse (closing the device alone would too). */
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

    static byte[] create2() {
        ByteBuffer b = ByteBuffer.allocate(CREATE2_HEADER + DESCRIPTOR.length).order(ByteOrder.LITTLE_ENDIAN);
        b.putInt(UHID_CREATE2);
        b.put(fixed(NAME, 128));
        b.put(fixed(PHYS, 64));
        b.put(new byte[64]);                      // uniq
        b.putShort((short) DESCRIPTOR.length);    // rd_size
        b.putShort((short) BUS_USB);
        b.putInt(0);                              // vendor
        b.putInt(0);                              // product
        b.putInt(0);                              // version
        b.putInt(0);                              // country
        b.put(DESCRIPTOR);
        return b.array();
    }

    static byte[] report7(int buttons, int dx, int dy, int wheel, int pan) {
        return ByteBuffer.allocate(7).order(ByteOrder.LITTLE_ENDIAN)
                .put((byte) (buttons & 0x07))
                .putShort((short) clamp(dx, 32767))
                .putShort((short) clamp(dy, 32767))
                .put((byte) clamp(wheel, 127))
                .put((byte) clamp(pan, 127))
                .array();
    }

    static byte[] input2(byte[] report) {
        return ByteBuffer.allocate(4 + 2 + report.length).order(ByteOrder.LITTLE_ENDIAN)
                .putInt(UHID_INPUT2)
                .putShort((short) report.length)
                .put(report)
                .array();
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

    private static int clamp(int v, int max) {
        return Math.max(-max, Math.min(max, v));
    }

    private static byte[] fixed(String s, int size) {
        byte[] out = new byte[size];
        byte[] in = s.getBytes(StandardCharsets.US_ASCII);
        System.arraycopy(in, 0, out, 0, Math.min(in.length, size - 1));
        return out;
    }

    private static byte[] bytes(int... v) {
        byte[] out = new byte[v.length];
        for (int i = 0; i < v.length; i++) out[i] = (byte) v[i];
        return out;
    }
}
