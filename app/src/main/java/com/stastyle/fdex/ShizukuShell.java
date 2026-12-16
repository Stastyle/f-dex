package com.stastyle.fdex;

import android.app.AppOpsManager;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Process;
import android.provider.Settings;
import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

import rikka.shizuku.Shizuku;
import rikka.shizuku.ShizukuRemoteProcess;

/** One-off shell commands through Shizuku, for setup steps the user would otherwise click through. */
final class ShizukuShell {

    private static final String TAG = FdexDisplayService.TAG;
    private static final String OP_PROJECT_MEDIA = "android:project_media";

    private ShizukuShell() {}

    /**
     * Runs {@code cmd} as the shell user; true if it exited 0 within 5 s. Blocking, so never on
     * the main thread. Shizuku 13 made newProcess private in favour of user services; for a
     * single command it is still the simplest path.
     */
    static boolean run(String... cmd) {
        try {
            ShizukuRemoteProcess p = start(cmd);
            if (p == null) return false;
            int code = p.waitForTimeout(5, TimeUnit.SECONDS) ? p.exitValue() : -1;
            if (code == -1) p.destroy();
            Log.i(TAG, "shizuku: " + String.join(" ", cmd) + " -> " + code);
            return code == 0;
        } catch (Throwable t) {
            Log.w(TAG, "shizuku command failed: " + t);
            return false;
        }
    }

    /** What {@code cmd} printed, trimmed; null if it could not run or failed. Blocking. */
    static String output(String... cmd) {
        try {
            ShizukuRemoteProcess p = start(cmd);
            if (p == null) return null;
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            try (InputStream in = p.getInputStream()) {
                byte[] buf = new byte[1024];
                for (int n; out.size() < 16_384 && (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
            }
            if (!p.waitForTimeout(5, TimeUnit.SECONDS)) {
                p.destroy();
                return null;
            }
            return p.exitValue() == 0 ? new String(out.toByteArray(), StandardCharsets.UTF_8).trim() : null;
        } catch (Throwable t) {
            Log.w(TAG, "shizuku command failed: " + t);
            return null;
        }
    }

    /** Starts {@code cmd} as the shell user; null without a usable Shizuku. */
    private static ShizukuRemoteProcess start(String... cmd) throws ReflectiveOperationException {
        if (!ShizukuLink.binderReady() || Shizuku.isPreV11()
                || Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
            return null;
        }
        Method m = Shizuku.class.getDeclaredMethod("newProcess", String[].class, String[].class, String.class);
        m.setAccessible(true);
        return (ShizukuRemoteProcess) m.invoke(null, cmd, null, null);
    }

    /** True if screen capture needs no confirmation dialog (PROJECT_MEDIA app-op allowed). */
    static boolean projectionAllowed(Context c) {
        try {
            return c.getSystemService(AppOpsManager.class).unsafeCheckOpNoThrow(OP_PROJECT_MEDIA,
                    Process.myUid(), c.getPackageName()) == AppOpsManager.MODE_ALLOWED;
        } catch (RuntimeException e) {
            return false;
        }
    }

    /**
     * Allows F-Dex to capture the screen without the "start recording or casting?" dialog each
     * time, the same as ticking "don't ask again" on older Android. Needs Shizuku; blocking.
     */
    static void allowProjection(Context c) {
        if (projectionAllowed(c)) return;
        run("appops", "set", c.getPackageName(), "PROJECT_MEDIA", "allow");
    }

    /**
     * Lets F-Dex draw the touchpad's pointer over DeX on the TV ("display over other apps"),
     * without sending the user to Settings. Needs Shizuku; blocking.
     */
    static void allowOverlay(Context c) {
        if (Settings.canDrawOverlays(c)) return;
        run("appops", "set", c.getPackageName(), "SYSTEM_ALERT_WINDOW", "allow");
    }
}
