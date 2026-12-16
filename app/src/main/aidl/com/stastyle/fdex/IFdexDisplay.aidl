package com.stastyle.fdex;

import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.Surface;

/**
 * The privileged half of F-Dex, hosted in a Shizuku user service (shell identity, uid 2000).
 * It owns the trusted virtual display that Samsung DeX takes over, and injects input into it.
 */
interface IFdexDisplay {
    /** Shizuku calls this when the service is unbound; the process must exit. */
    void destroy() = 16777114;

    /**
     * Creates the DeX display on {@code surface} (or, if it already exists, moves it there and
     * resizes it). Returns the display id, or -1 with the reason in {@link #lastError}.
     */
    int start(in Surface surface, int width, int height, int dpi) = 1;
    /** Points the display at another surface; null detaches it (the desktop keeps running). */
    void setSurface(in Surface surface, int width, int height, int dpi) = 2;
    /** Releases the display; its windows move to the phone screen. */
    void stop() = 3;
    /** The display id, or -1 when there is none. */
    int displayId() = 4;
    String lastError() = 5;
    /** Events in display coordinates; the service sets the display id. */
    oneway void injectMotion(in MotionEvent event) = 6;
    oneway void injectKey(in KeyEvent event) = 7;
}
