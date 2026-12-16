package com.stastyle.fdex;

import android.Manifest;
import android.app.Activity;
import android.app.StatusBarManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.drawable.Icon;
import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.RadioGroup;
import android.widget.TextView;
import android.widget.Toast;

import rikka.shizuku.Shizuku;

/** Status and setup: Shizuku, the tiles, the desktop density, and start / stop of DeX and casting. */
public final class MainActivity extends Activity implements DexController.Listener, CastController.Listener {

    private static final String SHIZUKU_PACKAGE = "moe.shizuku.privileged.api";
    private static final int REQ_SHIZUKU = 8;
    private static final int REQ_AUDIO = 9;
    /** By {@link Density} level. */
    private static final int[] DENSITY_IDS = {
            R.id.density_compact, R.id.density_normal, R.id.density_large, R.id.density_extra_compact};

    private DexController dex;
    private CastController cast;
    private TextView status;
    private Button shizukuButton;
    private Button stopButton;
    private Button castStopButton;
    private Button touchpadButton;

    private final Shizuku.OnBinderReceivedListener binderReceived = () -> runOnUiThread(this::refresh);
    private final Shizuku.OnBinderDeadListener binderDead = () -> runOnUiThread(this::refresh);
    private final Shizuku.OnRequestPermissionResultListener permissionResult =
            (code, result) -> runOnUiThread(this::refresh);

    /** A user-facing line for a failure reason from DexController or CastController {@code lastError()}. */
    static String describe(Context c, String reason) {
        if (reason == null) return "";
        if (reason.equals(ShizukuLink.UNAVAILABLE)) return c.getString(R.string.error_shizuku_down);
        if (reason.startsWith(ShizukuLink.DENIED)) return c.getString(R.string.error_shizuku_denied);
        if (reason.startsWith(CastController.CONNECT_FAILED)) return c.getString(R.string.error_cast_connect_failed);
        if (reason.startsWith(CastController.LAUNCH_FAILED)) return c.getString(R.string.error_cast_launch_failed);
        if (reason.startsWith(CastController.REJECTED)) return c.getString(R.string.error_cast_rejected);
        if (reason.startsWith(CastController.ENDED_BY_TV)) return c.getString(R.string.error_cast_ended_by_tv);
        if (reason.startsWith(CastController.CONNECTION_LOST)) return c.getString(R.string.error_cast_connection_lost);
        if (reason.startsWith(CastController.NO_PROJECTION)) return c.getString(R.string.error_cast_no_projection);
        if (reason.startsWith(CastController.DEX_ENDED)) return c.getString(R.string.error_cast_dex_ended);
        return reason;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        dex = DexController.get(this);
        cast = CastController.get(this);
        status = findViewById(R.id.status);
        shizukuButton = findViewById(R.id.shizuku);
        stopButton = findViewById(R.id.stop);
        castStopButton = findViewById(R.id.cast_stop);
        touchpadButton = findViewById(R.id.touchpad);

        findViewById(R.id.start).setOnClickListener(v -> startActivity(new Intent(this, DexActivity.class)));
        stopButton.setOnClickListener(v -> dex.stop());
        shizukuButton.setOnClickListener(v -> onShizukuClicked());
        findViewById(R.id.add_tile).setOnClickListener(v -> requestTile(FdexTileService.class,
                R.string.tile_label, R.drawable.ic_tile, R.string.toast_tile_exists));

        findViewById(R.id.cast).setOnClickListener(v -> startActivity(CastActivity.intent(this, false)));
        findViewById(R.id.cast_choose).setOnClickListener(v -> startActivity(CastActivity.intent(this, true)));
        castStopButton.setOnClickListener(v -> cast.stop());
        touchpadButton.setOnClickListener(v -> startActivity(TouchpadActivity.intent(this)));
        findViewById(R.id.add_cast_tile).setOnClickListener(v -> requestTile(CastTileService.class,
                R.string.cast_tile_label, R.drawable.ic_cast, R.string.toast_cast_tile_exists));
        CheckBox audio = findViewById(R.id.cast_audio);
        audio.setChecked(CastController.prefs(this).getBoolean(CastController.PREF_AUDIO, true));
        audio.setOnCheckedChangeListener((b, on) -> {
            CastController.prefs(this).edit().putBoolean(CastController.PREF_AUDIO, on).apply();
            if (on && checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_AUDIO);
            }
        });

        CheckBox castDex = findViewById(R.id.cast_dex);
        castDex.setChecked(CastController.prefs(this).getBoolean(CastController.PREF_DEX, true));
        castDex.setOnCheckedChangeListener((b, on) ->
                CastController.prefs(this).edit().putBoolean(CastController.PREF_DEX, on).apply());

