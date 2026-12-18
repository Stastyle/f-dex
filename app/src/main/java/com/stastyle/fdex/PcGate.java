package com.stastyle.fdex;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Who may connect to DeX on a computer: a one-time 6-digit PIN, new on every start and after every
 * use, that locks the server after {@link #MAX_WRONG} wrong tries; and the tokens a computer the
 * user allowed keeps to come back after a drop without the PIN. Tokens live only as long as this
 * gate, so stopping the server forgets every computer. Thread-safe; pure, so it is unit-tested.
 */
final class PcGate {

    static final int MAX_WRONG = 5;

    enum Result { OK, WRONG, LOCKED }

    private final SecureRandom random;
    private final Map<String, String> tokens = new HashMap<>();  // token -> the computer's address
    private String pin;
    private int wrong;

    PcGate(SecureRandom random) {
        this.random = random;
        pin = newPin();
    }

    synchronized String pin() {
        return pin;
    }

    /** The PIN as shown on the phone: "482 913". */
    synchronized String shownPin() {
        return pin.substring(0, 3) + " " + pin.substring(3);
    }

    synchronized boolean locked() {
        return wrong >= MAX_WRONG;
    }

    /** Tries left before the lock. */
    synchronized int left() {
        return Math.max(0, MAX_WRONG - wrong);
    }

    /**
     * Checks a PIN typed on the computer (spaces and dashes ignored). A right one is spent: the
     * next computer needs the new PIN the phone then shows.
     */
    synchronized Result check(String typed) {
        if (locked()) return Result.LOCKED;
        String digits = typed == null ? "" : typed.replaceAll("[\\s-]", "");
        boolean right = MessageDigest.isEqual(digits.getBytes(StandardCharsets.US_ASCII),
                pin.getBytes(StandardCharsets.US_ASCII));
        if (!right) {
            wrong++;
            return locked() ? Result.LOCKED : Result.WRONG;
        }
        wrong = 0;
        pin = newPin();
        return Result.OK;
    }

    /** A token for {@code address}, given once the user allowed it. */
    synchronized String issue(String address) {
        byte[] b = new byte[24];
        random.nextBytes(b);
        StringBuilder sb = new StringBuilder(48);
        for (byte x : b) sb.append(Character.forDigit((x >> 4) & 0xF, 16)).append(Character.forDigit(x & 0xF, 16));
        String token = sb.toString();
        tokens.put(token, address);
        return token;
    }

    /** True if {@code token} was issued to {@code address}. Not counted as a wrong try. */
    synchronized boolean valid(String token, String address) {
        if (token == null || address == null || locked()) return false;
        for (Map.Entry<String, String> e : tokens.entrySet()) {
            if (MessageDigest.isEqual(e.getKey().getBytes(StandardCharsets.US_ASCII),
                    token.getBytes(StandardCharsets.US_ASCII))) {
                return address.equals(e.getValue());
            }
        }
        return false;
    }

    /** Forgets every token: no computer comes back without a new PIN. */
    synchronized void forgetAll() {
        tokens.clear();
    }

    /** Forgets the tokens of {@code address}: that computer needs a new PIN to come back. */
    synchronized void forget(String address) {
        tokens.values().removeIf(a -> a.equals(address));
    }

    /**
     * Starts over when the server moves to a new port: a new PIN, no wrong tries, every token
     * forgotten. Returns a new token for {@code address} (the computer that follows the server),
     * or null if there is none.
     */
    synchronized String renew(String address) {
        tokens.clear();
        wrong = 0;
        pin = newPin();
        return address == null ? null : issue(address);
    }

    private String newPin() {
        String p;
        do {
            p = String.format(Locale.ROOT, "%06d", random.nextInt(1_000_000));
        } while (p.equals(pin));
        return p;
    }
}
