package com.stastyle.fdex;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.view.KeyEvent;

import org.junit.Test;

public class PcKeysTest {

    @Test
    public void lettersDigitsAndFunctionKeys() {
        assertEquals(KeyEvent.KEYCODE_A, PcKeys.keyCode("KeyA"));
        assertEquals(KeyEvent.KEYCODE_Z, PcKeys.keyCode("KeyZ"));
        assertEquals(KeyEvent.KEYCODE_0, PcKeys.keyCode("Digit0"));
        assertEquals(KeyEvent.KEYCODE_9, PcKeys.keyCode("Digit9"));
        assertEquals(KeyEvent.KEYCODE_NUMPAD_7, PcKeys.keyCode("Numpad7"));
        assertEquals(KeyEvent.KEYCODE_F1, PcKeys.keyCode("F1"));
        assertEquals(KeyEvent.KEYCODE_F12, PcKeys.keyCode("F12"));
    }

    @Test
    public void editingAndMovingKeys() {
        assertEquals(KeyEvent.KEYCODE_DEL, PcKeys.keyCode("Backspace"));
        assertEquals(KeyEvent.KEYCODE_FORWARD_DEL, PcKeys.keyCode("Delete"));
        assertEquals(KeyEvent.KEYCODE_ENTER, PcKeys.keyCode("Enter"));
        assertEquals(KeyEvent.KEYCODE_NUMPAD_ENTER, PcKeys.keyCode("NumpadEnter"));
        assertEquals(KeyEvent.KEYCODE_ESCAPE, PcKeys.keyCode("Escape"));
        assertEquals(KeyEvent.KEYCODE_MOVE_HOME, PcKeys.keyCode("Home"));
        assertEquals(KeyEvent.KEYCODE_DPAD_LEFT, PcKeys.keyCode("ArrowLeft"));
        assertEquals(KeyEvent.KEYCODE_PAGE_DOWN, PcKeys.keyCode("PageDown"));
        assertEquals(KeyEvent.KEYCODE_GRAVE, PcKeys.keyCode("Backquote"));
        assertEquals(KeyEvent.KEYCODE_APOSTROPHE, PcKeys.keyCode("Quote"));
    }

    @Test
    public void modifiers() {
        assertEquals(KeyEvent.KEYCODE_META_LEFT, PcKeys.keyCode("MetaLeft"));
        assertEquals(KeyEvent.KEYCODE_CTRL_RIGHT, PcKeys.keyCode("ControlRight"));
        assertTrue(PcKeys.isModifier(KeyEvent.KEYCODE_ALT_LEFT));
        assertTrue(PcKeys.isModifier(KeyEvent.KEYCODE_SHIFT_RIGHT));
        assertFalse(PcKeys.isModifier(KeyEvent.KEYCODE_A));
        assertFalse(PcKeys.isModifier(KeyEvent.KEYCODE_CAPS_LOCK));
    }

    @Test
    public void unknownKeys() {
        assertEquals(KeyEvent.KEYCODE_UNKNOWN, PcKeys.keyCode("Lang1"));
        assertEquals(KeyEvent.KEYCODE_UNKNOWN, PcKeys.keyCode(""));
        assertEquals(KeyEvent.KEYCODE_UNKNOWN, PcKeys.keyCode(null));
    }

    @Test
    public void metaState() {
        assertEquals(0, PcKeys.metaState(0));
        assertEquals(KeyEvent.META_SHIFT_ON | KeyEvent.META_SHIFT_LEFT_ON, PcKeys.metaState(PcKeys.SHIFT));
        assertEquals(KeyEvent.META_CTRL_ON | KeyEvent.META_CTRL_LEFT_ON | KeyEvent.META_ALT_ON | KeyEvent.META_ALT_LEFT_ON,
                PcKeys.metaState(PcKeys.CTRL | PcKeys.ALT));
        assertEquals(KeyEvent.META_META_ON | KeyEvent.META_META_LEFT_ON, PcKeys.metaState(PcKeys.META));
    }
}
