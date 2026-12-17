package com.stastyle.fdex;

/**
 * What Samsung's DeX launcher (One UI's HoneySpace) logs about its desktop, the DexSpace.
 *
 * <p>A new density restarts the launcher, and every other restart it drops the desktop: it logs
 * destroySpace for the DexSpace and makes none, so only the wallpaper shows, with no icons or
 * widgets, until the next restart makes it again with createSpace.
 */
final class DexDesktop {

    /** The log tag of the launcher's lines about its spaces. */
    static final String LOG_TAG = "HoneySpace.HoneySpaceManagerImpl";

    private DexDesktop() {
    }

    /**
     * Whether the launcher's log lines end with the desktop dropped (true) or made (false); null
     * if they say nothing about it.
     */
    static Boolean dropped(Iterable<String> lines) {
        Boolean dropped = null;
        for (String line : lines) {
            if (!line.contains("key=DexSpace")) continue;
            if (line.contains("destroySpace(")) dropped = true;
            else if (line.contains("createSpace(")) dropped = false;
        }
        return dropped;
    }
}
