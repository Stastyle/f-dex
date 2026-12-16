package com.stastyle.fdex;

import android.view.KeyEvent;

import java.util.HashMap;
import java.util.Map;

/**
 * The computer's keys as Android key codes: the browser names each key by where it sits on a US
 * keyboard (KeyboardEvent.code), whatever the computer's language, which is what DeX shortcuts
 * want. Characters are typed separately, as text, so that any language types right. Pure, so it is unit-tested.
 */
final class PcKeys {

    /** Modifier bits the page sends with each key and button. */
    static final int SHIFT = 1;
    static final int CTRL = 2;
    static final int ALT = 4;
    static final int META = 8;

    private static final Map<String, Integer> CODES = new HashMap<>();

    static {
        for (char c = 'A'; c <= 'Z'; c++) CODES.put("Key" + c, KeyEvent.KEYCODE_A + (c - 'A'));
        for (int d = 0; d <= 9; d++) {
            CODES.put("Digit" + d, KeyEvent.KEYCODE_0 + d);
            CODES.put("Numpad" + d, KeyEvent.KEYCODE_NUMPAD_0 + d);
        }
        for (int f = 1; f <= 12; f++) CODES.put("F" + f, KeyEvent.KEYCODE_F1 + f - 1);
        put("Enter", KeyEvent.KEYCODE_ENTER);
        put("NumpadEnter", KeyEvent.KEYCODE_NUMPAD_ENTER);
        put("Escape", KeyEvent.KEYCODE_ESCAPE);
        put("Backspace", KeyEvent.KEYCODE_DEL);
        put("Tab", KeyEvent.KEYCODE_TAB);
        put("Space", KeyEvent.KEYCODE_SPACE);
        put("Delete", KeyEvent.KEYCODE_FORWARD_DEL);
        put("Insert", KeyEvent.KEYCODE_INSERT);
        put("Home", KeyEvent.KEYCODE_MOVE_HOME);
        put("End", KeyEvent.KEYCODE_MOVE_END);
        put("PageUp", KeyEvent.KEYCODE_PAGE_UP);
        put("PageDown", KeyEvent.KEYCODE_PAGE_DOWN);
        put("ArrowUp", KeyEvent.KEYCODE_DPAD_UP);
        put("ArrowDown", KeyEvent.KEYCODE_DPAD_DOWN);
        put("ArrowLeft", KeyEvent.KEYCODE_DPAD_LEFT);
        put("ArrowRight", KeyEvent.KEYCODE_DPAD_RIGHT);
        put("Minus", KeyEvent.KEYCODE_MINUS);
        put("Equal", KeyEvent.KEYCODE_EQUALS);
        put("BracketLeft", KeyEvent.KEYCODE_LEFT_BRACKET);
        put("BracketRight", KeyEvent.KEYCODE_RIGHT_BRACKET);
        put("Backslash", KeyEvent.KEYCODE_BACKSLASH);
        put("IntlBackslash", KeyEvent.KEYCODE_BACKSLASH);
        put("Semicolon", KeyEvent.KEYCODE_SEMICOLON);
        put("Quote", KeyEvent.KEYCODE_APOSTROPHE);
        put("Backquote", KeyEvent.KEYCODE_GRAVE);
        put("Comma", KeyEvent.KEYCODE_COMMA);
        put("Period", KeyEvent.KEYCODE_PERIOD);
        put("Slash", KeyEvent.KEYCODE_SLASH);
        put("ShiftLeft", KeyEvent.KEYCODE_SHIFT_LEFT);
        put("ShiftRight", KeyEvent.KEYCODE_SHIFT_RIGHT);
        put("ControlLeft", KeyEvent.KEYCODE_CTRL_LEFT);
        put("ControlRight", KeyEvent.KEYCODE_CTRL_RIGHT);
        put("AltLeft", KeyEvent.KEYCODE_ALT_LEFT);
        put("AltRight", KeyEvent.KEYCODE_ALT_RIGHT);
        put("MetaLeft", KeyEvent.KEYCODE_META_LEFT);
        put("MetaRight", KeyEvent.KEYCODE_META_RIGHT);
        put("OSLeft", KeyEvent.KEYCODE_META_LEFT);
        put("OSRight", KeyEvent.KEYCODE_META_RIGHT);
        put("CapsLock", KeyEvent.KEYCODE_CAPS_LOCK);
        put("NumLock", KeyEvent.KEYCODE_NUM_LOCK);
        put("ScrollLock", KeyEvent.KEYCODE_SCROLL_LOCK);
        put("PrintScreen", KeyEvent.KEYCODE_SYSRQ);
        put("Pause", KeyEvent.KEYCODE_BREAK);
        put("ContextMenu", KeyEvent.KEYCODE_MENU);
        put("NumpadDivide", KeyEvent.KEYCODE_NUMPAD_DIVIDE);
        put("NumpadMultiply", KeyEvent.KEYCODE_NUMPAD_MULTIPLY);
        put("NumpadSubtract", KeyEvent.KEYCODE_NUMPAD_SUBTRACT);
        put("NumpadAdd", KeyEvent.KEYCODE_NUMPAD_ADD);
        put("NumpadDecimal", KeyEvent.KEYCODE_NUMPAD_DOT);
        put("NumpadComma", KeyEvent.KEYCODE_NUMPAD_COMMA);
        put("NumpadEqual", KeyEvent.KEYCODE_NUMPAD_EQUALS);
        put("AudioVolumeMute", KeyEvent.KEYCODE_VOLUME_MUTE);
        put("AudioVolumeDown", KeyEvent.KEYCODE_VOLUME_DOWN);
        put("AudioVolumeUp", KeyEvent.KEYCODE_VOLUME_UP);
        put("MediaPlayPause", KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE);
        put("MediaStop", KeyEvent.KEYCODE_MEDIA_STOP);
        put("MediaTrackNext", KeyEvent.KEYCODE_MEDIA_NEXT);
        put("MediaTrackPrevious", KeyEvent.KEYCODE_MEDIA_PREVIOUS);
        put("BrowserBack", KeyEvent.KEYCODE_BACK);
        put("BrowserForward", KeyEvent.KEYCODE_FORWARD);
    }

