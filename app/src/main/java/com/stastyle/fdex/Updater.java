package com.stastyle.fdex;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLConnection;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Locale;
import java.util.concurrent.CopyOnWriteArraySet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Updates from inside the app: asks GitHub for the newest release, downloads its APK, checks that
 * it is a newer F-Dex signed with the same key, and hands it to Android's installer, which asks
 * the user before it installs.
 *
 * <p>Android Auto lists only apps that Android records as installed by Play, and not by the shell.
 * So the update goes to Android's own installer screen with Play named as the source, the way
 * Touchless Studio installs for the car. Not a session of F-Dex's own (F-Dex would be the source)
 * and not Shizuku (the shell would be).
 */
final class Updater {

    enum State {
        IDLE,
        /** Asking GitHub. */
        CHECKING,
        DOWNLOADING,
        /** Handed to Android's installer; it may be waiting for the user. */
        INSTALLING
    }

    interface Listener {
        void onUpdateChanged();
    }

    /** {@link #lastError}: GitHub could not be asked. */
    static final String CHECK_FAILED = "update_check";
    /** {@link #lastError}: the APK did not download. */
    static final String DOWNLOAD_FAILED = "update_download";
    /** {@link #lastError}: the file is not a newer F-Dex (package, version or SHA-256). */
    static final String BAD_FILE = "update_file";
    /** {@link #lastError}: the file is signed with another key than this copy of F-Dex. */
    static final String OTHER_SIGNER = "update_signer";
    /** {@link #lastError}: Android did not install it; followed by ": " and Android's reason. */
    static final String INSTALL_FAILED = "update_install";

    static final String LATEST_URL = "https://api.github.com/repos/Stastyle/f-dex/releases/latest";
    /** Asks GitHub by itself at most this often. */
    static final long CHECK_EVERY_MS = 12 * 60 * 60_000L;
    private static final String PREFS = "update";
    private static final String PREF_CHECKED = "checked_at";
    private static final String PREF_RELEASE = "release";
    private static final String PREF_LATER = "later";
    /** The Play Store: Android Auto lists an app only if Android records it as the installer. */
    static final String PLAY = "com.android.vending";
    private static final String TAG = FdexDisplayService.TAG;
    /** Release tags are v1.xx.yy, xx = pull request, yy = commit; the version code is xx * 100 + yy. */
    private static final Pattern TAG_VERSION = Pattern.compile("v?1\\.(\\d{2})\\.(\\d{2})");

    /** A release on GitHub: its version and its APK. */
    static final class Release {
        final String tag;
        final int code;
        /** The version as people read it, "1.08.01". */
        final String name;
        final String apkUrl;
        final long size;
        /** Lower-case hex, or null when GitHub gave none. */
        final String sha256;
        /** The release's page on GitHub, with its notes. */
        final String page;

        private Release(String tag, int code, String apkUrl, long size, String sha256, String page) {
            this.tag = tag;
            this.code = code;
            this.name = tag.startsWith("v") ? tag.substring(1) : tag;
            this.apkUrl = apkUrl;
            this.size = size;
            this.sha256 = sha256;
            this.page = page;
        }

        /** A release as GitHub's API gives it; null without a v1.xx.yy tag or an APK. */
        static Release parse(JSONObject json) {
            if (json == null) return null;
            String tag = json.optString("tag_name", "").trim();
            int code = versionCode(tag);
            JSONArray assets = json.optJSONArray("assets");
            if (code < 0 || assets == null) return null;
            for (int i = 0; i < assets.length(); i++) {
                JSONObject a = assets.optJSONObject(i);
                if (a == null || !a.optString("name").toLowerCase(Locale.ROOT).endsWith(".apk")) continue;
                String url = a.optString("browser_download_url", "");
                if (url.isEmpty()) continue;
                String digest = a.optString("digest", "");
                String sha = digest.startsWith("sha256:") ? digest.substring(7).toLowerCase(Locale.ROOT) : null;
                return new Release(tag, code, url, a.optLong("size", -1), sha, json.optString("html_url", ""));
            }
            return null;
        }

