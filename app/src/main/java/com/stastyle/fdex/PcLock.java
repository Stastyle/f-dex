package com.stastyle.fdex;

import android.content.Context;
import android.content.SharedPreferences;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;

/**
 * The lock code of DeX on a computer: 4 to 6 digits the user sets on the phone. Once the computer
 * has been left alone for a while (see {@link #minutes}), its browser hides DeX and asks for the
 * code; DeX goes on running meanwhile. {@link #MAX_WRONG} wrong codes end DeX on that computer,
 * and it needs a new PIN and the user's Allow to come back. Only a salted hash of the code is kept.
 */
final class PcLock {

    static final int MIN_DIGITS = 4;
    static final int MAX_DIGITS = 6;
    static final int MAX_WRONG = 5;
    /** The choices for "Lock after", in minutes with no mouse or keyboard. */
    static final int[] MINUTES = {1, 2, 5, 10, 15, 30};
    static final int DEFAULT_MINUTES = 5;
    private static final String KEY_CODE = "pc_lock_code";
    private static final String KEY_MINUTES = "pc_lock_minutes";

    private PcLock() {
    }

    /** True for 4 to 6 digits. */
    static boolean valid(String code) {
        return code != null && code.matches("\\d{" + MIN_DIGITS + "," + MAX_DIGITS + "}");
    }

    /** What is kept of {@code code}: "salt:hash", both hex. */
    static String seal(String code, byte[] salt) {
        return hex(salt) + ":" + hex(hash(salt, code));
    }

    /** True if {@code typed} is the code {@code sealed} was made from. */
    static boolean matches(String sealed, String typed) {
        if (sealed == null || typed == null) return false;
        int colon = sealed.indexOf(':');
        if (colon <= 0) return false;
        byte[] salt = unhex(sealed.substring(0, colon));
        byte[] want = unhex(sealed.substring(colon + 1));
        if (salt == null || want == null) return false;
        return MessageDigest.isEqual(want, hash(salt, typed.trim()));
    }

    // ---- the setting ----

    private static SharedPreferences prefs(Context c) {
        return CastController.prefs(c);
    }

    /** The sealed code; null when there is none (the lock is off). */
    static String sealed(Context c) {
        return prefs(c).getString(KEY_CODE, null);
    }

    static boolean isSet(Context c) {
        return sealed(c) != null;
    }

    /** Sets the code; null turns the lock off. */
    static void setCode(Context c, String code) {
        SharedPreferences.Editor e = prefs(c).edit();
        if (code == null) {
            e.remove(KEY_CODE);
        } else {
            byte[] salt = new byte[16];
            new SecureRandom().nextBytes(salt);
            e.putString(KEY_CODE, seal(code, salt));
        }
        e.apply();
    }

    /** Minutes with no mouse or keyboard before the computer asks for the code. */
    static int minutes(Context c) {
        return prefs(c).getInt(KEY_MINUTES, DEFAULT_MINUTES);
    }

    static void setMinutes(Context c, int minutes) {
        prefs(c).edit().putInt(KEY_MINUTES, minutes).apply();
    }

    /** How long a computer may be left alone before it locks; 0 when the lock is off. */
    static long idleMs(Context c) {
        return isSet(c) ? minutes(c) * 60_000L : 0;
    }

    // ---- bytes ----

    private static byte[] hash(byte[] salt, String code) {
        try {
            MessageDigest d = MessageDigest.getInstance("SHA-256");
            d.update(salt);
            d.update(code.getBytes(StandardCharsets.US_ASCII));
            return d.digest();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String hex(byte[] b) {
        StringBuilder sb = new StringBuilder(b.length * 2);
        for (byte x : b) sb.append(Character.forDigit((x >> 4) & 0xF, 16)).append(Character.forDigit(x & 0xF, 16));
        return sb.toString();
    }

    private static byte[] unhex(String s) {
        if (s.length() % 2 != 0) return null;
        byte[] b = new byte[s.length() / 2];
        for (int i = 0; i < b.length; i++) {
            int hi = Character.digit(s.charAt(2 * i), 16), lo = Character.digit(s.charAt(2 * i + 1), 16);
            if (hi < 0 || lo < 0) return null;
            b[i] = (byte) (hi << 4 | lo);
        }
        return b;
    }
}
