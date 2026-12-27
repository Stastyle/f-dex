package com.stastyle.fdex;

import android.os.ParcelFileDescriptor;
import android.view.KeyEvent;
import com.stastyle.fdex.IFdexClip;
import com.stastyle.fdex.IFdexTouch;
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

    /**
     * Plugs in a virtual mouse (VirtualMouse) and ties it to the display; false, with the reason
     * in {@link #lastError}, if the kernel refused it.
     */
    boolean mouseOn() = 8;
    /** One report of the virtual mouse: see VirtualMouse.report. */
    oneway void mouseReport(int buttons, int dx, int dy, int wheel, int pan) = 9;
    /** Unplugs the virtual mouse. */
    oneway void mouseOff() = 10;

    /**
     * Reads the phone's touchscreen for the touchpad (see TouchScreen) and hands each change of
     * the fingers to {@code to}, until touchOff; false, with the reason in {@link #lastError}, if
     * it cannot be read.
     */
    boolean touchOn(IFdexTouch to) = 11;
    /** Stops reading the touchscreen. */
    oneway void touchOff() = 12;

    /**
     * Captures the phone's media sound (see ShellSound) at {@code rate} Hz, for a cast that does
     * without the screen capture: returns the read end of a pipe of interleaved 16-bit stereo PCM,
     * which flows until the app closes it; null, with the reason in {@link #lastError}, if Android
     * refused. A new call ends the previous capture.
     */
    ParcelFileDescriptor soundOn(int rate) = 13;

    /**
     * Where the keyboard of a text field in DeX shows: on the DeX display itself
     * (FdexDisplayService.IME_LOCAL), on the phone's screen (IME_ON_PHONE) or nowhere (IME_HIDE).
     */
    void setImePolicy(int policy) = 14;

    /**
     * Plugs in a virtual keyboard (VirtualKeyboard) tied to the display, for the characters
     * injected keys cannot type; false, with the reason in {@link #lastError}, if Android or the
     * kernel refused it.
     */
    boolean keyboardOn() = 15;
    /**
     * Reports of the virtual keyboard, VirtualKeyboard.REPORT_SIZE bytes each, sent in order; keys
     * injected right after them wait for them.
     */
    oneway void keyboardReports(in byte[] reports) = 16;
    /** Unplugs the virtual keyboard. */
    oneway void keyboardOff() = 17;

    /**
     * Injects a mouse button's ACTION_BUTTON_PRESS or ACTION_BUTTON_RELEASE, setting its action
     * button (MotionEvent.BUTTON_*), which a MotionEvent made outside Android cannot carry.
     */
    oneway void injectButton(in MotionEvent event, int actionButton) = 18;

    /**
     * The windows of apps showing on the display, the front one first, each as five numbers:
     * left, top, right, bottom, and 1 if it has the focus (else 0); null if unknown.
     */
    int[] appWindows() = 19;

    /**
     * Gives the display a new size or density on the surface it has. Setting the same surface
     * again instead would leave the display drawing nothing.
     */
    void resize(int width, int height, int dpi) = 20;

    /**
     * As {@link #soundOn}, but the phone plays the sound too only if {@code onPhoneToo}: a
     * computer plays it in the phone's place, and the phone is silent until the pipe closes.
     */
    ParcelFileDescriptor soundCapture(int rate, boolean onPhoneToo) = 21;

    /**
     * Puts plain text on the phone's clipboard, without the copy overlay; false if it could not.
     */
    boolean setClipText(String text) = 22;

    /**
     * Tells {@code to} the text the phone copies from now on, until {@link #clipOff} or another
     * call; never a sensitive clip, such as a password. False if the clipboard cannot be watched.
     */
    boolean clipOn(IFdexClip to) = 23;

    /** Stops telling what the phone copies. */
    oneway void clipOff() = 24;

    /**
     * Switches the phone's keyboard to another of its languages: an InputMethodSubtype of the
     * current keyboard, by its hash code. False, with the reason in {@link #lastError}, if it could not.
     */
    boolean setKeyboardLanguage(int subtype) = 25;
}
