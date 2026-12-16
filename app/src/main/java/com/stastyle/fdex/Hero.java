package com.stastyle.fdex;

import java.util.regex.Pattern;

/**
 * What the main screen's top card shows for the states of DeX, casting, DeX on a computer and in the car:
 * one mode, and the action of each of its buttons. Pure, so the mapping is unit-tested.
 */
final class Hero {

    enum Mode {
        /** Nothing running: where should DeX go. */
        IDLE,
        /** DeX is starting on the phone. */
        DEX_STARTING,
        /** DeX is on the phone's own screen. */
        DEX_ON_PHONE,
        /** Casting is connecting to the Chromecast. */
        CONNECTING,
        /** Casting, with DeX on the TV. */
        DEX_ON_TV,
        /** Casting, the TV mirrors the phone. */
        MIRRORING,
        /** The server for a computer runs: the address and the PIN, or why there are none. */
        PC_WAITING,
        /** A computer typed the PIN: allow it? */
        PC_ASKING,
        /** A computer sees and controls DeX. */
        DEX_ON_PC,
        /** Android Auto shows DeX on the car's screen. */
        DEX_ON_CAR,
    }

    enum Action {
        NONE,
        /** DeX on the phone's screen (DexActivity). */
        OPEN_DEX,
        /** Cast to the last Chromecast, or find one. */
        CAST,
        /** Find the Chromecasts and pick one. */
        CHOOSE_TV,
        STOP_DEX,
        TOUCHPAD,
        STOP_CAST,
        /** Start the server for a computer. */
        PC_START,
        PC_ALLOW,
        PC_DENY,
        STOP_PC,
    }

    private Hero() {}

    /**
     * DeX on a computer comes first: the user just started it, and the card has its address and
     * PIN. A computer, a TV and the car cannot show DeX at once; the one started last takes it.
     * {@code where} is where DeX is shown.
     */
    static Mode mode(DexController.State dex, DexController.Where where, CastController.State cast,
                     PcController.State pc, boolean pcAsking) {
        boolean dexOnTv = where == DexController.Where.TV;
        switch (pc) {
            case ON:
                return Mode.DEX_ON_PC;
            case WAITING:
                return pcAsking ? Mode.PC_ASKING : Mode.PC_WAITING;
            default:
                break;
        }
        switch (cast) {
            case CONNECTING:
                return Mode.CONNECTING;
            case ON:
                return dexOnTv ? Mode.DEX_ON_TV : Mode.MIRRORING;
            default:
                break;
        }
        switch (dex) {
            case CONNECTING:
                return Mode.DEX_STARTING;
            case ON:
                return dexOnTv ? Mode.DEX_ON_TV
                        : where == DexController.Where.CAR ? Mode.DEX_ON_CAR : Mode.DEX_ON_PHONE;
            default:
                return Mode.IDLE;
        }
    }

    /** The big filled button. */
    static Action primary(Mode m) {
        switch (m) {
            case IDLE:
                return Action.OPEN_DEX;
            case DEX_ON_PHONE:
                return Action.OPEN_DEX;  // back to the desktop
            case DEX_ON_TV:
                return Action.TOUCHPAD;
            case PC_ASKING:
                return Action.PC_ALLOW;
            default:
                return Action.NONE;
        }
    }

    /** The button under it. */
    static Action secondary(Mode m) {
        switch (m) {
            case IDLE:
                return Action.CAST;
            case DEX_STARTING:
            case DEX_ON_PHONE:
            case DEX_ON_CAR:
                return Action.STOP_DEX;
            case PC_ASKING:
                return Action.PC_DENY;
            case PC_WAITING:
            case DEX_ON_PC:
                return Action.STOP_PC;
            default:
                return Action.STOP_CAST;
        }
    }

    /** The outlined button under that one. */
    static Action third(Mode m) {
        switch (m) {
            case IDLE:
            case DEX_ON_PHONE:  // moves the running desktop to the computer
                return Action.PC_START;
            case PC_ASKING:
                return Action.STOP_PC;
            default:
                return Action.NONE;
        }
    }

    /** The text link at the bottom. */
    static Action link(Mode m) {
        switch (m) {
            case IDLE:
                return Action.CHOOSE_TV;
            case DEX_ON_PHONE:
                return Action.CAST;  // moves the running desktop to the TV
            default:
                return Action.NONE;
        }
    }

    /** The server for a computer runs, with a computer or waiting for one. */
    static boolean pc(Mode m) {
        return m == Mode.PC_WAITING || m == Mode.PC_ASKING || m == Mode.DEX_ON_PC;
    }

    /** The cast that is running or starting; DeX's own state does not count. */
    static boolean casting(Mode m) {
        return m == Mode.CONNECTING || m == Mode.DEX_ON_TV || m == Mode.MIRRORING;
    }

    /**
     * The name to show for a Chromecast, or null if all there is is its address: a name lookup
     * that failed leaves the address as the name (and an older version saved such a name).
     */
    static String deviceName(String name, String host) {
        if (name == null || name.isEmpty() || name.equals(host) || IPV4.matcher(name).matches()) return null;
        return name;
    }

    private static final Pattern IPV4 = Pattern.compile("\\d{1,3}(\\.\\d{1,3}){3}");

    /** {@link Density} level by segment, left to right: Tiny, Small, Normal, Large. */
    static final int[] SEGMENT_LEVELS = {3, 0, 1, 2};

    /** The segment of a {@link Density} level. */
    static int segment(int level) {
        for (int i = 0; i < SEGMENT_LEVELS.length; i++) {
            if (SEGMENT_LEVELS[i] == level) return i;
        }
        return 2;  // Normal
    }
}