        /** Back in GitHub's shape, to keep in the preferences. */
        JSONObject toJson() {
            try {
                JSONObject apk = new JSONObject()
                        .put("name", "f-dex-" + name + ".apk")
                        .put("browser_download_url", apkUrl)
                        .put("size", size);
                if (sha256 != null) apk.put("digest", "sha256:" + sha256);
                return new JSONObject()
                        .put("tag_name", tag)
                        .put("html_url", page)
                        .put("assets", new JSONArray().put(apk));
            } catch (JSONException e) {
                throw new IllegalStateException(e);
            }
        }
    }

    /** The version code of a release tag such as v1.08.01 (801); -1 for another kind of tag. */
    static int versionCode(String tag) {
        Matcher m = TAG_VERSION.matcher(tag == null ? "" : tag.trim());
        if (!m.matches()) return -1;
        return Integer.parseInt(m.group(1)) * 100 + Integer.parseInt(m.group(2));
    }

    @SuppressLint("StaticFieldLeak") // holds the application context only
    private static Updater instance;

    static synchronized Updater get(Context context) {
        if (instance == null) instance = new Updater(context.getApplicationContext());
        return instance;
    }

    private final Context app;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final CopyOnWriteArraySet<Listener> listeners = new CopyOnWriteArraySet<>();

    private volatile State state = State.IDLE;
    /** Percent downloaded, while downloading. */
    private volatile int progress;
    private volatile String lastError;
    /** Android's "Update this app?" screen, waiting for an activity in front to show it. */
    private volatile Intent confirm;

    private Updater(Context app) {
        this.app = app;
    }

