package com.stastyle.fdex;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.media.projection.MediaProjectionConfig;
import android.media.projection.MediaProjectionManager;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import java.util.List;

/**
 * The see-through screen between "cast" and casting: finds the Chromecast on the networks the
 * phone is on (its own hotspot included), lets the user pick one if there are several, and gets
 * the screen capture. Then {@link CastService} takes over and this closes.
 */
public final class CastActivity extends Activity {

    /** Always search and list the devices, instead of going straight to the last one. */
    static final String EXTRA_CHOOSE = "choose";
    private static final String PREF_AUDIO_ASKED = "audio_asked";
    private static final int REQ_AUDIO = 1;
    private static final int REQ_CAPTURE = 2;

    private AlertDialog dialog;
    private CastDiscovery.Device target;
    private boolean finishing;

    static Intent intent(Context c, boolean choose) {
        return new Intent(c, CastActivity.class).putExtra(EXTRA_CHOOSE, choose)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (savedInstanceState != null) {
            finish();  // process came back mid-flow; the user can start again
            return;
        }
        SharedPreferences prefs = CastController.prefs(this);
        if (prefs.getBoolean(CastController.PREF_AUDIO, true) && !prefs.getBoolean(PREF_AUDIO_ASKED, false)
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

    /** Finds devices off the main thread; the last device is used right away if it is still there. */
    private void search() {
        boolean choose = getIntent().getBooleanExtra(EXTRA_CHOOSE, false);
        String last = CastController.prefs(this).getString(CastController.PREF_HOST, null);
        show(progress(getString(R.string.cast_searching)).setNegativeButton(android.R.string.cancel,
                (d, w) -> done()));
        Context app = getApplicationContext();
        new Thread(() -> {
            // Lets screen capture start without Android's confirmation each time, and the
            // touchpad's pointer show on the TV (both need Shizuku).
            ShizukuShell.allowProjection(app);
            ShizukuShell.allowOverlay(app);
            CastDiscovery.Device quick = !choose && last != null ? CastDiscovery.probe(last) : null;
            List<CastDiscovery.Device> found = quick != null ? List.of(quick) : CastDiscovery.scan(last);
            runOnUiThread(() -> onFound(found));
        }, "fdex-cast-search").start();
    }

    private void onFound(List<CastDiscovery.Device> found) {
        if (finishing || isDestroyed()) return;
        if (found.size() == 1 && !getIntent().getBooleanExtra(EXTRA_CHOOSE, false)) {
            capture(found.get(0));
            return;
        }
        if (found.isEmpty()) {
            show(new AlertDialog.Builder(this)
                    .setTitle(R.string.cast_none_title)
                    .setMessage(R.string.cast_none_text)
                    .setPositiveButton(R.string.cast_search_again, (d, w) -> search())
                    .setNeutralButton(R.string.cast_enter_address, (d, w) -> askAddress())
                    .setNegativeButton(android.R.string.cancel, (d, w) -> done()));
            return;
        }
        String[] names = new String[found.size()];
        for (int i = 0; i < names.length; i++) names[i] = found.get(i).toString();
        show(new AlertDialog.Builder(this)
                .setTitle(R.string.cast_pick_title)
                .setItems(names, (d, i) -> capture(found.get(i)))
                .setNeutralButton(R.string.cast_enter_address, (d, w) -> askAddress())
                .setNegativeButton(android.R.string.cancel, (d, w) -> done()));
    }

    private void askAddress() {
        EditText address = new EditText(this);
        address.setInputType(InputType.TYPE_CLASS_PHONE);  // digits and dots
        address.setHint("192.168.43.100");
        address.setText(CastController.prefs(this).getString(CastController.PREF_HOST, ""));
        address.setSingleLine();
        LinearLayout box = new LinearLayout(this);
        int pad = Math.round(24 * getResources().getDisplayMetrics().density);
        box.setPadding(pad, pad / 2, pad, 0);
        box.addView(address, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        show(new AlertDialog.Builder(this)
                .setTitle(R.string.cast_enter_address)
                .setView(box)
                .setPositiveButton(android.R.string.ok, (d, w) -> probe(address.getText().toString().trim()))
                .setNegativeButton(android.R.string.cancel, (d, w) -> done()));
    }

    private void probe(String host) {
        if (host.isEmpty()) {
            done();
            return;
        }
        show(progress(getString(R.string.cast_connecting_to, host)));
        new Thread(() -> {
            CastDiscovery.Device d = CastDiscovery.probe(host);
            runOnUiThread(() -> {
                if (finishing || isDestroyed()) return;
                if (d != null) {
                    capture(d);
                } else {
                    Toast.makeText(this, getString(R.string.cast_not_found_at, host), Toast.LENGTH_LONG).show();
                    askAddress();
                }
            });
        }, "fdex-cast-probe").start();
    }

    /** Asks Android for the whole screen (no single-app choice); the result goes to the service. */
    private void capture(CastDiscovery.Device device) {
        target = device;
        dismiss();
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

    private AlertDialog.Builder progress(String text) {
        LinearLayout row = new LinearLayout(this);
        int pad = Math.round(24 * getResources().getDisplayMetrics().density);
        row.setPadding(pad, pad, pad, pad / 2);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.addView(new ProgressBar(this));
        TextView label = new TextView(this);
        label.setText(text);
        label.setPadding(pad, 0, 0, 0);
        row.addView(label);
        return new AlertDialog.Builder(this).setView(row);
    }

    private void show(AlertDialog.Builder b) {
        if (finishing || isDestroyed()) return;
        dismiss();
        dialog = b.setOnCancelListener(d -> done()).create();
        dialog.setCanceledOnTouchOutside(false);
        dialog.show();
    }

    private void dismiss() {
        if (dialog == null) return;
        dialog.setOnCancelListener(null);
        dialog.setOnDismissListener(null);
        dialog.dismiss();
        dialog = null;
    }

    private void done() {
        finishing = true;
        dismiss();
        finish();
    }

    @Override
    protected void onDestroy() {
        dismiss();
        super.onDestroy();
    }
}
