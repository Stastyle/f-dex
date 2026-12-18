package com.stastyle.fdex;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.nio.charset.StandardCharsets;

public class PcLockTest {

    private static final byte[] SALT = "0123456789abcdef".getBytes(StandardCharsets.US_ASCII);

    @Test
    public void codesHaveFourToSixDigits() {
        assertTrue(PcLock.valid("1234"));
        assertTrue(PcLock.valid("123456"));
        assertFalse(PcLock.valid("123"));
        assertFalse(PcLock.valid("1234567"));
        assertFalse(PcLock.valid("12a4"));
        assertFalse(PcLock.valid(" 1234"));
        assertFalse(PcLock.valid(""));
        assertFalse(PcLock.valid(null));
    }

    @Test
    public void onlyTheRightCodeMatches() {
        String sealed = PcLock.seal("2580", SALT);
        assertTrue(PcLock.matches(sealed, "2580"));
        assertTrue(PcLock.matches(sealed, " 2580 "));
        assertFalse(PcLock.matches(sealed, "2581"));
        assertFalse(PcLock.matches(sealed, "25800"));
        assertFalse(PcLock.matches(sealed, ""));
        assertFalse(PcLock.matches(sealed, null));
        assertFalse(PcLock.matches(null, "2580"));
    }

    @Test
    public void theCodeIsNotKeptAndSaltsDiffer() {
        String sealed = PcLock.seal("2580", SALT);
        assertFalse(sealed.contains("2580"));
        assertTrue(sealed.matches("[0-9a-f]{32}:[0-9a-f]{64}"));
        String other = PcLock.seal("2580", "fedcba9876543210".getBytes(StandardCharsets.US_ASCII));
        assertNotEquals(sealed, other);
        assertTrue(PcLock.matches(other, "2580"));
    }

    @Test
    public void aBrokenSealMatchesNothing() {
        assertFalse(PcLock.matches("", "2580"));
        assertFalse(PcLock.matches(":abcd", "2580"));
        assertFalse(PcLock.matches("zz:abcd", "2580"));
        assertFalse(PcLock.matches("abc:abcd", "2580"));
    }

    @Test
    public void theDefaultIsOneOfTheChoices() {
        boolean found = false;
        for (int m : PcLock.MINUTES) found |= m == PcLock.DEFAULT_MINUTES;
        assertTrue(found);
        assertEquals(5, PcLock.MAX_WRONG);
    }
}
