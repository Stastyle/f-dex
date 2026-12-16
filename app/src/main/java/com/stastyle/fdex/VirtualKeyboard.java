package com.stastyle.fdex;

import android.system.ErrnoException;
import android.view.KeyEvent;

import java.io.InterruptedIOException;
import java.util.ArrayList;
import java.util.List;

/**
 * A USB keyboard made with uhid ({@link Uhid}), for the characters injected keys cannot type.
 * Injected keys all come from Android's built-in virtual keyboard, which types English only; a
 * real keyboard gets a layout of its language from Android, as the phone keyboard's language
 * picks it or, for this one, its HID country code (Hebrew). So a Hebrew letter typed on the phone
 * is the key that types it in that layout. Not thread-safe.
 */
final class VirtualKeyboard {

    static final String NAME = "F-Dex keyboard";
    /** The kernel's phys of the keyboard, which Android shows as its location. */
    static final String PHYS = "fdex-keyboard";
    /** HID country code: Hebrew. */
    static final int COUNTRY = 11;
    static final int REPORT_SIZE = 8;

    /**
     * A boot keyboard without lights: the 8 modifier keys, a reserved byte and up to 6 keys held,
     * as usages of the Keyboard page; one 8-byte report without a report id.
     */
    static final byte[] DESCRIPTOR = Uhid.bytes(
            0x05, 0x01,        // Usage Page (Generic Desktop)
            0x09, 0x06,        // Usage (Keyboard)
            0xA1, 0x01,        // Collection (Application)
            0x05, 0x07,        //   Usage Page (Keyboard)
            0x19, 0xE0,        //   Usage Minimum (Left Control)
            0x29, 0xE7,        //   Usage Maximum (Right GUI)
            0x15, 0x00,        //   Logical Minimum (0)
            0x25, 0x01,        //   Logical Maximum (1)
            0x75, 0x01,        //   Report Size (1)
            0x95, 0x08,        //   Report Count (8)
            0x81, 0x02,        //   Input (Data, Variable, Absolute): modifiers
            0x75, 0x08,        //   Report Size (8)
            0x95, 0x01,        //   Report Count (1)
            0x81, 0x01,        //   Input (Constant): reserved
            0x75, 0x08,        //   Report Size (8)
            0x95, 0x06,        //   Report Count (6)
            0x15, 0x00,        //   Logical Minimum (0)
            0x25, 0x65,        //   Logical Maximum (101)
            0x19, 0x00,        //   Usage Minimum (0)
            0x29, 0x65,        //   Usage Maximum (101)
            0x81, 0x00,        //   Input (Data, Array): keys held
            0xC0);             // End Collection

    private final Uhid uhid = new Uhid();

    /** Plugs the keyboard in. */
    void open() throws ErrnoException, InterruptedIOException {
        uhid.open(NAME, PHYS, DESCRIPTOR, COUNTRY);
    }

    /** Sends one report, as {@link #reports} makes them. */
    void report(byte[] report) throws ErrnoException, InterruptedIOException {
        uhid.send(report);
    }

    /** Unplugs the keyboard; keys still held are let go. */
    void close() {
        uhid.close();
    }

    /**
     * The reports that press and release keys as Android's KeyEvents for them do, in order:
     * {@code keyCodes[i]} goes down if {@code down[i]}, else up. Null if one has no key here.
     */
    static byte[] reports(int[] keyCodes, boolean[] down) {
        int modifiers = 0;
        List<Integer> held = new ArrayList<>();
        byte[] out = new byte[keyCodes.length * REPORT_SIZE];
        for (int i = 0; i < keyCodes.length; i++) {
            int bit = modifier(keyCodes[i]);
            if (bit != 0) {
                modifiers = down[i] ? modifiers | bit : modifiers & ~bit;
            } else {
                Integer usage = usage(keyCodes[i]);
                if (usage == 0) return null;
                held.remove(usage);
                if (down[i]) {
                    if (held.size() == 6) return null;
                    held.add(usage);
                }
            }
            int at = i * REPORT_SIZE;
            out[at] = (byte) modifiers;
            for (int k = 0; k < held.size(); k++) out[at + 2 + k] = (byte) (int) held.get(k);
        }
        return out;
    }

    /** The modifier bit of a modifier key in the report's first byte; 0 for other keys. */
    static int modifier(int keyCode) {
        switch (keyCode) {
            case KeyEvent.KEYCODE_CTRL_LEFT: return 0x01;
            case KeyEvent.KEYCODE_SHIFT_LEFT: return 0x02;
            case KeyEvent.KEYCODE_ALT_LEFT: return 0x04;
            case KeyEvent.KEYCODE_META_LEFT: return 0x08;
            case KeyEvent.KEYCODE_CTRL_RIGHT: return 0x10;
            case KeyEvent.KEYCODE_SHIFT_RIGHT: return 0x20;
            case KeyEvent.KEYCODE_ALT_RIGHT: return 0x40;  // AltGr
            case KeyEvent.KEYCODE_META_RIGHT: return 0x80;
            default: return 0;
        }
    }

    /** The Keyboard page usage of a key of the main block; 0 for keys it does not have. */
    static int usage(int keyCode) {
        if (keyCode >= KeyEvent.KEYCODE_A && keyCode <= KeyEvent.KEYCODE_Z) return 0x04 + keyCode - KeyEvent.KEYCODE_A;
        if (keyCode >= KeyEvent.KEYCODE_1 && keyCode <= KeyEvent.KEYCODE_9) return 0x1E + keyCode - KeyEvent.KEYCODE_1;
        switch (keyCode) {
            case KeyEvent.KEYCODE_0: return 0x27;
            case KeyEvent.KEYCODE_ENTER: return 0x28;
            case KeyEvent.KEYCODE_TAB: return 0x2B;
            case KeyEvent.KEYCODE_SPACE: return 0x2C;
            case KeyEvent.KEYCODE_MINUS: return 0x2D;
            case KeyEvent.KEYCODE_EQUALS: return 0x2E;
            case KeyEvent.KEYCODE_LEFT_BRACKET: return 0x2F;
            case KeyEvent.KEYCODE_RIGHT_BRACKET: return 0x30;
            case KeyEvent.KEYCODE_BACKSLASH: return 0x31;
            case KeyEvent.KEYCODE_SEMICOLON: return 0x33;
            case KeyEvent.KEYCODE_APOSTROPHE: return 0x34;
            case KeyEvent.KEYCODE_GRAVE: return 0x35;
            case KeyEvent.KEYCODE_COMMA: return 0x36;
            case KeyEvent.KEYCODE_PERIOD: return 0x37;
            case KeyEvent.KEYCODE_SLASH: return 0x38;
            default: return 0;
        }
    }
}
