package com.stastyle.fdex;

import java.util.regex.Pattern;

/**
 * What the main screen shows for the states of DeX, casting, DeX on a computer and in the car:
 * one mode, where it runs, and the action of each of the session's buttons. Pure, so the mapping
 * is unit-tested.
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

    /** The places DeX runs, as the main screen lists them; OTHER is Android Auto. */
    enum Place {
        PHONE,
        TV,
        PC,
        OTHER,
    }

    enum Action {
        NONE,
        /** DeX on the phone's screen (DexActivity). */
        OPEN_DEX,
        /** Cast to the last Chromecast, or find one. */
        CAST,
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

    /** The session's big filled button. */
    static Action primary(Mode m) {
        switch (m) {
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
            case DEX_ON_PHONE:
                return Action.CAST;  // moves the running desktop to the TV
            case PC_ASKING:
                return Action.PC_DENY;
            default:
                return Action.NONE;
        }
    }

    /** The button under that one. */
    static Action third(Mode m) {
        return m == Mode.DEX_ON_PHONE ? Action.PC_START : Action.NONE;  // moves it to the computer
    }

    /** The red button at the bottom: Cancel while it connects, End session once it is connected. */
    static Action end(Mode m) {
        switch (m) {
            case DEX_STARTING:
            case DEX_ON_PHONE:
            case DEX_ON_CAR:
                return Action.STOP_DEX;
            case CONNECTING:
            case DEX_ON_TV:
            case MIRRORING:
                return Action.STOP_CAST;
            case PC_WAITING:
            case PC_ASKING:
            case DEX_ON_PC:
                return Action.STOP_PC;
            default:
                return Action.NONE;
        }
    }

    /** The other end confirmed: DeX shows there. Until then the session is only connecting. */
    static boolean connected(Mode m) {
        switch (m) {
            case DEX_ON_PHONE:
            case DEX_ON_TV:
            case MIRRORING:
            case DEX_ON_PC:
            case DEX_ON_CAR:
                return true;
            default:
                return false;
        }
    }

    /** Where the session runs; null with none. */
    static Place place(Mode m) {
        switch (m) {
            case DEX_STARTING:
            case DEX_ON_PHONE:
                return Place.PHONE;
            case CONNECTING:
            case DEX_ON_TV:
            case MIRRORING:
                return Place.TV;
            case PC_WAITING:
            case PC_ASKING:
            case DEX_ON_PC:
                return Place.PC;
            case DEX_ON_CAR:
                return Place.OTHER;
            default:
                return null;
        }
    }

    /**
     * Whether a failure reason (a controller's {@code lastError()}) ended a session that was
     * connected, so the way back is to reconnect; else it never connected, and it is to try again.
     */
    static boolean disconnected(String reason) {
        if (reason == null) return false;
        return reason.startsWith(CastController.ENDED_BY_TV) || reason.startsWith(CastController.CONNECTION_LOST)
                || reason.startsWith(CastController.DEX_ENDED) || reason.equals(PcController.IDLE);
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