        RadioGroup density = findViewById(R.id.density);
        density.check(DENSITY_IDS[Math.max(0, Math.min(DENSITY_IDS.length - 1, Density.level(this)))]);
        density.setOnCheckedChangeListener((group, id) -> {
            for (int i = 0; i < DENSITY_IDS.length; i++) {
                if (DENSITY_IDS[i] == id) Density.setLevel(this, i);
            }
            DexController.get(this).densityChanged();
        });

        ((TextView) findViewById(R.id.version)).setText(getString(R.string.version, BuildConfig.VERSION_NAME));

        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1);
        }
        Shizuku.addBinderReceivedListenerSticky(binderReceived);
        Shizuku.addBinderDeadListener(binderDead);
        Shizuku.addRequestPermissionResultListener(permissionResult);
    }

    @Override
    protected void onStart() {
        super.onStart();
        dex.addListener(this);
        cast.addListener(this);
        refresh();
    }

    @Override
    protected void onStop() {
        dex.removeListener(this);
        cast.removeListener(this);
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        Shizuku.removeBinderReceivedListener(binderReceived);
        Shizuku.removeBinderDeadListener(binderDead);
        Shizuku.removeRequestPermissionResultListener(permissionResult);
        super.onDestroy();
    }

    @Override
    public void onDexStateChanged(DexController.State state) {
        refresh();
    }

    @Override
    public void onCastStateChanged(CastController.State state) {
        refresh();
    }

    private void refresh() {
        boolean running = ShizukuLink.binderReady();
        boolean granted = ShizukuLink.granted();
        String shizuku = getString(!running ? R.string.shizuku_down
                : granted ? R.string.shizuku_ready : R.string.shizuku_needs_permission);
        String dexLine;
        switch (dex.state()) {
            case ON:
                dexLine = getString(R.string.dex_on, dex.displayId());
                break;
            case CONNECTING:
                dexLine = getString(R.string.dex_connecting);
                break;
            default:
                dexLine = getString(R.string.dex_off);
        }
        StringBuilder sb = new StringBuilder()
                .append(getString(R.string.status_shizuku, shizuku)).append('\n')
                .append(getString(R.string.status_dex, dexLine));
        if (dex.lastError() != null) {
            sb.append('\n').append(getString(R.string.status_error, describe(this, dex.lastError())));
        }
        String device = cast.deviceName();
        String castLine;
        switch (cast.state()) {
            case ON:
                castLine = getString(R.string.cast_on, device);
                break;
            case CONNECTING:
                castLine = getString(R.string.cast_connecting, device);
                break;
            default:
                castLine = getString(R.string.cast_off);
        }
        sb.append('\n').append(getString(R.string.status_cast, castLine));
        if (cast.lastError() != null) {
            sb.append('\n').append(getString(R.string.status_error, describe(this, cast.lastError())));
        }
        status.setText(sb);
        shizukuButton.setVisibility(granted ? View.GONE : View.VISIBLE);
        shizukuButton.setText(running ? R.string.button_grant_shizuku : R.string.button_open_shizuku);
        stopButton.setEnabled(dex.isActive());
        castStopButton.setEnabled(cast.isActive());
        touchpadButton.setVisibility(dex.onTv() ? View.VISIBLE : View.GONE);
    }

    private void onShizukuClicked() {
        if (!ShizukuLink.binderReady()) {
            Intent open = getPackageManager().getLaunchIntentForPackage(SHIZUKU_PACKAGE);
            if (open != null) {
                startActivity(open);
            } else {
                Toast.makeText(this, R.string.error_shizuku_missing, Toast.LENGTH_LONG).show();
            }
            return;
        }
        try {
            if (Shizuku.shouldShowRequestPermissionRationale()) {
                // Denied before: Shizuku no longer asks; it has to be allowed in the Shizuku app.
                Toast.makeText(this, R.string.error_shizuku_denied, Toast.LENGTH_LONG).show();
                return;
            }
            Shizuku.requestPermission(REQ_SHIZUKU);
        } catch (Throwable t) {
            Toast.makeText(this, t.toString(), Toast.LENGTH_LONG).show();
        }
    }

    private void requestTile(Class<?> tile, int label, int icon, int exists) {
        StatusBarManager sbm = getSystemService(StatusBarManager.class);
        sbm.requestAddTileService(new ComponentName(this, tile),
                getString(label), Icon.createWithResource(this, icon),
                getMainExecutor(), result -> {
                    if (result == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED) {
                        Toast.makeText(this, exists, Toast.LENGTH_SHORT).show();
                    }
                });
    }
}
