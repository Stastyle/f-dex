package com.stastyle.fdex;

import android.content.Context;
import android.icu.lang.UScript;
import android.icu.util.ULocale;
import android.os.SystemClock;
import android.util.Log;
import android.view.KeyCharacterMap;
import android.view.inputmethod.InputMethodInfo;
import android.view.inputmethod.InputMethodManager;
import android.view.inputmethod.InputMethodSubtype;

import java.util.List;

/**
 * The language of the phone's keyboard while a computer types into DeX. That language picks the
 * layout of every keyboard there, F-Dex's virtual one too, so letters the computer types in
 * another language would type nothing: before one, the phone's keyboard is switched to one of its
 * languages that writes it, as the user would on the phone, and given back when the computer
 * leaves. Pure but for {@link #follow} and {@link #giveBack}; those are thread-safe.
 */
final class KeyboardLanguage {

    /** How long Android may take to give the keyboards the new language's layout, at most. */
    private static final long SWITCH_WAIT_MS = 1000;
    private static final long LOOK_MS = 20;
    /** And the app with the focus, after F-Dex sees it. */
    private static final long SETTLE_MS = 50;
    private static final String TAG = FdexDisplayService.TAG;

    private final Context app;
    private final DexController dex;
    /** The phone's keyboard was switched: from {@link #before} to {@link #switchedTo} (subtype hash codes). */
    private boolean switched;
    private int before;
    private int switchedTo;
    /** Given back: the computer left. */
    private boolean done;

    KeyboardLanguage(Context app, DexController dex) {
        this.app = app;
        this.dex = dex;
    }

    /**
     * Switches the phone's keyboard to a language that writes the first letter of {@code text},
     * if its own does not, and waits until Android types in it; {@code virtualKeyboard} is true
     * once F-Dex's keyboard is plugged in. Nothing for text without letters, or with no language
     * of the phone's keyboard to write them.
     */
    synchronized void follow(CharSequence text, boolean virtualKeyboard) {
        if (done) return;
        int letter = firstLetter(text);
        if (letter < 0) return;
        String script = UScript.getShortName(UScript.getScript(letter));
        InputMethodManager imm = app.getSystemService(InputMethodManager.class);
        InputMethodSubtype now = imm.getCurrentInputMethodSubtype();
        InputMethodInfo ime = imm.getCurrentInputMethodInfo();
        if (now == null || ime == null || script.equals(script(now))) return;
        List<InputMethodSubtype> subtypes = imm.getEnabledInputMethodSubtypeList(ime, true);
        String[] scripts = new String[subtypes.size()];
        for (int i = 0; i < scripts.length; i++) scripts[i] = script(subtypes.get(i));
        int i = pick(scripts, script);
        if (i < 0) return;
        InputMethodSubtype to = subtypes.get(i);
        if (!dex.setKeyboardLanguage(to.hashCode())) return;
        if (!switched) before = now.hashCode();
        switched = true;
        switchedTo = to.hashCode();
        Log.i(TAG, "phone keyboard " + now.getLanguageTag() + " -> " + to.getLanguageTag() + " for the computer");
        waitFor(imm, to.hashCode(), virtualKeyboard ? Character.toChars(letter) : null);
    }

    /** Until the phone's keyboard is {@code subtype} and, if not null, F-Dex's keyboard types {@code letter}. */
    private void waitFor(InputMethodManager imm, int subtype, char[] letter) {
        long end = SystemClock.uptimeMillis() + SWITCH_WAIT_MS;
        while (SystemClock.uptimeMillis() < end) {
            InputMethodSubtype now = imm.getCurrentInputMethodSubtype();
            if (now != null && now.hashCode() == subtype) {
                KeyCharacterMap layout = letter != null ? TvPointer.keyboardLayout(app) : null;
                if (letter == null || (layout != null && layout.getEvents(letter) != null)) {
                    SystemClock.sleep(SETTLE_MS);
                    return;
                }
            }
            SystemClock.sleep(LOOK_MS);
        }
        Log.w(TAG, "phone keyboard: the new language took too long");
    }

    /**
     * Gives the phone's keyboard back the language it had before the computer typed, unless it
     * was changed since; and switches no more. Waits for the service, so not on the main thread.
     */
    synchronized void giveBack() {
        done = true;
        if (!switched) return;
        switched = false;
        InputMethodSubtype now = app.getSystemService(InputMethodManager.class).getCurrentInputMethodSubtype();
        if (now == null || now.hashCode() != switchedTo || before == switchedTo) return;
        if (dex.setKeyboardLanguage(before)) Log.i(TAG, "phone keyboard given back its language");
    }

    /** The writing system of a keyboard language, as ISO 15924 ("Hebr", "Latn"); "" if unknown. */
    private static String script(InputMethodSubtype s) {
        String tag = s.getLanguageTag();
        @SuppressWarnings("deprecation")
        ULocale l = tag.isEmpty() ? new ULocale(s.getLocale()) : ULocale.forLanguageTag(tag);
        if (l.getLanguage().isEmpty()) return "";
        try {
            ULocale plain = new ULocale.Builder().setLanguage(language(l.getLanguage()))
                    .setScript(l.getScript()).setRegion(l.getCountry()).build();
            return ULocale.addLikelySubtags(plain).getScript();
        } catch (RuntimeException e) {
            // A keyboard's own odd locale ("en_XX_custom"): not one to switch to.
            return "";
        }
    }

    /** A language code as it is now: Hebrew was "iw", Yiddish "ji", Indonesian "in". */
    static String language(String code) {
        switch (code) {
            case "iw": return "he";
            case "ji": return "yi";
            case "in": return "id";
            default: return code;
        }
    }

    /** The first code point of {@code text} that is a letter; -1 if none is. */
    static int firstLetter(CharSequence text) {
        for (int i = 0; i < text.length(); ) {
            int c = Character.codePointAt(text, i);
            if (Character.isLetter(c)) return c;
            i += Character.charCount(c);
        }
        return -1;
    }

    /** Which of the languages, by their writing systems, writes {@code script}: the first that does, or -1. */
    static int pick(String[] scripts, String script) {
        for (int i = 0; i < scripts.length; i++) if (script.equals(scripts[i])) return i;
        return -1;
    }
}
