package com.stastyle.fdex;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.StatusBarManager;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.Icon;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.text.InputFilter;
import android.text.InputType;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.format.DateUtils;
import android.text.format.Formatter;
import android.text.style.ImageSpan;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.ProgressBar;
import android.widget.RadioGroup;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.util.List;

import rikka.shizuku.Shizuku;

/**
 * The main screen: a card with where DeX is and what to do next, the one-time Shizuku setup
 * while it is needed, a newer version when there is one, and the settings.
 */
public final class MainActivity extends Activity
        implements DexController.Listener, CastController.Listener, PcController.Listener, Updater.Listener {

    private static final String SHIZUKU_PACKAGE = "moe.shizuku.privileged.api";
    private static final String SHIZUKU_STORE = "https://play.google.com/store/apps/details?id=" + SHIZUKU_PACKAGE;
    private static final int REQ_SHIZUKU = 8;
    private static final int REQ_AUDIO = 9;
    private static final int REQ_INSTALL = 10;
    /** The desktop size segments, left to right (see {@link Hero#SEGMENT_LEVELS}). */
    private static final int[] SEGMENT_IDS = {
            R.id.density_tiny, R.id.density_small, R.id.density_normal, R.id.density_large};
    private static final int[] SEGMENT_HINTS = {
            R.string.density_hint_tiny, R.string.density_hint_small, R.string.density_hint_normal,
            R.string.density_hint_large};
    /** The resolution names, as in {@link Resolution#LINES}; Automatic's depends on the screen. */
    private static final int[] RESOLUTION_NAMES = {0, R.string.resolution_720, R.string.resolution_900,
            R.string.resolution_1080, R.string.resolution_1440, R.string.resolution_2160};

    private DexController dex;
    private CastController cast;
    private PcController pc;
    private Updater updater;
    private View setup;
    private View heroDot;
    private TextView heroStatus;
    private TextView heroTitle;
    private TextView heroPin;
    private TextView heroText;
    private TextView heroError;
    private Button heroPrimary;
    private Button heroSecondary;
    private Button heroThird;
    private Button heroLink;
    private TextView densityHint;
    private Switch separate;
    private TextView separateText;
    private TextView chipDex;
    private TextView chipCast;
    private View updateCard;
    private TextView updateTitle;
    private TextView updateText;
    private ProgressBar updateProgress;
    private TextView updateError;
    private Button updateNow;
    private Button updateWhatsNew;
    private Button updateLater;
    private TextView updatesText;
    private Button updatesAction;
    private View carSource;
    private Button carSourceAction;
    /** Sent to allow installing apps: what to install on coming back, if it was allowed. */
    private Runnable installWhenAllowed;

    private final Shizuku.OnBinderReceivedListener binderReceived = () -> {
        runOnUiThread(this::refresh);
        syncTiles();
    };
    private final Shizuku.OnBinderDeadListener binderDead = () -> runOnUiThread(this::refresh);
    private final Shizuku.OnRequestPermissionResultListener permissionResult =
            (code, result) -> runOnUiThread(this::refresh);
    private final SharedPreferences.OnSharedPreferenceChangeListener tilesChanged =
            (prefs, key) -> refresh();  // the setup step and the chips

    /** A user-facing line for a failure reason from a DexController, CastController or PcController {@code lastError()}. */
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
        if (reason.equals(PcController.SERVER_FAILED)) return c.getString(R.string.error_pc_server);
        if (reason.equals(PcController.IDLE)) return c.getString(R.string.error_pc_idle);
        if (reason.equals(Updater.CHECK_FAILED)) return c.getString(R.string.error_update_check);
        if (reason.equals(Updater.DOWNLOAD_FAILED)) return c.getString(R.string.error_update_download);
        if (reason.equals(Updater.BAD_FILE)) return c.getString(R.string.error_update_file);
        if (reason.equals(Updater.OTHER_SIGNER)) return c.getString(R.string.error_update_signer);
        if (reason.startsWith(Updater.INSTALL_FAILED)) {
            return c.getString(R.string.error_update_install,
                    reason.substring(Math.min(reason.length(), Updater.INSTALL_FAILED.length() + 2)));
        }
        return reason;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        dex = DexController.get(this);
        cast = CastController.get(this);
        pc = PcController.get(this);
        updater = Updater.get(this);
        setup = findViewById(R.id.setup);
        heroDot = findViewById(R.id.hero_dot);
        heroStatus = findViewById(R.id.hero_status);
        heroTitle = findViewById(R.id.hero_title);
        heroPin = findViewById(R.id.hero_pin);
        heroText = findViewById(R.id.hero_text);
        heroError = findViewById(R.id.hero_error);
        heroPrimary = findViewById(R.id.hero_primary);
        heroSecondary = findViewById(R.id.hero_secondary);
        heroThird = findViewById(R.id.hero_third);
        heroLink = findViewById(R.id.hero_link);
        densityHint = findViewById(R.id.density_hint);
        separate = findViewById(R.id.separate);
        separateText = findViewById(R.id.separate_text);
        chipDex = findViewById(R.id.chip_dex);
        chipCast = findViewById(R.id.chip_cast);
        updateCard = findViewById(R.id.update_card);
        updateTitle = findViewById(R.id.update_title);
        updateText = findViewById(R.id.update_text);
        updateProgress = findViewById(R.id.update_progress);
        updateError = findViewById(R.id.update_error);
        updateNow = findViewById(R.id.update_now);
        updateWhatsNew = findViewById(R.id.update_whats_new);
        updateLater = findViewById(R.id.update_later);
        updatesText = findViewById(R.id.updates_text);
        updatesAction = findViewById(R.id.updates_action);
        carSource = findViewById(R.id.car_source);
        carSourceAction = findViewById(R.id.car_source_action);

        setUpSteps();
        setUpUpdates();

        SharedPreferences castPrefs = CastController.prefs(this);
        Switch sound = findViewById(R.id.sound);
        sound.setChecked(castPrefs.getBoolean(CastController.PREF_AUDIO, true));
        sound.setOnCheckedChangeListener((b, on) -> {
            castPrefs.edit().putBoolean(CastController.PREF_AUDIO, on).apply();
            if (on && checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_AUDIO);
            }
            refresh();
        });
        findViewById(R.id.sound_row).setOnClickListener(v -> sound.toggle());

        separate.setChecked(castPrefs.getBoolean(CastController.PREF_DEX, true));
        separate.setOnCheckedChangeListener((b, on) -> castPrefs.edit().putBoolean(CastController.PREF_DEX, on).apply());
        findViewById(R.id.separate_row).setOnClickListener(v -> {
            if (separate.isEnabled()) separate.toggle();
        });

        Switch pcSound = findViewById(R.id.pc_sound);
        pcSound.setChecked(PcController.soundOn(this));
        pcSound.setOnCheckedChangeListener((b, on) -> {
            castPrefs.edit().putBoolean(PcController.PREF_SOUND, on).apply();
            PcController.get(this).soundChanged();
        });
        findViewById(R.id.pc_sound_row).setOnClickListener(v -> pcSound.toggle());
        Switch pcClip = findViewById(R.id.pc_clip);
        pcClip.setChecked(PcController.clipOn(this));
        pcClip.setOnCheckedChangeListener((b, on) -> {
            castPrefs.edit().putBoolean(PcController.PREF_CLIP, on).apply();
            PcController.get(this).clipChanged();
        });
        findViewById(R.id.pc_clip_row).setOnClickListener(v -> pcClip.toggle());
        findViewById(R.id.pc_lock_row).setOnClickListener(v -> editLockCode());
        setUpLockAfter();
        showLockSetting();

        RadioGroup density = findViewById(R.id.density);
        int segment = Hero.segment(Density.level(this));
        density.check(SEGMENT_IDS[segment]);
        densityHint.setText(SEGMENT_HINTS[segment]);
        density.setOnCheckedChangeListener((group, id) -> {
            for (int i = 0; i < SEGMENT_IDS.length; i++) {
                if (SEGMENT_IDS[i] != id) continue;
                Density.setLevel(this, Hero.SEGMENT_LEVELS[i]);
                densityHint.setText(SEGMENT_HINTS[i]);
            }
            dex.densityChanged();
        });
        setUpResolution(R.id.resolution_pc_row, R.id.resolution_pc, DexController.Where.PC);
        setUpResolution(R.id.resolution_tv_row, R.id.resolution_tv, DexController.Where.TV);
        setUpResolution(R.id.resolution_car_row, R.id.resolution_car, DexController.Where.CAR);

        chipDex.setOnClickListener(v -> requestTile(FdexTileService.class,
                R.string.tile_label, R.drawable.ic_tile, R.string.toast_tile_exists));
        chipCast.setOnClickListener(v -> requestTile(CastTileService.class,
                R.string.cast_tile_label, R.drawable.ic_cast, R.string.toast_cast_tile_exists));
        findViewById(R.id.help_row).setOnClickListener(v -> startActivity(new Intent(this, HelpActivity.class)));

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
        pc.addListener(this);
        updater.addListener(this);
        Tiles.prefs(this).registerOnSharedPreferenceChangeListener(tilesChanged);
        if (installWhenAllowed != null) {
            Runnable install = installWhenAllowed;
            installWhenAllowed = null;
            if (getPackageManager().canRequestPackageInstalls()) install.run();
        }
        updater.checkIfDue();
        refresh();
        showInstallConfirm();
        syncTiles();
    }

    /** Reads which tiles are in quick settings; the chips follow through {@link #tilesChanged}. */
    private void syncTiles() {
        Context app = getApplicationContext();
        new Thread(() -> Tiles.sync(app), "fdex-tiles").start();
    }

    @Override
    protected void onStop() {
        dex.removeListener(this);
        cast.removeListener(this);
        pc.removeListener(this);
        updater.removeListener(this);
        Tiles.prefs(this).unregisterOnSharedPreferenceChangeListener(tilesChanged);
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

    @Override
    public void onPcStateChanged(PcController.State state) {
        refresh();
    }

    @Override
    public void onUpdateChanged() {
        refreshUpdate();
        showInstallConfirm();
    }

    private void refresh() {
        boolean running = ShizukuLink.binderReady();
        boolean granted = ShizukuLink.granted();
        refreshSetup(running, granted);
        refreshHero(granted);
        separate.setEnabled(granted);
        separateText.setText(granted ? R.string.separate_text : R.string.separate_text_setup);
        refreshChips();
        refreshUpdate();
    }

    // ---- The top card ----

    private void refreshHero(boolean granted) {
        Hero.Mode mode = Hero.mode(dex.state(), dex.where(), cast.state(), pc.state(), pc.askingAbout() != null);
        String tv = castName();
        String pin = null;
        int dot;
        switch (mode) {
            case DEX_STARTING:
                dot = R.color.dot_busy;
                heroStatus.setText(R.string.hero_status_starting);
                heroTitle.setText(R.string.hero_starting_title);
                heroText.setText(R.string.hero_starting_text);
                break;
            case DEX_ON_PHONE:
                dot = R.color.dot_on;
                heroStatus.setText(R.string.hero_status_on_phone);
                heroTitle.setText(R.string.hero_phone_title);
                heroText.setText(R.string.hero_phone_text);
                break;
            case CONNECTING:
                dot = R.color.dot_busy;
                heroStatus.setText(R.string.hero_status_connecting);
                heroTitle.setText(getString(R.string.hero_connecting_title, tv));
                heroText.setText(R.string.hero_connecting_text);
                break;
            case DEX_ON_TV:
            case MIRRORING:
                dot = R.color.dot_on;
                heroStatus.setText(getString(CastController.audioWanted(this)
                        ? R.string.hero_status_casting_sound : R.string.hero_status_casting_quiet, VideoCapture.HEIGHT));
                boolean onTv = mode == Hero.Mode.DEX_ON_TV;
                heroTitle.setText(getString(onTv ? R.string.hero_tv_title : R.string.hero_mirror_title, tv));
                heroText.setText(onTv ? R.string.hero_tv_text : R.string.hero_mirror_text);
                break;
            case PC_WAITING:
                dot = R.color.dot_busy;
                heroStatus.setText(R.string.hero_status_pc_waiting);
                heroText.setText(R.string.hero_pc_waiting_text);
                List<String> urls = pc.urls();
                if (pc.locked()) {
                    heroTitle.setText(R.string.hero_pc_locked_title);
                    heroText.setText(R.string.pc_notif_locked_text);
                } else if (pc.port() == 0) {
                    heroTitle.setText(R.string.hero_pc_starting_title);
                } else if (urls.isEmpty()) {
                    heroTitle.setText(R.string.hero_pc_no_network_title);
                    heroText.setText(R.string.pc_no_network);
                } else {
                    heroTitle.setText(String.join("\n", urls));
                    pin = getString(R.string.hero_pc_pin, pc.pin());
                }
                break;
            case PC_ASKING:
                dot = R.color.dot_busy;
                heroStatus.setText(R.string.hero_status_pc_waiting);
                heroTitle.setText(getString(R.string.pc_ask_title, pc.askingAbout()));
                heroText.setText(R.string.hero_pc_asking_text);
                break;
            case DEX_ON_PC:
                dot = R.color.dot_on;
                heroStatus.setText(R.string.hero_status_pc_on);
                heroTitle.setText(getString(R.string.hero_pc_title, pc.computer()));
                heroText.setText(!pc.connected() ? R.string.hero_pc_dropped_text
                        : pc.computerLocked() ? R.string.hero_pc_screen_locked_text : R.string.hero_pc_text);
                break;
            case DEX_ON_CAR:
                dot = R.color.dot_on;
                heroStatus.setText(R.string.hero_status_car);
                heroTitle.setText(R.string.hero_car_title);
                heroText.setText(R.string.hero_car_text);
                break;
            default:
                dot = R.color.dot_off;
                heroStatus.setText(R.string.hero_status_off);
                heroTitle.setText(R.string.hero_idle_title);
                heroText.setText(granted ? R.string.hero_idle_text : R.string.hero_idle_text_setup);
        }
        heroDot.setBackgroundTintList(ColorStateList.valueOf(getColor(dot)));
        heroPin.setVisibility(pin == null ? View.GONE : View.VISIBLE);
        heroPin.setText(pin);

        // A failure stays on the card until something new starts.
        String error = mode == Hero.Mode.IDLE ? firstNonNull(cast.lastError(), pc.lastError(), dex.lastError()) : null;
        heroError.setVisibility(error == null ? View.GONE : View.VISIBLE);
        heroError.setText(describe(this, error));

        setUp(heroPrimary, Hero.primary(mode), mode, granted);
        setUp(heroSecondary, Hero.secondary(mode), mode, granted);
        setUp(heroThird, Hero.third(mode), mode, granted);
        setUp(heroLink, Hero.link(mode), mode, granted);
    }

    /** Shows {@code b} as the button for {@code action}, or hides it. */
    private void setUp(Button b, Hero.Action action, Hero.Mode mode, boolean granted) {
        b.setVisibility(action == Hero.Action.NONE ? View.GONE : View.VISIBLE);
        // DeX itself needs Shizuku, on this screen or on a computer.
        b.setEnabled(granted
                || action != Hero.Action.PC_START && (action != Hero.Action.OPEN_DEX || mode != Hero.Mode.IDLE));
        int icon = 0;
        CharSequence text;
        switch (action) {
            case OPEN_DEX:
                boolean back = mode == Hero.Mode.DEX_ON_PHONE;
                icon = back ? 0 : R.drawable.ic_phone;
                text = getString(back ? R.string.button_back_to_dex : R.string.button_on_this_screen);
                b.setOnClickListener(v -> startActivity(new Intent(this, DexActivity.class)));
                break;
            case CAST:
                if (mode == Hero.Mode.DEX_ON_PHONE) {
                    text = getString(R.string.button_move_to_tv);
                } else {
                    String last = lastTvName();
                    icon = R.drawable.ic_tv;
                    text = last == null ? getString(R.string.button_on_tv) : getString(R.string.button_on_tv_named, last);
                }
                b.setOnClickListener(v -> startActivity(CastActivity.intent(this, false)));
                break;
            case CHOOSE_TV:
                text = getString(R.string.button_another_device);
                b.setOnClickListener(v -> startActivity(CastActivity.intent(this, true)));
                break;
            case STOP_DEX:
                text = getString(R.string.button_stop_dex);
                b.setOnClickListener(v -> dex.stop());
                break;
            case TOUCHPAD:
                icon = R.drawable.ic_touchpad;
                text = getString(R.string.button_touchpad);
                b.setOnClickListener(v -> startActivity(TouchpadActivity.intent(this)));
                break;
            case STOP_CAST:
                text = getString(mode == Hero.Mode.CONNECTING ? R.string.button_cancel : R.string.button_stop_casting);
                b.setOnClickListener(v -> cast.stop());
                break;
            case PC_START:
                boolean move = mode == Hero.Mode.DEX_ON_PHONE;
                icon = move ? 0 : R.drawable.ic_computer;
                text = getString(move ? R.string.button_move_to_computer : R.string.button_on_computer);
                b.setOnClickListener(v -> pc.start());
                break;
            case PC_ALLOW:
                text = getString(R.string.pc_allow);
                b.setOnClickListener(v -> pc.answer(true));
                break;
            case PC_DENY:
                text = getString(R.string.pc_deny);
                b.setOnClickListener(v -> pc.answer(false));
                break;
            case STOP_PC:
                text = getString(R.string.button_stop_pc);
                b.setOnClickListener(v -> pc.stop());
                break;
            default:
                return;
        }
        b.setText(icon == 0 ? text : withIcon(b, icon, text));
        b.setContentDescription(text);
    }

    /** {@code text} after {@code icon} in the button's text colour, centred together on the button. */
    private CharSequence withIcon(Button b, int icon, CharSequence text) {
        Drawable d = getDrawable(icon).mutate();
        int size = Math.round(b.getTextSize() * 1.25f);
        d.setBounds(0, 0, size, size);
        d.setTint(b.getTextColors().getColorForState(
                b.isEnabled() ? new int[]{android.R.attr.state_enabled} : new int[0], b.getCurrentTextColor()));
        SpannableStringBuilder s = new SpannableStringBuilder("  ").append(text);
        s.setSpan(new ImageSpan(d, ImageSpan.ALIGN_CENTER), 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return s;
    }

    /** The Chromecast being cast to, by name. */
    private String castName() {
        String name = cast.deviceName();
        return name == null || name.isEmpty() ? getString(R.string.the_tv) : name;
    }

    /** The name of the Chromecast cast to last, if a name is known for it. */
    private String lastTvName() {
        SharedPreferences p = CastController.prefs(this);
        return Hero.deviceName(p.getString(CastController.PREF_NAME, null), p.getString(CastController.PREF_HOST, null));
    }

    private static String firstNonNull(String... all) {
        for (String s : all) {
            if (s != null) return s;
        }
        return null;
    }

    // ---- Setup ----

    private void setUpSteps() {
        ((TextView) findViewById(R.id.step_running).findViewById(R.id.step_text)).setText(R.string.setup_step_running);
        ((TextView) findViewById(R.id.step_allow).findViewById(R.id.step_text)).setText(R.string.setup_step_allow);
        ((TextView) findViewById(R.id.step_tile).findViewById(R.id.step_text)).setText(R.string.setup_step_tile);
        findViewById(R.id.step_running).findViewById(R.id.step_action).setOnClickListener(v -> openShizuku());
        findViewById(R.id.step_allow).findViewById(R.id.step_action).setOnClickListener(v -> allowInShizuku());
        findViewById(R.id.step_tile).findViewById(R.id.step_action).setOnClickListener(v -> requestTile(
                FdexTileService.class, R.string.tile_label, R.drawable.ic_tile, R.string.toast_tile_exists));
    }

    private void refreshSetup(boolean running, boolean granted) {
        setup.setVisibility(granted ? View.GONE : View.VISIBLE);
        if (granted) return;
        boolean installed = shizukuInstalled();
        step(R.id.step_running, 1, running, installed ? R.string.setup_open : R.string.setup_get, true);
        step(R.id.step_allow, 2, false, R.string.setup_allow, running);
        step(R.id.step_tile, 3, Tiles.added(this, FdexTileService.class), R.string.setup_add, true);
    }

    private void step(int id, int number, boolean done, int action, boolean enabled) {
        View row = findViewById(id);
        TextView n = row.findViewById(R.id.step_number);
        n.setText(done ? "✓" : String.valueOf(number));
        n.setBackgroundResource(done ? R.drawable.step_done : R.drawable.step_todo);
        n.setTextColor(getColor(done ? R.color.on_primary : R.color.warning_text));
        n.setContentDescription(done ? getString(R.string.step_done) : null);
        Button b = row.findViewById(R.id.step_action);
        b.setVisibility(done ? View.GONE : View.VISIBLE);
        b.setText(action);
        b.setEnabled(enabled);
    }

    private boolean shizukuInstalled() {
        try {
            getPackageManager().getPackageInfo(SHIZUKU_PACKAGE, 0);
            return true;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    private void openShizuku() {
        Intent open = getPackageManager().getLaunchIntentForPackage(SHIZUKU_PACKAGE);
        try {
            startActivity(open != null ? open : new Intent(Intent.ACTION_VIEW, Uri.parse(SHIZUKU_STORE)));
        } catch (ActivityNotFoundException e) {
            Toast.makeText(this, R.string.error_shizuku_missing, Toast.LENGTH_LONG).show();
        }
    }

    private void allowInShizuku() {
        if (!ShizukuLink.binderReady()) {
            openShizuku();
            return;
        }
        try {
            if (Shizuku.shouldShowRequestPermissionRationale()) {
                // Denied before: Shizuku no longer asks; it has to be allowed in the Shizuku app.
                Toast.makeText(this, R.string.error_shizuku_denied, Toast.LENGTH_LONG).show();
                openShizuku();
                return;
            }
            Shizuku.requestPermission(REQ_SHIZUKU);
        } catch (Throwable t) {
            Toast.makeText(this, t.toString(), Toast.LENGTH_LONG).show();
        }
    }

    // ---- Updates ----

    private void setUpUpdates() {
        updateNow.setOnClickListener(v -> update());
        updateLater.setOnClickListener(v -> updater.later());
        updateWhatsNew.setOnClickListener(v -> {
            Updater.Release r = updater.available();
            if (r == null) return;
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(r.page)));
            } catch (ActivityNotFoundException ignored) {
            }
        });
        updatesAction.setOnClickListener(v -> {
            if (updater.available() != null) update();
            else updater.check(true);
        });
        findViewById(R.id.updates_row).setOnClickListener(v -> {
            if (updatesAction.getVisibility() == View.VISIBLE) updatesAction.performClick();
        });
        carSourceAction.setOnClickListener(v -> whenAllowed(updater::reinstallFromPlay));
    }

    private void refreshUpdate() {
        Updater.Release r = updater.available();
        Updater.State state = updater.state();
        boolean busy = state == Updater.State.DOWNLOADING || state == Updater.State.INSTALLING;
        String error = updater.lastError() == null ? null : describe(this, updater.lastError());
        String progress = state == Updater.State.DOWNLOADING
                ? getString(R.string.update_downloading, updater.progress())
                : state == Updater.State.INSTALLING ? getString(R.string.update_installing) : null;

        // The card: until the update is installed or put off, and while it is on its way.
        boolean card = r != null && (busy || error != null || updater.offered());
        updateCard.setVisibility(card ? View.VISIBLE : View.GONE);
        if (card) {
            updateTitle.setText(getString(R.string.update_title, r.name));
            updateText.setText(progress != null ? progress
                    : getString(R.string.update_text, Formatter.formatShortFileSize(this, r.size)));
            updateProgress.setVisibility(state == Updater.State.DOWNLOADING ? View.VISIBLE : View.GONE);
            updateProgress.setProgress(updater.progress());
            updateError.setVisibility(error == null ? View.GONE : View.VISIBLE);
            updateError.setText(error);
            updateNow.setEnabled(state == Updater.State.IDLE || state == Updater.State.INSTALLING);
            updateWhatsNew.setVisibility(r.page.isEmpty() ? View.GONE : View.VISIBLE);
            updateLater.setVisibility(busy ? View.GONE : View.VISIBLE);
        }

        // The settings row.
        String text;
        boolean failed = false;
        if (state == Updater.State.CHECKING) {
            text = getString(R.string.updates_checking);
        } else if (progress != null) {
            text = progress;
        } else if (error != null && !card) {
            text = error;
            failed = true;
        } else if (r != null) {
            text = getString(R.string.updates_available, r.name);
        } else if (updater.checkedAt() == 0) {
            text = getString(R.string.updates_never);
        } else {
            text = getString(R.string.updates_current, DateUtils.getRelativeTimeSpanString(
                    updater.checkedAt(), System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS));
        }
        updatesText.setText(text);
        updatesText.setTextColor(getColor(failed ? R.color.error : R.color.text_secondary));
        updatesAction.setVisibility(state == Updater.State.IDLE ? View.VISIBLE : View.GONE);
        updatesAction.setText(r != null ? R.string.update_now : R.string.updates_check);

        // Android Auto lists F-Dex only when Android records Play as its installer.
        carSource.setVisibility(updater.fromPlay() ? View.GONE : View.VISIBLE);
        carSourceAction.setEnabled(state == Updater.State.IDLE || state == Updater.State.INSTALLING);
    }

    /** Downloads the update and installs it, once Android lets F-Dex install apps. */
    private void update() {
        whenAllowed(updater::install);
    }

    /** Runs {@code install} now if Android lets F-Dex install apps; else once the user allows it. */
    private void whenAllowed(Runnable install) {
        if (getPackageManager().canRequestPackageInstalls()) {
            install.run();
            return;
        }
        installWhenAllowed = install;
        Toast.makeText(this, R.string.update_allow, Toast.LENGTH_LONG).show();
        startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:" + getPackageName())));
    }

    /** Android's "Update this app?" screen, when its installer waits for the user. */
    private void showInstallConfirm() {
        Intent confirm = updater.takeConfirm();
        if (confirm == null) return;
        try {
            startActivityForResult(confirm, REQ_INSTALL);
        } catch (ActivityNotFoundException e) {
            updater.installFailed(e.getMessage());
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        if (requestCode == REQ_INSTALL) {
            updater.installResult(resultCode, data);
            return;
        }
        super.onActivityResult(requestCode, resultCode, data);
    }

    // ---- Quick-settings buttons ----

    private void refreshChips() {
        chip(chipDex, R.string.tile_label, Tiles.added(this, FdexTileService.class));
        chip(chipCast, R.string.cast_tile_label, Tiles.added(this, CastTileService.class));
    }

    private void chip(TextView chip, int label, boolean added) {
        String name = getString(label);
        chip.setText(getString(added ? R.string.chip_added : R.string.chip_add, name));
        chip.setContentDescription(getString(added ? R.string.chip_added_description : R.string.chip_add_description, name));
        chip.setBackgroundResource(added ? R.drawable.chip_on : R.drawable.chip_add);
        chip.setTextColor(getColor(added ? R.color.chip_on_text : R.color.primary));
    }

    /** The lock code of DeX on a computer: set twice, saved only as a hash; or turned off. */
    private void editLockCode() {
        EditText code = lockField(R.string.pc_lock_hint);
        EditText again = lockField(R.string.pc_lock_again_hint);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = Math.round(24 * getResources().getDisplayMetrics().density);
        box.setPadding(pad, pad / 2, pad, 0);
        box.addView(code);
        box.addView(again);
        AlertDialog.Builder b = new AlertDialog.Builder(this)
                .setIcon(R.drawable.ic_lock)
                .setTitle(R.string.pc_lock_title)
                .setMessage(R.string.pc_lock_message)
                .setView(box)
                .setPositiveButton(R.string.pc_lock_save, null)
                .setNegativeButton(android.R.string.cancel, null);
        if (PcLock.isSet(this)) b.setNeutralButton(R.string.pc_lock_turn_off, (d, w) -> setLockCode(null));
        AlertDialog dialog = b.create();
        dialog.setOnShowListener(d -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String c = code.getText().toString();
            if (!PcLock.valid(c)) {
                code.setError(getString(R.string.pc_lock_invalid));
                code.requestFocus();
                return;
            }
            if (!c.equals(again.getText().toString())) {
                again.setError(getString(R.string.pc_lock_mismatch));
                again.requestFocus();
                return;
            }
            setLockCode(c);
            dialog.dismiss();
        }));
        dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
        dialog.show();
        code.requestFocus();
    }

    private EditText lockField(int hint) {
        EditText e = new EditText(this);
        e.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        e.setFilters(new InputFilter[]{new InputFilter.LengthFilter(PcLock.MAX_DIGITS)});
        e.setHint(hint);
        e.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        return e;
    }

    private void setLockCode(String code) {
        PcLock.setCode(this, code);
        Toast.makeText(this, code != null ? R.string.pc_lock_saved : R.string.pc_lock_removed, Toast.LENGTH_SHORT).show();
        showLockSetting();
        PcController.get(this).lockChanged();
    }

    /** "Lock after": a tap offers the minutes. */
    private void setUpLockAfter() {
        TextView value = findViewById(R.id.pc_lock_after);
        findViewById(R.id.pc_lock_after_row).setOnClickListener(v -> {
            if (!PcLock.isSet(this)) {
                editLockCode();
                return;
            }
            PopupMenu menu = new PopupMenu(this, value);
            Menu items = menu.getMenu();
            for (int minutes : PcLock.MINUTES) {
                items.add(Menu.NONE, minutes, Menu.NONE, getString(R.string.pc_lock_after_value, minutes));
            }
            items.setGroupCheckable(Menu.NONE, true, true);
            MenuItem current = items.findItem(PcLock.minutes(this));
            if (current != null) current.setChecked(true);
            menu.setOnMenuItemClickListener(item -> {
                PcLock.setMinutes(this, item.getItemId());
                showLockSetting();
                PcController.get(this).lockChanged();
                return true;
            });
            menu.show();
        });
    }

    private void showLockSetting() {
        boolean on = PcLock.isSet(this);
        TextView lock = findViewById(R.id.pc_lock);
        lock.setText(on ? R.string.pc_lock_on : R.string.pc_lock_off);
        TextView after = findViewById(R.id.pc_lock_after);
        after.setText(on ? getString(R.string.pc_lock_after_value, PcLock.minutes(this))
                : getString(R.string.pc_lock_after_off));
        findViewById(R.id.pc_lock_after_row).setAlpha(on ? 1f : 0.5f);
    }

    /** A resolution row: it shows the choice for {@code where}, and a tap offers them all. */
    private void setUpResolution(int rowId, int valueId, DexController.Where where) {
        TextView value = findViewById(valueId);
        value.setText(resolutionName(where, Resolution.lines(this, where)));
        findViewById(rowId).setOnClickListener(v -> {
            PopupMenu menu = new PopupMenu(this, value);
            Menu items = menu.getMenu();
            for (int lines : Resolution.LINES) {
                // On the TV, Automatic is 1080p already.
                if (where == DexController.Where.TV && lines == VideoCapture.HEIGHT) continue;
                items.add(Menu.NONE, lines, Menu.NONE, resolutionName(where, lines));
            }
            items.setGroupCheckable(Menu.NONE, true, true);
            MenuItem current = items.findItem(Resolution.lines(this, where));
            if (current != null) current.setChecked(true);
            menu.setOnMenuItemClickListener(item -> {
                Resolution.setLines(this, where, item.getItemId());
                value.setText(resolutionName(where, item.getItemId()));
                dex.densityChanged();
                return true;
            });
            menu.show();
        });
    }

    private String resolutionName(DexController.Where where, int lines) {
        for (int i = 1; i < Resolution.LINES.length; i++) {
            if (Resolution.LINES[i] == lines) return getString(RESOLUTION_NAMES[i]);
        }
        switch (where) {
            case PC:
                return getString(R.string.resolution_auto_pc);
            case TV:
                return getString(R.string.resolution_auto_tv);
            default:
                return getString(R.string.resolution_auto_car);
        }
    }

    private void requestTile(Class<?> tile, int label, int icon, int exists) {
        StatusBarManager sbm = getSystemService(StatusBarManager.class);
        sbm.requestAddTileService(new ComponentName(this, tile),
                getString(label), Icon.createWithResource(this, icon),
                getMainExecutor(), result -> {
                    if (result == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED) {
                        Tiles.setAdded(this, tile, true);
                        Toast.makeText(this, exists, Toast.LENGTH_SHORT).show();
                    } else if (result == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED) {
                        Tiles.setAdded(this, tile, true);
                    }
                });
    }
}
