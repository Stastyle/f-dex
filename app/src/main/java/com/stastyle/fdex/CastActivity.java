package com.stastyle.fdex;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Insets;
import android.media.projection.MediaProjectionConfig;
import android.media.projection.MediaProjectionManager;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.animation.AccelerateInterpolator;
import android.view.animation.DecelerateInterpolator;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * The cast sheet, over whatever was on screen: finds the Chromecast on the networks the phone
 * is on (its own hotspot included), lists the devices as they answer, and gets the screen
 * capture. Then {@link CastService} takes over and this closes. To pick a TV ({@link #pick}),
 * it only saves the one chosen.
 */
public final class CastActivity extends Activity {

    /** Always search and list the devices, instead of going straight to the last one. */
    static final String EXTRA_CHOOSE = "choose";
    /** Only choose the TV to cast to next time: save it, and do not cast. */
    static final String EXTRA_PICK = "pick";
    private static final String PREF_AUDIO_ASKED = "audio_asked";
    private static final int REQ_AUDIO = 1;
    private static final int REQ_CAPTURE = 2;
    private static final long RISE_MS = 250;
    private static final long LOWER_MS = 180;
    /** The widest the sheet gets, on the open Fold. */
    private static final int MAX_WIDTH_DP = 560;

    private View scrim;
    private View sheet;
    private TextView title;
    private TextView text;
    private ViewGroup devices;
    private View progress;
    private TextView progressText;
    private EditText address;
    private Button primary;
    private Button secondary;
    private Button link;

    private String lastHost;
    private final List<CastDiscovery.Device> found = new ArrayList<>();
    /** Counts the searches and probes; a result of one that is no longer the latest is dropped. */
    private int search;
    private boolean searching;
    private CastDiscovery.Device target;
    private boolean finishing;
    private Insets bars = Insets.NONE;

    static Intent intent(Context c, boolean choose) {
        return new Intent(c, CastActivity.class).putExtra(EXTRA_CHOOSE, choose)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
    }

    /** The sheet to choose a TV with, saved as the one to cast to; nothing is cast. */
    static Intent pick(Context c) {
        return new Intent(c, CastActivity.class).putExtra(EXTRA_PICK, true);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (savedInstanceState != null) {
            finish();  // process came back mid-flow; the user can start again
            return;
        }
        setContentView(R.layout.activity_cast);
        scrim = findViewById(R.id.scrim);
        sheet = findViewById(R.id.sheet);
        title = findViewById(R.id.sheet_title);
        text = findViewById(R.id.sheet_text);
        devices = findViewById(R.id.devices);
        progress = findViewById(R.id.progress);
        progressText = findViewById(R.id.progress_text);
        address = findViewById(R.id.address);
        primary = findViewById(R.id.sheet_primary);
        secondary = findViewById(R.id.sheet_secondary);
        link = findViewById(R.id.sheet_link);

        findViewById(R.id.root).setOnApplyWindowInsetsListener((v, insets) -> {
            bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            int ime = insets.getInsets(WindowInsets.Type.ime()).bottom;
            sheet.setPadding(sheet.getPaddingLeft(), sheet.getPaddingTop(), sheet.getPaddingRight(),
                    dp(12) + Math.max(bars.bottom, ime));
            fit();
            return WindowInsets.CONSUMED;
        });
        scrim.setOnClickListener(v -> done());
        findViewById(R.id.sheet_cancel).setOnClickListener(v -> done());
        address.setOnEditorActionListener((v, action, event) -> {
            connect();
            return true;
        });

        SharedPreferences prefs = CastController.prefs(this);
        lastHost = prefs.getString(CastController.PREF_HOST, null);
        listState();
        rise();
        if (!pick() && prefs.getBoolean(CastController.PREF_AUDIO, true) && !prefs.getBoolean(PREF_AUDIO_ASKED, false)
                && checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            prefs.edit().putBoolean(PREF_AUDIO_ASKED, true).apply();
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_AUDIO);
        } else {
            search();
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        if (requestCode == REQ_AUDIO) search();
    }

    /** Lists all devices found, even the last one or the only one. */
    private boolean choose() {
        return pick() || getIntent().getBooleanExtra(EXTRA_CHOOSE, false);
    }

    private boolean pick() {
        return getIntent().getBooleanExtra(EXTRA_PICK, false);
    }

    /** Whether the search or probe {@code id} is still the one the sheet shows. */
    private boolean current(int id) {
        return id == search && !finishing && !isDestroyed();
    }

    /**
     * Finds devices off the main thread, listing each as it answers. The last device is used
     * right away if it is still there, and so is the only one found, unless the user asked to choose.
     */
    private void search() {
        int id = ++search;
        boolean choose = choose();
        String last = lastHost;
        found.clear();
        devices.removeAllViews();
        searching = true;
        listState();
        Context app = getApplicationContext();
        new Thread(() -> {
            // Lets screen capture start without Android's confirmation each time, and the
            // touchpad's pointer show on the TV (both need Shizuku).
            ShizukuShell.allowProjection(app);
            ShizukuShell.allowOverlay(app);
            CastDiscovery.Device quick = !choose && last != null ? CastDiscovery.probe(last) : null;
            if (quick != null) {
                runOnUiThread(() -> {
                    if (current(id)) capture(quick);
                });
                return;
            }
            List<CastDiscovery.Device> all = CastDiscovery.scan(last, d -> runOnUiThread(() -> {
                if (current(id)) add(d);
            }));
            runOnUiThread(() -> {
                if (current(id)) searched(all);
            });
        }, "fdex-cast-search").start();
    }

    private void add(CastDiscovery.Device d) {
        for (CastDiscovery.Device f : found) {
            if (f.host.equals(d.host)) return;
        }
        found.add(d);
        boolean last = d.host.equals(lastHost);
        String name = Hero.deviceName(d.name, d.host);
        View row = getLayoutInflater().inflate(R.layout.cast_device, devices, false);
        ((TextView) row.findViewById(R.id.device_name)).setText(name != null ? name : getString(R.string.cast_chromecast));
        ((TextView) row.findViewById(R.id.device_detail)).setText(last ? getString(R.string.cast_last_used_at, d.host) : d.host);
        row.findViewById(R.id.device_last).setVisibility(last ? View.VISIBLE : View.GONE);
        row.setOnClickListener(v -> capture(d));
        devices.addView(row, last ? 0 : devices.getChildCount());
        listState();
    }

    private void searched(List<CastDiscovery.Device> all) {
        searching = false;
        for (CastDiscovery.Device d : all) add(d);
        if (found.isEmpty()) {
            noneState();
        } else if (found.size() == 1 && !choose()) {
            capture(found.get(0));
        } else {
            listState();
        }
    }

    /** The devices found so far, and while the search goes on, that it does. */
    private void listState() {
        boolean any = !found.isEmpty();
        progressText.setText(any ? R.string.cast_still_looking : R.string.cast_searching);
        setButton(link, R.string.cast_enter_address, v -> askAddress());
        show(pick() ? R.string.tv_receiver_none : R.string.cast_pick_title, any ? devices : null,
                searching ? progress : null, link);
    }

    private void noneState() {
        text.setText(R.string.cast_none_text);
        text.setTextColor(getColor(R.color.text_secondary));
        setButton(primary, R.string.cast_search_again, v -> search());
        setButton(secondary, R.string.cast_enter_address, v -> askAddress());
        show(R.string.cast_none_title, text, primary, secondary);
    }

    private void askAddress() {
        askAddress(null);
    }

    /** The address field, under {@code error} if the last address did not answer. */
    private void askAddress(String error) {
        search++;  // the search's late answers are not listed any more
        searching = false;
        if (error != null) {
            text.setText(error);
            text.setTextColor(getColor(R.color.error));
        }
        if (address.length() == 0 && lastHost != null) address.setText(lastHost);
        address.setSelection(address.length());
        setButton(primary, R.string.cast_connect, v -> connect());
        show(R.string.cast_address_title, error != null ? text : null, address, primary);
        address.requestFocus();
        address.post(() -> getSystemService(InputMethodManager.class).showSoftInput(address, 0));
    }

    private void connect() {
        String host = address.getText().toString().trim();
        if (host.isEmpty()) return;
        hideKeyboard();
        int id = ++search;
        progressText.setText(getString(R.string.cast_connecting_to, host));
        show(R.string.cast_pick_title, progress);
        new Thread(() -> {
            CastDiscovery.Device d = CastDiscovery.probe(host);
            runOnUiThread(() -> {
                if (!current(id)) return;
                if (d != null) {
                    capture(d);
                    return;
                }
                askAddress(getString(R.string.cast_not_found_at, host));
            });
        }, "fdex-cast-probe").start();
    }

    /** Asks Android for the whole screen (no single-app choice); the result goes to the service. */
    private void capture(CastDiscovery.Device device) {
        if (target != null) return;
        search++;
        target = device;
        if (pick()) {
            CastController.prefs(this).edit().putString(CastController.PREF_HOST, device.host)
                    .putString(CastController.PREF_NAME, device.name).apply();
            done();
            return;
        }
        hideKeyboard();
        lower(null);
        MediaProjectionManager mpm = getSystemService(MediaProjectionManager.class);
        startActivityForResult(mpm.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay()),
                REQ_CAPTURE);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        if (requestCode != REQ_CAPTURE) return;
        // Declined: nothing to report, the user chose not to cast.
        if (resultCode == RESULT_OK && data != null && target != null) {
            CastService.start(this, resultCode, data, target.host, target.name);
        }
        done();
    }

    /**
     * The title and the given parts of the sheet (nulls skipped); the other parts hide. Each
     * part changes at most once, so the sheet's layout animation does not flicker.
     */
    private void show(int titleText, View... parts) {
        title.setText(titleText);
        List<View> shown = Arrays.asList(parts);
        for (View v : new View[]{text, devices, progress, address, primary, secondary, link}) {
            v.setVisibility(shown.contains(v) ? View.VISIBLE : View.GONE);
        }
    }

    private void setButton(Button b, int label, View.OnClickListener click) {
        b.setText(label);
        b.setOnClickListener(click);
    }

    /** Full width on the phone, a centred column on the open Fold, clear of side bars. */
    private void fit() {
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) sheet.getLayoutParams();
        lp.width = getResources().getConfiguration().screenWidthDp > MAX_WIDTH_DP
                ? dp(MAX_WIDTH_DP) : ViewGroup.LayoutParams.MATCH_PARENT;
        lp.leftMargin = bars.left;
        lp.rightMargin = bars.right;
        sheet.setLayoutParams(lp);
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        fit();
    }

    private void rise() {
        sheet.setTranslationY(getResources().getDisplayMetrics().heightPixels);
        sheet.post(() -> {
            scrim.animate().alpha(1).setDuration(RISE_MS).start();
            sheet.animate().translationY(0).setDuration(RISE_MS)
                    .setInterpolator(new DecelerateInterpolator(2f)).start();
        });
    }

    private void lower(Runnable then) {
        scrim.animate().alpha(0).setDuration(LOWER_MS).start();
        var slide = sheet.animate().translationY(sheet.getHeight()).setDuration(LOWER_MS)
                .setInterpolator(new AccelerateInterpolator());
        if (then != null) slide.withEndAction(then);
        slide.start();
    }

    private void hideKeyboard() {
        getSystemService(InputMethodManager.class).hideSoftInputFromWindow(address.getWindowToken(), 0);
    }

    @SuppressWarnings("deprecation")
    @Override
    public void onBackPressed() {
        done();
    }

    private void done() {
        if (finishing) return;
        finishing = true;
        search++;
        hideKeyboard();
        lower(this::finish);
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
