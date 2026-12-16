package com.stastyle.fdex;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.junit.Test;

public class UpdaterTest {

    /** A release as GitHub's API gives it (the fields F-Dex reads). */
    private static JSONObject release(String tag, JSONObject... assets) throws JSONException {
        JSONArray a = new JSONArray();
        for (JSONObject asset : assets) a.put(asset);
        return new JSONObject()
                .put("tag_name", tag)
                .put("html_url", "https://github.com/Stastyle/f-dex/releases/tag/" + tag)
                .put("assets", a);
    }

    private static JSONObject asset(String name, long size, String digest) throws JSONException {
        JSONObject a = new JSONObject()
                .put("name", name)
                .put("size", size)
                .put("browser_download_url", "https://github.com/Stastyle/f-dex/releases/download/v/" + name);
        if (digest != null) a.put("digest", digest);
        return a;
    }

    @Test
    public void versionCodeFromTag() {
        assertEquals(801, Updater.versionCode("v1.08.01"));
        assertEquals(601, Updater.versionCode("v1.06.01"));
        assertEquals(1234, Updater.versionCode("v1.12.34"));
        assertEquals(402, Updater.versionCode("1.04.02"));
        assertEquals(402, Updater.versionCode(" v1.04.02 "));
    }

    @Test
    public void otherTagsHaveNoVersionCode() {
        assertEquals(-1, Updater.versionCode("v2.00.01"));
        assertEquals(-1, Updater.versionCode("v1.8.1"));
        assertEquals(-1, Updater.versionCode("v1.08.01-beta"));
        assertEquals(-1, Updater.versionCode("nightly"));
        assertEquals(-1, Updater.versionCode(""));
        assertEquals(-1, Updater.versionCode(null));
    }

    @Test
    public void parsesTheApk() throws JSONException {
        Updater.Release r = Updater.Release.parse(release("v1.08.02",
                asset("f-dex-1.08.02.apk", 6_100_000, "sha256:B70FC8881E7BC31D")));
        assertNotNull(r);
        assertEquals(802, r.code);
        assertEquals("1.08.02", r.name);
        assertEquals(6_100_000, r.size);
        assertEquals("b70fc8881e7bc31d", r.sha256);
        assertEquals("https://github.com/Stastyle/f-dex/releases/download/v/f-dex-1.08.02.apk", r.apkUrl);
        assertEquals("https://github.com/Stastyle/f-dex/releases/tag/v1.08.02", r.page);
    }

    @Test
    public void picksTheApkAmongOtherFiles() throws JSONException {
        Updater.Release r = Updater.Release.parse(release("v1.08.02",
                asset("RELEASE_NOTES.md", 900, null),
                asset("f-dex-1.08.02.APK", 6_100_000, null)));
        assertNotNull(r);
        assertEquals("https://github.com/Stastyle/f-dex/releases/download/v/f-dex-1.08.02.APK", r.apkUrl);
        assertNull(r.sha256);
    }

    @Test
    public void noReleaseWithoutAnApkOrAVersion() throws JSONException {
        assertNull(Updater.Release.parse(release("v1.08.02", asset("notes.txt", 10, null))));
        assertNull(Updater.Release.parse(release("v1.08.02")));
        assertNull(Updater.Release.parse(release("latest", asset("f-dex.apk", 10, null))));
        assertNull(Updater.Release.parse(new JSONObject()));
        assertNull(Updater.Release.parse(null));
    }

    @Test
    public void keepsWhatItNeedsThroughThePreferences() throws JSONException {
        Updater.Release r = Updater.Release.parse(release("v1.08.02",
                asset("f-dex-1.08.02.apk", 6_100_000, "sha256:abc123")));
        Updater.Release back = Updater.Release.parse(new JSONObject(r.toJson().toString()));
        assertNotNull(back);
        assertEquals(r.code, back.code);
        assertEquals(r.apkUrl, back.apkUrl);
        assertEquals(r.size, back.size);
        assertEquals(r.sha256, back.sha256);
        assertEquals(r.page, back.page);
    }
}
