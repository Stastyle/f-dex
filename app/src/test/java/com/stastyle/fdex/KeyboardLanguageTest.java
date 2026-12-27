package com.stastyle.fdex;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class KeyboardLanguageTest {

    @Test
    public void picksTheFirstLanguageThatWritesTheScript() {
        String[] scripts = {"Latn", "Hebr", "Latn"};
        assertEquals(1, KeyboardLanguage.pick(scripts, "Hebr"));
        assertEquals(0, KeyboardLanguage.pick(scripts, "Latn"));
        assertEquals(-1, KeyboardLanguage.pick(scripts, "Cyrl"));
        assertEquals(-1, KeyboardLanguage.pick(new String[0], "Latn"));
    }

    @Test
    public void oldLanguageCodesAreTodays() {
        assertEquals("he", KeyboardLanguage.language("iw"));
        assertEquals("yi", KeyboardLanguage.language("ji"));
        assertEquals("id", KeyboardLanguage.language("in"));
        assertEquals("he", KeyboardLanguage.language("he"));
        assertEquals("en", KeyboardLanguage.language("en"));
    }

    @Test
    public void onlyLettersCount() {
        assertEquals('a', KeyboardLanguage.firstLetter("a"));
        assertEquals('ש', KeyboardLanguage.firstLetter("ש"));
        assertEquals('b', KeyboardLanguage.firstLetter("1 .b"));
        assertEquals(-1, KeyboardLanguage.firstLetter(" "));
        assertEquals(-1, KeyboardLanguage.firstLetter("7,"));
        assertEquals(-1, KeyboardLanguage.firstLetter(""));
        assertEquals(0x1D400, KeyboardLanguage.firstLetter(new String(Character.toChars(0x1D400))));
    }
}
