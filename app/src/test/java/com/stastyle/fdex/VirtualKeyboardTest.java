package com.stastyle.fdex;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import android.view.KeyEvent;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

import org.junit.Test;

public class VirtualKeyboardTest {

    @Test
    public void reportMatchesTheDescriptor() {
        assertEquals(VirtualKeyboard.REPORT_SIZE * 8, VirtualMouseTest.inputBits(VirtualKeyboard.DESCRIPTOR));
    }

    @Test
    public void create2SaysHebrew() {
        byte[] e = Uhid.create2(VirtualKeyboard.NAME, VirtualKeyboard.PHYS, VirtualKeyboard.DESCRIPTOR, VirtualKeyboard.COUNTRY);
        ByteBuffer b = ByteBuffer.wrap(e).order(ByteOrder.LITTLE_ENDIAN);
        assertEquals(VirtualKeyboard.NAME, VirtualMouseTest.cString(e, 4, 128));
        assertEquals(VirtualKeyboard.PHYS, VirtualMouseTest.cString(e, 132, 64));
        assertEquals(11, b.getInt(276));
    }

    @Test
    public void usagesOfTheMainBlock() {
        assertEquals(0x04, VirtualKeyboard.usage(KeyEvent.KEYCODE_A));   // ש in Hebrew
        assertEquals(0x1D, VirtualKeyboard.usage(KeyEvent.KEYCODE_Z));
        assertEquals(0x1E, VirtualKeyboard.usage(KeyEvent.KEYCODE_1));
        assertEquals(0x26, VirtualKeyboard.usage(KeyEvent.KEYCODE_9));
        assertEquals(0x27, VirtualKeyboard.usage(KeyEvent.KEYCODE_0));
        assertEquals(0x2C, VirtualKeyboard.usage(KeyEvent.KEYCODE_SPACE));
        assertEquals(0x36, VirtualKeyboard.usage(KeyEvent.KEYCODE_COMMA));  // ת in Hebrew
        assertEquals(0x38, VirtualKeyboard.usage(KeyEvent.KEYCODE_SLASH));
        assertEquals(0, VirtualKeyboard.usage(KeyEvent.KEYCODE_SHIFT_LEFT));
        assertEquals(0, VirtualKeyboard.usage(KeyEvent.KEYCODE_NUMPAD_1));
    }

    @Test
    public void reportsPressAndReleaseInOrder() {
        byte[] r = VirtualKeyboard.reports(
                new int[]{KeyEvent.KEYCODE_SHIFT_LEFT, KeyEvent.KEYCODE_A, KeyEvent.KEYCODE_A, KeyEvent.KEYCODE_SHIFT_LEFT},
                new boolean[]{true, true, false, false});
        assertArrayEquals(new byte[]{
                0x02, 0, 0, 0, 0, 0, 0, 0,
                0x02, 0, 0x04, 0, 0, 0, 0, 0,
                0x02, 0, 0, 0, 0, 0, 0, 0,
                0, 0, 0, 0, 0, 0, 0, 0}, r);
    }

    @Test
    public void keysHeldTogetherStayInTheirSlots() {
        byte[] r = VirtualKeyboard.reports(
                new int[]{KeyEvent.KEYCODE_ALT_RIGHT, KeyEvent.KEYCODE_E, KeyEvent.KEYCODE_R, KeyEvent.KEYCODE_E,
                        KeyEvent.KEYCODE_R, KeyEvent.KEYCODE_ALT_RIGHT},
                new boolean[]{true, true, true, false, false, false});
        assertArrayEquals(new byte[]{
                0x40, 0, 0, 0, 0, 0, 0, 0,
                0x40, 0, 0x08, 0, 0, 0, 0, 0,
                0x40, 0, 0x08, 0x15, 0, 0, 0, 0,
                0x40, 0, 0x15, 0, 0, 0, 0, 0,
                0x40, 0, 0, 0, 0, 0, 0, 0,
                0, 0, 0, 0, 0, 0, 0, 0}, r);
    }

    @Test
    public void aKeyItLacksTypesNothing() {
        assertNull(VirtualKeyboard.reports(new int[]{KeyEvent.KEYCODE_A, KeyEvent.KEYCODE_NUMPAD_1},
                new boolean[]{true, true}));
    }
}
