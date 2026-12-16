package com.stastyle.fdex;

import android.system.ErrnoException;

import java.io.InterruptedIOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * A USB mouse made with uhid ({@link Uhid}). Android takes it for a real mouse: DeX draws its
 * pointer above every window, and its clicks land as a real mouse's do. The phone's touchpad
 * sends its reports. Not thread-safe.
 */
final class VirtualMouse {

    static final String NAME = "F-Dex touchpad";
    /** The kernel's phys of the mouse, which Android shows as its location. */
    static final String PHYS = "fdex-touchpad";

    /**
     * Three buttons, a 16-bit relative X and Y, a wheel and a horizontal wheel (AC Pan): one
     * 7-byte report without a report id.
     */
    static final byte[] DESCRIPTOR = Uhid.bytes(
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

    private final Uhid uhid = new Uhid();

    /** Plugs the mouse in. */
    void open() throws ErrnoException, InterruptedIOException {
        uhid.open(NAME, PHYS, DESCRIPTOR, 0);
    }

    /**
     * Sends the buttons held (bit 0 primary, 1 secondary, 2 middle, as MotionEvent's BUTTON_
     * constants), a move in mouse counts, and wheel notches (positive up and right).
     */
    void report(int buttons, int dx, int dy, int wheel, int pan) throws ErrnoException, InterruptedIOException {
        uhid.send(report7(buttons, dx, dy, wheel, pan));
    }

    /** Unplugs the mouse. */
    void close() {
        uhid.close();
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

    private static int clamp(int v, int max) {
        return Math.max(-max, Math.min(max, v));
    }
}
