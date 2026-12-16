package com.stastyle.fdex;

import java.util.regex.Pattern;

/**
 * What the main screen's top card shows for the states of DeX and casting: one mode, and the
 * action of each of its buttons. Pure, so the mapping is unit-tested.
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
    }

    private Hero() {}

    static Mode mode(DexController.State dex, boolean dexOnTv, CastController.State cast) {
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
                return dexOnTv ? Mode.DEX_ON_TV : Mode.DEX_ON_PHONE;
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
                return Action.STOP_DEX;
            default:
                return Action.STOP_CAST;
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