    private PcKeys() {
    }

    private static void put(String code, int keyCode) {
        CODES.put(code, keyCode);
    }

    /** The Android key code of a KeyboardEvent.code; KEYCODE_UNKNOWN for keys DeX has no use for. */
    static int keyCode(String code) {
        Integer k = code == null ? null : CODES.get(code);
        return k != null ? k : KeyEvent.KEYCODE_UNKNOWN;
    }

    /** The page's modifier bits as a KeyEvent / MotionEvent meta state (the left-hand keys). */
    static int metaState(int mods) {
        int m = 0;
        if ((mods & SHIFT) != 0) m |= KeyEvent.META_SHIFT_ON | KeyEvent.META_SHIFT_LEFT_ON;
        if ((mods & CTRL) != 0) m |= KeyEvent.META_CTRL_ON | KeyEvent.META_CTRL_LEFT_ON;
        if ((mods & ALT) != 0) m |= KeyEvent.META_ALT_ON | KeyEvent.META_ALT_LEFT_ON;
        if ((mods & META) != 0) m |= KeyEvent.META_META_ON | KeyEvent.META_META_LEFT_ON;
        return m;
    }

    static boolean isModifier(int keyCode) {
        return keyCode == KeyEvent.KEYCODE_SHIFT_LEFT || keyCode == KeyEvent.KEYCODE_SHIFT_RIGHT
                || keyCode == KeyEvent.KEYCODE_CTRL_LEFT || keyCode == KeyEvent.KEYCODE_CTRL_RIGHT
                || keyCode == KeyEvent.KEYCODE_ALT_LEFT || keyCode == KeyEvent.KEYCODE_ALT_RIGHT
                || keyCode == KeyEvent.KEYCODE_META_LEFT || keyCode == KeyEvent.KEYCODE_META_RIGHT;
    }
}