    private SharedPreferences prefs() {
        return app.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    void addListener(Listener l) {
        listeners.add(l);
    }

    void removeListener(Listener l) {
        listeners.remove(l);
    }

    State state() {
        return state;
    }

    int progress() {
        return progress;
    }

    /** Why the last check or update failed; null if it did not, or after a new start. */
    String lastError() {
        return lastError;
    }

    /** When GitHub last answered; 0 if never. */
    long checkedAt() {
        return prefs().getLong(PREF_CHECKED, 0);
    }

    /** The newest release GitHub told of, if it is newer than this app; else null. */
    Release available() {
        Release r = null;
        try {
            r = Release.parse(new JSONObject(prefs().getString(PREF_RELEASE, "{}")));
        } catch (JSONException ignored) {
        }
        return r != null && r.code > BuildConfig.VERSION_CODE ? r : null;
    }

    /** Whether to put {@link #available} on the main screen: not after Later for that version. */
    boolean offered() {
        Release r = available();
        return r != null && prefs().getInt(PREF_LATER, 0) < r.code;
    }

    /** Later: stop offering this version on the main screen (the settings row still has it). */
    void later() {
        Release r = available();
        if (r != null) prefs().edit().putInt(PREF_LATER, r.code).apply();
        changed();
    }

    /** Asks GitHub if the last answer is old enough; quietly, without an error if it fails. */
    void checkIfDue() {
        if (available() == null && state == State.IDLE) deleteDownloads();
        long since = System.currentTimeMillis() - checkedAt();
        if (since < 0 || since >= CHECK_EVERY_MS) check(false);
    }

    /** Asks GitHub for the newest release now. */
    void check(boolean byUser) {
        synchronized (this) {
            if (state != State.IDLE) return;
            state = State.CHECKING;
        }
        if (byUser) lastError = null;
        changed();
        new Thread(() -> {
            String error = null;
            try {
                Release r = Release.parse(new JSONObject(new String(fetch(LATEST_URL), StandardCharsets.UTF_8)));
                SharedPreferences.Editor e = prefs().edit().putLong(PREF_CHECKED, System.currentTimeMillis());
                if (r != null) e.putString(PREF_RELEASE, r.toJson().toString());
                e.apply();
                Log.i(TAG, "update: newest on GitHub " + (r == null ? "none" : r.name) + ", this " + BuildConfig.VERSION_NAME);
            } catch (IOException | JSONException e) {
                Log.w(TAG, "update: check failed: " + e);
                error = byUser ? CHECK_FAILED : null;
            }
            finish(error);
        }, "fdex-update").start();
    }

    /**
     * Downloads {@link #available} and hands it to Android's installer. Android then asks the user
     * through {@link #takeConfirm}; the app is replaced (and this process ends) once they agree.
     */
    void install() {
        Release r = available();
        synchronized (this) {
            if (r == null || state == State.CHECKING || state == State.DOWNLOADING) return;
            state = State.DOWNLOADING;
        }
        progress = 0;
        lastError = null;
        confirm = null;
        changed();
        new Thread(() -> {
            File apk;
            try {
                apk = download(r);
            } catch (IOException e) {
                Log.w(TAG, "update: download failed: " + e);
                finish(DOWNLOAD_FAILED);
                return;
            }
            String error = verify(apk, r);
            if (error != null) {
                apk.delete();
                finish(error);
                return;
            }
            handOff(apk);
        }, "fdex-update").start();
    }

    /** Whether Android records Play as F-Dex's installer, so that Android Auto lists it. */
    boolean fromPlay() {
        try {
            return PLAY.equals(app.getPackageManager().getInstallSourceInfo(app.getPackageName())
                    .getInstallingPackageName());
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    /**
     * Installs this same version again through Android's installer, with Play as the source, so
     * that Android Auto lists F-Dex (after an install from GitHub or a store app, it does not).
     */
    void reinstallFromPlay() {
        synchronized (this) {
            if (state != State.IDLE && state != State.INSTALLING) return;
            state = State.INSTALLING;
        }
        lastError = null;
        confirm = null;
        changed();
        new Thread(() -> {
            File dir = downloads();
            File apk = new File(dir, "f-dex-" + BuildConfig.VERSION_NAME + ".apk");
            try (InputStream in = new FileInputStream(app.getApplicationInfo().sourceDir)) {
                if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("no cache directory");
                try (OutputStream out = new FileOutputStream(apk)) {
                    byte[] buf = new byte[65536];
                    for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
                }
            } catch (IOException e) {
                Log.w(TAG, "update: could not copy this app: " + e);
                finish(INSTALL_FAILED + ": " + e.getMessage());
                return;
            }
            handOff(apk);
        }, "fdex-update").start();
    }

    /** Android's screen that asks the user to install the update, once; null if none waits. */
    Intent takeConfirm() {
        Intent c = confirm;
        confirm = null;
        return c;
    }

    /**
     * The installer screen's result. On success Android ends this process first, so this is
     * mostly the user saying no, or a failure with Android's code.
     */
    void installResult(int resultCode, Intent data) {
        int code = data == null ? 0 : data.getIntExtra(EXTRA_INSTALL_RESULT, 0);
        Log.i(TAG, "update: installer result " + resultCode + ", code " + code);
        finish(resultCode == Activity.RESULT_FIRST_USER ? INSTALL_FAILED + ": " + code : null);
    }

    /** The installer screen could not be shown. */
    void installFailed(String why) {
        Log.w(TAG, "update: installer screen failed: " + why);
        finish(INSTALL_FAILED + ": " + why);
    }

    private void finish(String error) {
        lastError = error;
        state = State.IDLE;
        changed();
    }

    private void changed() {
        main.post(() -> {
            for (Listener l : listeners) l.onUpdateChanged();
        });
    }

    // ---- Download ----

    private static URLConnection open(String url) throws IOException {
        URLConnection c = new URL(url).openConnection();
        c.setConnectTimeout(15_000);
        c.setReadTimeout(30_000);
        c.setRequestProperty("User-Agent", "F-Dex/" + BuildConfig.VERSION_NAME);
        if (c instanceof HttpURLConnection) {
            HttpURLConnection h = (HttpURLConnection) c;
            if (url.startsWith("https://api.github.com/")) h.setRequestProperty("Accept", "application/vnd.github+json");
            int code = h.getResponseCode();
            if (code != HttpURLConnection.HTTP_OK) {
                h.disconnect();
                throw new IOException("HTTP " + code + " from " + url);
            }
        }
        return c;
    }

    private static byte[] fetch(String url) throws IOException {
        try (InputStream in = open(url).getInputStream()) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
            return out.toByteArray();
        }
    }

    /** Where updates download to; {@link UpdateFiles} lends them to Android's installer. */
    static File downloads(Context context) {
        return new File(context.getCacheDir(), "update");
    }

    private File downloads() {
        return downloads(app);
    }

    /** Once installed, or older than this app, a download is of no more use. */
    private void deleteDownloads() {
        File[] old = downloads().listFiles();
        if (old != null) for (File f : old) f.delete();
    }

    /** The APK in the cache; one downloaded before is used again if it is whole. */
    private File download(Release r) throws IOException {
        File dir = downloads();
        File apk = new File(dir, "f-dex-" + r.name + ".apk");
        if (apk.isFile() && apk.length() == r.size && (r.sha256 == null || r.sha256.equals(sha256(apk)))) {
            progress = 100;
            return apk;
        }
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("no cache directory");
        deleteDownloads();
        File part = new File(dir, apk.getName() + ".part");
        URLConnection c = open(r.apkUrl);
        long total = c.getContentLengthLong() > 0 ? c.getContentLengthLong() : r.size;
        long done = 0;
        try (InputStream in = c.getInputStream(); OutputStream out = new FileOutputStream(part)) {
            byte[] buf = new byte[65536];
            for (int n; (n = in.read(buf)) > 0; ) {
                out.write(buf, 0, n);
                done += n;
                int p = total > 0 ? (int) Math.min(100, done * 100 / total) : 0;
                if (p != progress) {
                    progress = p;
                    changed();
                }
            }
        }
        if (total > 0 && done != total) throw new IOException("got " + done + " of " + total + " bytes");
        if (!part.renameTo(apk)) throw new IOException("could not keep the download");
        Log.i(TAG, "update: downloaded " + apk.getName() + ", " + done + " bytes");
        return apk;
    }

    /** Null if {@code apk} is a newer F-Dex from the same signer; else the error. */
    private String verify(File apk, Release r) {
        if (r.sha256 != null && !r.sha256.equals(sha256(apk))) return BAD_FILE;
        PackageManager pm = app.getPackageManager();
        PackageInfo info = pm.getPackageArchiveInfo(apk.getPath(), PackageManager.GET_SIGNING_CERTIFICATES);
        if (info == null || !app.getPackageName().equals(info.packageName)
                || info.getLongVersionCode() <= BuildConfig.VERSION_CODE || info.signingInfo == null) {
            Log.w(TAG, "update: not a newer F-Dex: " + (info == null ? "unreadable" : info.packageName + " " + info.getLongVersionCode()));
            return BAD_FILE;
        }
        for (Signature s : info.signingInfo.getApkContentsSigners()) {
            if (pm.hasSigningCertificate(app.getPackageName(), s.toByteArray(), PackageManager.CERT_INPUT_RAW_X509)) {
                return null;
            }
        }
        Log.w(TAG, "update: signed with another key than this copy");
        return OTHER_SIGNER;
    }

    private static String sha256(File f) {
        try (InputStream in = new FileInputStream(f)) {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] buf = new byte[65536];
            for (int n; (n = in.read(buf)) > 0; ) md.update(buf, 0, n);
            StringBuilder hex = new StringBuilder();
            for (byte b : md.digest()) hex.append(String.format(Locale.ROOT, "%02x", b));
            return hex.toString();
        } catch (IOException | NoSuchAlgorithmException e) {
            return "";
        }
    }

    // ---- Install ----

    /** Intent.EXTRA_INSTALL_RESULT, hidden in the SDK: Android's install code on failure. */
    private static final String EXTRA_INSTALL_RESULT = "android.intent.extra.INSTALL_RESULT";

    /**
     * Android's installer screen for {@code apk}, with Play as the installer it records. Android
     * keeps that name because F-Dex does not hold INSTALL_PACKAGES; the shell does, which is
     * why the same intent from Shizuku loses it.
     */
    private void handOff(File apk) {
        state = State.INSTALLING;
        confirm = new Intent(Intent.ACTION_INSTALL_PACKAGE)
                .setDataAndType(UpdateFiles.uri(app, apk), "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                .putExtra(Intent.EXTRA_INSTALLER_PACKAGE_NAME, PLAY)
                .putExtra(Intent.EXTRA_RETURN_RESULT, true);
        Log.i(TAG, "update: handing " + apk.getName() + " to Android's installer");
        changed();
    }
}
