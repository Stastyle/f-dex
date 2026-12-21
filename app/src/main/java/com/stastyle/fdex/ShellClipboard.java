package com.stastyle.fdex;

import android.content.ClipData;
import android.content.ClipDescription;
import android.os.Binder;
import android.os.IBinder;
import android.os.Parcel;
import android.os.PersistableBundle;
import android.os.Process;
import android.os.RemoteException;
import android.util.Log;

import java.lang.reflect.Method;

/**
 * The phone's clipboard as the shell sees it, for the clipboard DeX on a computer shares: puts
 * text on it without the copy overlay, and tells the text copied, never a sensitive clip (such as
 * a password) or one it put there itself. Through the hidden IClipboard, whose methods differ
 * between Android versions and makers only in the caller's names and numbers after the data;
 * AIDL has no overloads, so each is found by its name and those are filled in by their types.
 */
final class ShellClipboard {

    private static final String TAG = FdexDisplayService.TAG;
    private static final String PACKAGE = "com.android.shell";
    private static final String LABEL = "F-Dex";
    /** Marks the clips put here, so that they are not told back. */
    private static final String EXTRA_OURS = "com.stastyle.fdex.FROM_COMPUTER";
    /** Honoured by System UI for clips the shell puts. */
    private static final String EXTRA_NO_OVERLAY = "com.android.systemui.SUPPRESS_CLIPBOARD_OVERLAY";
    private static final String LISTENER = "android.content.IOnPrimaryClipChangedListener";
    /** Longer text is not shared (characters). */
    static final int MAX_TEXT = 100_000;

    interface Watcher {
        /** Text the phone copied; false once whoever is told is gone. */
        boolean copied(String text);
    }

    private final Object service;
    private final int user = Process.myUid() / 100_000;
    /** The listener registered while the clipboard is watched, and its IInterface. */
    private Listener listener;
    private Object registered;

    ShellClipboard() throws ReflectiveOperationException {
        IBinder binder = (IBinder) Class.forName("android.os.ServiceManager")
                .getMethod("getService", String.class).invoke(null, "clipboard");
        if (binder == null) throw new IllegalStateException("no clipboard service");
        service = Class.forName("android.content.IClipboard$Stub")
                .getMethod("asInterface", IBinder.class).invoke(null, binder);
    }

    void set(String text) throws ReflectiveOperationException {
        ClipData clip = ClipData.newPlainText(LABEL, text);
        PersistableBundle extras = new PersistableBundle();
        extras.putBoolean(EXTRA_NO_OVERLAY, true);
        extras.putBoolean(EXTRA_OURS, true);
        clip.getDescription().setExtras(extras);
        call("setPrimaryClip", clip);
    }

    /** Tells {@code to} the text copied from now on, instead of whoever was told before. */
    synchronized void watch(Watcher to) throws ReflectiveOperationException {
        stop();
        Listener l = new Listener(to);
        Object asListener = Class.forName(LISTENER + "$Stub")
                .getMethod("asInterface", IBinder.class).invoke(null, l);
        call("addPrimaryClipChangedListener", asListener);
        listener = l;
        registered = asListener;
    }

    synchronized void stop() {
        if (listener == null) return;
        try {
            call("removePrimaryClipChangedListener", registered);
        } catch (Exception e) {
            Log.w(TAG, "clipboard unwatch: " + e);
        }
        listener = null;
        registered = null;
    }

    /** The clipboard changed; on a binder thread. */
    private void changed(Listener from) {
        synchronized (this) {
            if (from != listener) return;
        }
        String text;
        try {
            text = shareable((ClipData) call("getPrimaryClip"));
        } catch (Exception e) {
            Log.w(TAG, "clipboard read: " + e);
            return;
        }
        if (text == null || from.to.copied(text)) return;
        synchronized (this) {
            if (from == listener) stop();  // the app is gone
        }
    }

    /** The clip's text if it may go to a computer, else null. */
    private static String shareable(ClipData clip) {
        if (clip == null || clip.getItemCount() == 0) return null;
        ClipDescription d = clip.getDescription();
        PersistableBundle extras = d != null ? d.getExtras() : null;
        if (extras != null && (extras.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE)
                || extras.getBoolean(EXTRA_OURS))) {
            return null;
        }
        CharSequence text = clip.getItemAt(0).getText();
        if (text == null || text.length() == 0 || text.length() > MAX_TEXT) return null;
        return text.toString();
    }

    /**
     * Calls the clipboard's method {@code name} with {@code first}, then the shell's package and
     * no attribution for its names, the user and the default device for its numbers.
     */
    private Object call(String name, Object... first) throws ReflectiveOperationException {
        for (Method m : service.getClass().getMethods()) {
            if (!m.getName().equals(name)) continue;
            Class<?>[] types = m.getParameterTypes();
            if (types.length < first.length) continue;
            Object[] args = new Object[types.length];
            int strings = 0, ints = 0;
            boolean fits = true;
            for (int i = 0; i < types.length && fits; i++) {
                Class<?> t = types[i];
                if (i < first.length) {
                    args[i] = first[i];
                } else if (t == String.class) {
                    args[i] = strings++ == 0 ? PACKAGE : null;
                } else if (t == int.class) {
                    args[i] = ints++ == 0 ? user : 0;
                } else if (t == boolean.class) {
                    args[i] = true;  // "userOperate" on some makers'
                } else {
                    fits = false;
                }
            }
            if (fits) return m.invoke(service, args);
        }
        throw new NoSuchMethodException("IClipboard." + name);
    }

    /** IOnPrimaryClipChangedListener, whose one-way call is the first. */
    private final class Listener extends Binder {
        final Watcher to;

        Listener(Watcher to) {
            this.to = to;
            attachInterface(null, LISTENER);
        }

        @Override
        protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
            if (code != FIRST_CALL_TRANSACTION) return super.onTransact(code, data, reply, flags);
            data.enforceInterface(LISTENER);
            changed(this);
            return true;
        }
    }
}
