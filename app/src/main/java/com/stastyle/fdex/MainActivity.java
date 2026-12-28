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
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.Icon;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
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
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.ProgressBar;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import rikka.shizuku.Shizuku;

/**
 * The main screen. Folded, one column at a time: home (start here, or pick another screen), the
 * page of one place, the settings, or the session. Open, two panes: the places (or the session)
 * on the left, and the page of the one chosen on the right. The one-time Shizuku setup and a
 * newer version show at the top of home while they are needed.
 */
public final class MainActivity extends Activity
        implements DexController.Listener, CastController.Listener, PcController.Listener, Updater.Listener {

    private static final String SHIZUKU_PACKAGE = "moe.shizuku.privileged.api";
    private static final String SHIZUKU_STORE = "https://play.google.com/store/apps/details?id=" + SHIZUKU_PACKAGE;
    private static final int REQ_SHIZUKU = 8;
    private static final int REQ_AUDIO = 9;
    private static final int REQ_INSTALL = 10;
    /** From this width on, two panes. */
    private static final int WIDE_DP = 600;
    /** A second tap on a start within this long is the same tap. */
    private static final long LAUNCH_GAP_MS = 1500;
    private static final String KEY_SELECTED = "selected";
    private static final String KEY_PAGE = "page";
    private static final String KEY_SETTINGS = "settings";
    private static final String KEY_SESSION_SETTINGS = "session_settings";
    private static final String KEY_WIDE = "wide";
    /** The screen picked when F-Dex opens, a {@link Hero.Place} name; This screen if unset. */
    private static final String PREF_DEFAULT_PLACE = "default_place";
    /** The screens F-Dex can open on, as the Default screen menu lists them. */
    private static final Hero.Place[] DEFAULT_PLACES = {Hero.Place.PHONE, Hero.Place.TV, Hero.Place.PC};
    /** The desktop size segments, left to right (see {@link Hero#SEGMENT_LEVELS}). */
    private static final int[] SEGMENT_IDS = {
            R.id.density_tiny, R.id.density_small, R.id.density_normal, R.id.density_large};
    private static final int[] SEGMENT_NAMES = {
            R.string.density_tiny, R.string.density_small, R.string.density_normal, R.string.density_large};
    /** The resolution names, as in {@link Resolution#LINES}; Automatic's depends on the screen. */
    private static final int[] RESOLUTION_NAMES = {0, R.string.resolution_720, R.string.resolution_900,
            R.string.resolution_1080, R.string.resolution_1440, R.string.resolution_2160};
    private static final int[] PAGES = {
            R.id.page_phone, R.id.page_tv, R.id.page_pc, R.id.page_other, R.id.page_settings};

    /** Whether the TV chosen last answers. */
    private enum Receiver { NONE, CHECKING, READY, MISSING }

    private DexController dex;
    private CastController cast;
    private PcController pc;
    private Updater updater;
    private SharedPreferences castPrefs;

    private boolean wide;
    /** The place picked: ticked on the open phone; folded, the page last opened. */
    private Hero.Place selected = Hero.Place.PHONE;
    /** Folded: the page of {@link #selected} instead of home. */
    private boolean pageOpen;
    private boolean settingsOpen;
    /** Folded: the session's settings instead of the session. */
    private boolean sessionSettings;
    /** The mode shown last; null before the first. */
    private Hero.Mode lastMode;
    private int shownPage;
    private Receiver receiver = Receiver.NONE;
    /** Counts the receiver checks; the answer of one that is no longer the latest is dropped. */
    private int receiverCheck;
    private long lastLaunch;
    /** True while the desktop size choices are set from the saved one, not by the user. */
    private boolean showingDensity;
    /** When the session shown began (elapsedRealtime). */
    private long elapsedBase;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable tick = this::tick;
    /** Sent to allow installing apps: what to install on coming back, if it was allowed. */
    private Runnable installWhenAllowed;

    private View back;
    private View logo;
    private View settingsButton;
    private TextView headerTitle;
    private View homeScroll;
    private View sessionScroll;
    private View paneDivider;
    private ScrollView detailScroll;
    private TextView detailTitle;

    private View setup;
    private DesktopArt homeArt;
    private View homeCaption;
    private Button homeStart;
    private View homeNote;
    private TextView homeSection;
    private View destPhone;
    private View destTv;
    private View destPc;
    private Button destOther;

    private View sessionDot;
    private TextView sessionStatus;
    private TextView sessionTitle;
    private TextView sessionText;
    private TextView sessionError;
    private DesktopArt sessionArt;
    private View sessionPinCard;
    private TextView sessionUrls;
    private TextView sessionPin;
    private View sessionTime;
    private TextView sessionElapsed;
    private View sessionDetails;
    private View detailDisplay;
    private View detailResolution;
    private View detailDesktop;
    private View detailStream;
    private View detailAudio;
    private View detailSize;
    private Button sessionPrimary;
    private Button sessionSecondary;
    private Button sessionThird;
    private Button sessionSettingsButton;
    private Button sessionEnd;
    private View sessionOther;

    private final List<RadioGroup> densityGroups = new ArrayList<>();
    private final List<DesktopArt> densityArts = new ArrayList<>();
    private View settingsDensity;
    private Button phoneStart;
    private View phoneNote;

    private DesktopArt tvArt;
    private TextView tvExplain;
    private View tvReceiver;
    private View tvSeparate;
    private Switch tvSeparateSwitch;
    private View tvResolution;
    private TextView tvNote;
    private Button tvStart;

    private View pcHelp;
    private View pcResolution;
    private View pcLock;
    private View pcLockAfter;
    private View pcNote;
    private Button pcStart;

    private View carResolution;
    private View defaultPlaceRow;
    private View carSource;
    private Button carSourceAction;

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
    private View updatesRow;
    private TextView updatesText;
    private Button updatesAction;

    private final Shizuku.OnBinderReceivedListener binderReceived = () -> {
        runOnUiThread(this::refresh);
        syncTiles();
    };
    private final Shizuku.OnBinderDeadListener binderDead = () -> runOnUiThread(this::refresh);
    private final Shizuku.OnRequestPermissionResultListener permissionResult =
            (code, result) -> runOnUiThread(this::refresh);
    private final SharedPreferences.OnSharedPreferenceChangeListener tilesChanged =
            (prefs, key) -> refresh();  // the setup step and the chips
    private final SharedPreferences.OnSharedPreferenceChangeListener castPrefsChanged = (prefs, key) -> {
        if (CastController.PREF_HOST.equals(key)) checkReceiver();
        refresh();
    };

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
        castPrefs = CastController.prefs(this);

        wide = getResources().getConfiguration().screenWidthDp >= WIDE_DP;
        selected = defaultPlace();
        if (savedInstanceState != null) {
            try {
                selected = Hero.Place.valueOf(savedInstanceState.getString(KEY_SELECTED, selected.name()));
            } catch (IllegalArgumentException ignored) {
            }
            pageOpen = savedInstanceState.getBoolean(KEY_PAGE);
            settingsOpen = savedInstanceState.getBoolean(KEY_SETTINGS);
            sessionSettings = savedInstanceState.getBoolean(KEY_SESSION_SETTINGS);
            // Folded from open: the place ticked there opens as its page.
            if (savedInstanceState.getBoolean(KEY_WIDE, wide) && !wide) pageOpen = selected != Hero.Place.PHONE;
        } else {
            // Folded, another default screen opens as its page.
            pageOpen = !wide && selected != Hero.Place.PHONE;
        }

        findViews();
        setUpHeader();
        setUpSteps();
        setUpUpdates();
        setUpHome();
        setUpSession();
        setUpDensity(findViewById(R.id.page_phone), DesktopArt.FOLDABLE);
        setUpDensity(settingsDensity, DesktopArt.SCREEN);
        densityArts.add(homeArt);
        showDensity(false);
        setUpTvPage();
        setUpPcPage();
        setUpOtherPage();
        setUpSettingsPage();

        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1);
        }
        Shizuku.addBinderReceivedListenerSticky(binderReceived);
        Shizuku.addBinderDeadListener(binderDead);
        Shizuku.addRequestPermissionResultListener(permissionResult);
    }

    private void findViews() {
        back = findViewById(R.id.back);
        logo = findViewById(R.id.logo);
        settingsButton = findViewById(R.id.settings);
        headerTitle = findViewById(R.id.header_title);
        homeScroll = findViewById(R.id.home_scroll);
        sessionScroll = findViewById(R.id.session_scroll);
        paneDivider = findViewById(R.id.pane_divider);
        detailScroll = findViewById(R.id.detail_scroll);
        detailTitle = findViewById(R.id.detail_title);

        setup = findViewById(R.id.setup);
        homeArt = findViewById(R.id.home_art);
        homeCaption = findViewById(R.id.home_caption);
        homeStart = findViewById(R.id.home_start);
        homeNote = findViewById(R.id.home_note);
        homeSection = findViewById(R.id.home_section);
        destPhone = findViewById(R.id.dest_phone);
        destTv = findViewById(R.id.dest_tv);
        destPc = findViewById(R.id.dest_pc);
        destOther = findViewById(R.id.dest_other);

        sessionDot = findViewById(R.id.session_dot);
        sessionStatus = findViewById(R.id.session_status);
        sessionTitle = findViewById(R.id.session_title);
        sessionText = findViewById(R.id.session_text);
        sessionError = findViewById(R.id.session_error);
        sessionArt = findViewById(R.id.session_art);
        sessionPinCard = findViewById(R.id.session_pin_card);
        sessionUrls = findViewById(R.id.session_urls);
        sessionPin = findViewById(R.id.session_pin);
        sessionTime = findViewById(R.id.session_time);
        sessionElapsed = findViewById(R.id.session_elapsed);
        sessionDetails = findViewById(R.id.session_details);
        detailDisplay = findViewById(R.id.detail_display);
        detailResolution = findViewById(R.id.detail_resolution);
        detailDesktop = findViewById(R.id.detail_desktop);
        detailStream = findViewById(R.id.detail_stream);
        detailAudio = findViewById(R.id.detail_audio);
        detailSize = findViewById(R.id.detail_size);
        sessionPrimary = findViewById(R.id.session_primary);
        sessionSecondary = findViewById(R.id.session_secondary);
        sessionThird = findViewById(R.id.session_third);
        sessionSettingsButton = findViewById(R.id.session_settings);
        sessionEnd = findViewById(R.id.session_end);
        sessionOther = findViewById(R.id.session_other);

        settingsDensity = findViewById(R.id.settings_density);
        phoneStart = findViewById(R.id.phone_start);
        phoneNote = findViewById(R.id.phone_note);

        tvArt = findViewById(R.id.tv_art);
        tvExplain = findViewById(R.id.tv_explain);
        tvReceiver = findViewById(R.id.tv_receiver);
        tvSeparate = findViewById(R.id.tv_separate);
        tvResolution = findViewById(R.id.tv_resolution);
        tvNote = findViewById(R.id.tv_note);
        tvStart = findViewById(R.id.tv_start);

        pcHelp = findViewById(R.id.pc_help_card);
        pcResolution = findViewById(R.id.pc_resolution);
        pcLock = findViewById(R.id.pc_lock);
        pcLockAfter = findViewById(R.id.pc_lock_after);
        pcNote = findViewById(R.id.pc_note);
        pcStart = findViewById(R.id.pc_start);

        carResolution = findViewById(R.id.car_resolution);
        carSource = findViewById(R.id.car_source);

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
        updatesRow = findViewById(R.id.updates);
        updatesText = updatesRow.findViewById(R.id.row_text);
        updatesAction = updatesRow.findViewById(R.id.row_button);
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putString(KEY_SELECTED, selected.name());
        out.putBoolean(KEY_PAGE, pageOpen);
        out.putBoolean(KEY_SETTINGS, settingsOpen);
        out.putBoolean(KEY_SESSION_SETTINGS, sessionSettings);
        out.putBoolean(KEY_WIDE, wide);
    }

    @Override
    protected void onStart() {
        super.onStart();
        dex.addListener(this);
        cast.addListener(this);
        pc.addListener(this);
        updater.addListener(this);
        Tiles.prefs(this).registerOnSharedPreferenceChangeListener(tilesChanged);
        castPrefs.registerOnSharedPreferenceChangeListener(castPrefsChanged);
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

    @Override
    protected void onResume() {
        super.onResume();
        // Also back from choosing a TV: the same one again may answer now.
        checkReceiver();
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
        castPrefs.unregisterOnSharedPreferenceChangeListener(castPrefsChanged);
        handler.removeCallbacks(tick);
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
        if (state == CastController.State.OFF) checkReceiver();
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

    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        if (!goBack()) super.onBackPressed();
    }

    /** Closes the settings, a page, or a failure; false if there is nothing to close. */
    private boolean goBack() {
        Hero.Mode mode = mode();
        if (settingsOpen) {
            settingsOpen = false;
        } else if (!wide && Hero.place(mode) != null && sessionSettings) {
            sessionSettings = false;
        } else if (!wide && Hero.place(mode) == null && failure() == null && pageOpen) {
            pageOpen = false;
        } else if (Hero.place(mode) == null && failure() != null) {
            clearErrors();
        } else {
            return false;
        }
        refresh();
        return true;
    }

    private Hero.Mode mode() {
        return Hero.mode(dex.state(), dex.where(), cast.state(), pc.state(), pc.askingAbout() != null);
    }

    /** The last failure, while nothing runs; null if none. */
    private String failure() {
        return firstNonNull(cast.lastError(), pc.lastError(), dex.lastError());
    }

    /** Where the last failure was. */
    private Hero.Place failedPlace() {
        if (cast.lastError() != null) return Hero.Place.TV;
        if (pc.lastError() != null) return Hero.Place.PC;
        return dex.where() == DexController.Where.CAR ? Hero.Place.OTHER : Hero.Place.PHONE;
    }

    private void clearErrors() {
        cast.clearError();
        pc.clearError();
        dex.clearError();
    }

    private void refresh() {
        boolean granted = ShizukuLink.granted();
        Hero.Mode mode = mode();
        if (lastMode == Hero.Mode.IDLE && mode != Hero.Mode.IDLE) started();
        lastMode = mode;
        Hero.Place live = Hero.place(mode);
        // A failure stays until something starts, or the user moves on.
        String error = live == null ? failure() : null;
        Hero.Place failed = error == null ? null : failedPlace();
        Hero.Place shown = live != null ? live : failed;
        if (shown == null || wide) sessionSettings = false;

        refreshSetup(ShizukuLink.binderReady(), granted);
        refreshPanes(live, shown);
        refreshHome(granted);
        if (shown != null) {
            refreshSession(mode, live, failed, error, granted);
        } else {
            handler.removeCallbacks(tick);
        }
        refreshPhonePage(live, granted);
        refreshTvPage(live, granted);
        refreshPcPage(live, granted);
        refreshOtherPage();
        refreshChips();
        refreshUpdate();
    }

    /** Something began to run: older failures elsewhere are past, and the session shows. */
    private void started() {
        if (cast.state() == CastController.State.OFF) cast.clearError();
        if (pc.state() == PcController.State.OFF) pc.clearError();
        if (dex.state() == DexController.State.OFF) dex.clearError();
        pageOpen = false;
    }

    /** Runs {@code start} unless a start was just tapped. */
    private boolean launching() {
        long now = SystemClock.elapsedRealtime();
        if (now - lastLaunch < LAUNCH_GAP_MS) return false;
        lastLaunch = now;
        return true;
    }

    /** Starts DeX at {@code place}: on this screen, on the TV chosen, or for a computer. */
    private void start(Hero.Place place) {
        if (!launching()) return;
        clearErrors();
        switch (place) {
            case PHONE:
                startActivity(new Intent(this, DexActivity.class));
                break;
            case TV:
                startActivity(CastActivity.intent(this, false));
                break;
            case PC:
                pc.start();
                break;
            default:
                return;
        }
        refresh();
    }

    // ---- Panes ----

    private void setUpHeader() {
        back.setOnClickListener(v -> goBack());
        settingsButton.setOnClickListener(v -> {
            settingsOpen = !settingsOpen;
            refresh();
        });
    }

    private void refreshPanes(Hero.Place live, Hero.Place shown) {
        Hero.Place place = shown != null ? shown : selected;
        boolean page = wide || settingsOpen || (shown != null ? sessionSettings : pageOpen);
        boolean column = wide || !page;  // home or the session shows too
        homeScroll.setVisibility(shown == null && column ? View.VISIBLE : View.GONE);
        sessionScroll.setVisibility(shown != null && column ? View.VISIBLE : View.GONE);
        paneDivider.setVisibility(wide ? View.VISIBLE : View.GONE);
        detailScroll.setVisibility(page ? View.VISIBLE : View.GONE);

        int pageId = settingsOpen ? R.id.page_settings : pageId(place);
        for (int id : PAGES) findViewById(id).setVisibility(id == pageId ? View.VISIBLE : View.GONE);
        if (pageId != shownPage) {
            shownPage = pageId;
            detailScroll.scrollTo(0, 0);
        }
        // Open, the desktop size is on This screen; folded, it is in the settings.
        settingsDensity.setVisibility(wide ? View.GONE : View.VISIBLE);

        String title = getString(settingsOpen ? R.string.settings_title
                : live != null ? R.string.page_session_settings : pageTitle(place));
        detailTitle.setVisibility(wide ? View.VISIBLE : View.GONE);
        detailTitle.setText(title);
        boolean sub = !wide && page;
        headerTitle.setText(sub ? title : getString(R.string.app_name));
        boolean canClose = sub || wide && settingsOpen;
        back.setVisibility(canClose ? View.VISIBLE : View.GONE);
        logo.setVisibility(canClose ? View.GONE : View.VISIBLE);
        settingsButton.setVisibility(settingsOpen && !wide ? View.GONE : View.VISIBLE);
        settingsButton.setSelected(settingsOpen);
    }

    private static int pageId(Hero.Place place) {
        switch (place) {
            case TV:
                return R.id.page_tv;
            case PC:
                return R.id.page_pc;
            case OTHER:
                return R.id.page_other;
            default:
                return R.id.page_phone;
        }
    }

    /** The place's name, as on home. */
    private static int destName(Hero.Place place) {
        switch (place) {
            case TV:
                return R.string.dest_tv;
            case PC:
                return R.string.dest_pc;
            default:
                return R.string.dest_phone;
        }
    }

    private static int pageTitle(Hero.Place place) {
        switch (place) {
            case TV:
                return R.string.page_tv_title;
            case PC:
                return R.string.page_pc_title;
            case OTHER:
                return R.string.page_other_title;
            default:
                return R.string.dest_phone;
        }
    }

    // ---- Home ----

    private void setUpHome() {
        homeArt.setMode(DesktopArt.FOLDABLE);
        homeStart.setOnClickListener(v -> start(Hero.Place.PHONE));
        setUpDest(destPhone, R.drawable.ic_phone, R.string.dest_phone, R.string.dest_phone_text, Hero.Place.PHONE);
        setUpDest(destTv, R.drawable.ic_tv, R.string.dest_tv, R.string.dest_tv_text, Hero.Place.TV);
        setUpDest(destPc, R.drawable.ic_computer, R.string.dest_pc, R.string.dest_pc_text, Hero.Place.PC);
        destOther.setOnClickListener(v -> open(Hero.Place.OTHER));
    }

    private void setUpDest(View row, int icon, int title, int text, Hero.Place place) {
        ((ImageView) row.findViewById(R.id.dest_icon)).setImageResource(icon);
        ((TextView) row.findViewById(R.id.dest_title)).setText(title);
        ((TextView) row.findViewById(R.id.dest_text)).setText(text);
        row.setOnClickListener(v -> open(place));
    }

    /** Open: ticks {@code place} and shows its page beside. Folded: opens its page. */
    private void open(Hero.Place place) {
        selected = place;
        settingsOpen = false;
        if (!wide) pageOpen = true;
        refresh();
    }

    private void refreshHome(boolean granted) {
        int folded = wide ? View.GONE : View.VISIBLE;
        homeArt.setVisibility(folded);
        homeCaption.setVisibility(folded);
        homeStart.setVisibility(folded);
        homeStart.setEnabled(granted);
        homeNote.setVisibility(!wide && !granted ? View.VISIBLE : View.GONE);
        homeSection.setText(wide ? R.string.section_where : R.string.section_other_screen);
        destPhone.setVisibility(wide ? View.VISIBLE : View.GONE);
        markDest(destPhone, Hero.Place.PHONE);
        markDest(destTv, Hero.Place.TV);
        markDest(destPc, Hero.Place.PC);
        boolean other = wide && !settingsOpen && selected == Hero.Place.OTHER;
        destOther.setSelected(other);
        destOther.setStateDescription(other ? getString(R.string.dest_selected) : null);
    }

    /** Open, the place picked has a tick; else every place has an arrow to its page. */
    private void markDest(View row, Hero.Place place) {
        boolean on = wide && !settingsOpen && selected == place;
        row.setSelected(on);
        row.setStateDescription(on ? getString(R.string.dest_selected) : null);
        ImageView end = row.findViewById(R.id.dest_end);
        end.setImageResource(on ? R.drawable.ic_check : R.drawable.ic_chevron);
        end.setImageTintList(ColorStateList.valueOf(getColor(on ? R.color.primary : R.color.text_secondary)));
    }

    // ---- The session ----

    private void setUpSession() {
        sessionArt.setMostOfScreen(0.22f);
        detailLabel(detailDisplay, R.string.detail_display);
        detailLabel(detailResolution, R.string.detail_resolution);
        detailLabel(detailDesktop, R.string.detail_desktop);
        detailLabel(detailStream, R.string.detail_stream);
        detailLabel(detailAudio, R.string.detail_audio);
        detailLabel(detailSize, R.string.detail_size);
        String settingsText = getString(R.string.session_settings);
        sessionSettingsButton.setText(withIcon(sessionSettingsButton, R.drawable.ic_tune, settingsText));
        sessionSettingsButton.setContentDescription(settingsText);
        sessionSettingsButton.setOnClickListener(v -> {
            sessionSettings = true;
            refresh();
        });
        sessionOther.setOnClickListener(v -> {
            clearErrors();
            pageOpen = false;
            refresh();
        });
    }

    private void refreshSession(Hero.Mode mode, Hero.Place live, Hero.Place failed, String error, boolean granted) {
        boolean failure = live == null;
        Hero.Place place = failure ? failed : live;
        boolean connected = Hero.connected(mode);
        int dot = R.color.dot_busy;
        int status;
        CharSequence title;
        CharSequence text = null;
        if (failure) {
            dot = R.color.error;
            status = Hero.disconnected(error) ? R.string.session_disconnected : R.string.session_failed;
            title = placeName(place);
            if (place == Hero.Place.PHONE) text = getString(R.string.session_failed_phone);
        } else {
            status = connected ? R.string.session_connected : R.string.session_starting;
            switch (mode) {
                case DEX_STARTING:
                    title = getString(R.string.dest_phone);
                    text = getString(R.string.hero_starting_text);
                    break;
                case DEX_ON_PHONE:
                    title = getString(R.string.dest_phone);
                    text = getString(R.string.hero_phone_text);
                    break;
                case CONNECTING:
                    status = R.string.session_connecting;
                    title = castName();
                    text = getString(R.string.hero_connecting_text);
                    break;
                case DEX_ON_TV:
                    title = castName();
                    text = getString(R.string.hero_tv_text);
                    break;
                case MIRRORING:
                    title = castName();
                    text = getString(R.string.hero_mirror_text);
                    break;
                case PC_WAITING:
                    status = pc.locked() ? R.string.session_locked : R.string.session_waiting;
                    title = getString(R.string.dest_pc);
                    text = getString(pc.locked() ? R.string.pc_notif_locked_text
                            : pc.port() > 0 && pc.urls().isEmpty() ? R.string.pc_no_network
                            : R.string.hero_pc_waiting_text);
                    break;
                case PC_ASKING:
                    status = R.string.session_asking;
                    title = getString(R.string.pc_ask_title, pc.askingAbout());
                    text = getString(R.string.hero_pc_asking_text);
                    break;
                case DEX_ON_PC:
                    if (!pc.connected()) status = R.string.session_reconnecting;
                    String computer = pc.computer();
                    title = computer == null || computer.isEmpty() ? getString(R.string.dest_pc) : computer;
                    text = getString(!pc.connected() ? R.string.hero_pc_dropped_text
                            : pc.computerLocked() ? R.string.hero_pc_screen_locked_text : R.string.hero_pc_text);
                    break;
                default:  // DEX_ON_CAR
                    title = getString(R.string.session_car);
                    text = getString(R.string.hero_car_text);
            }
            if (status == R.string.session_connected) dot = R.color.dot_on;
        }
        sessionDot.setBackgroundTintList(ColorStateList.valueOf(getColor(dot)));
        sessionStatus.setText(status);
        sessionTitle.setText(title);
        sessionText.setText(text);
        sessionText.setVisibility(text == null ? View.GONE : View.VISIBLE);
        sessionError.setVisibility(failure ? View.VISIBLE : View.GONE);
        sessionError.setText(describe(this, error));

        // What to type on the computer.
        List<String> urls = mode == Hero.Mode.PC_WAITING ? pc.urls() : List.of();
        boolean pin = mode == Hero.Mode.PC_WAITING && !pc.locked() && pc.port() > 0 && !urls.isEmpty();
        sessionPinCard.setVisibility(pin ? View.VISIBLE : View.GONE);
        if (pin) {
            sessionUrls.setText(String.join("\n", urls));
            String digits = pc.pin();
            sessionPin.setText(digits);
            sessionPin.setContentDescription(digits == null ? null : digits.replace("", " ").trim());
        }
        int art = art(place, mode);
        sessionArt.setVisibility(pin ? View.GONE : View.VISIBLE);
        sessionArt.setMode(art);
        sessionArt.setLevel(Density.level(this), false);
        sessionArt.setContentDescription(getString(artDescription(art)));

        // How long, and what it is.
        long since = failure ? 0 : since(place);
        boolean time = connected && since > 0;
        sessionTime.setVisibility(time ? View.VISIBLE : View.GONE);
        handler.removeCallbacks(tick);
        if (time) {
            elapsedBase = since;
            tick();
        }
        sessionDetails.setVisibility(failure ? View.GONE : View.VISIBLE);
        if (!failure) refreshDetails(mode, place);

        // What to do.
        if (failure) {
            boolean again = place != Hero.Place.OTHER;
            String retry = getString(Hero.disconnected(error) ? R.string.session_reconnect : R.string.session_retry);
            sessionPrimary.setVisibility(again ? View.VISIBLE : View.GONE);
            sessionPrimary.setText(retry);
            sessionPrimary.setContentDescription(retry);
            sessionPrimary.setEnabled(place == Hero.Place.TV || granted);
            sessionPrimary.setOnClickListener(v -> start(place));
            sessionSecondary.setVisibility(View.GONE);
            sessionThird.setVisibility(View.GONE);
            sessionSettingsButton.setVisibility(View.GONE);
            sessionEnd.setVisibility(View.GONE);
            sessionOther.setVisibility(View.VISIBLE);
            return;
        }
        setUp(sessionPrimary, Hero.primary(mode), mode, granted);
        setUp(sessionSecondary, Hero.secondary(mode), mode, granted);
        setUp(sessionThird, Hero.third(mode), mode, granted);
        sessionSettingsButton.setVisibility(wide ? View.GONE : View.VISIBLE);
        sessionOther.setVisibility(View.GONE);
        Hero.Action end = Hero.end(mode);
        sessionEnd.setVisibility(end == Hero.Action.NONE ? View.GONE : View.VISIBLE);
        String endText = getString(connected ? R.string.session_end : R.string.button_cancel);
        sessionEnd.setText(connected ? withIcon(sessionEnd, R.drawable.ic_stop, endText) : endText);
        sessionEnd.setContentDescription(endText);
        sessionEnd.setOnClickListener(v -> {
            switch (end) {
                case STOP_DEX:
                    dex.stop();
                    break;
                case STOP_CAST:
                    cast.stop();
                    break;
                case STOP_PC:
                    pc.stop();
                    break;
                default:
            }
        });
    }

    /** The session's facts; each says whether it is a setting or measured now. */
    private void refreshDetails(Hero.Mode mode, Hero.Place place) {
        boolean connected = Hero.connected(mode);
        boolean mirror = mode == Hero.Mode.MIRRORING
                || mode == Hero.Mode.CONNECTING && !wantsSeparate();
        String display;
        switch (place) {
            case TV:
                display = getString(mirror ? R.string.detail_display_mirror : R.string.detail_display_separate);
                break;
            case PC:
                display = getString(R.string.detail_display_pc);
                break;
            case OTHER:
                display = getString(R.string.detail_display_car);
                break;
            default:
                display = getString(R.string.detail_display_phone);
        }
        detail(detailDisplay, display, mode == Hero.Mode.CONNECTING ? R.string.caption_setting : 0);

        DexController.Where where = where(place);
        detail(detailResolution, where == null || mirror ? null : resolutionValue(where), R.string.caption_setting);

        int[] size = connected && !mirror ? dex.shownSize() : null;
        detail(detailDesktop, size == null ? null : getString(R.string.detail_desktop_value, size[0], size[1], size[2]),
                R.string.caption_measured);

        detail(detailStream, place == Hero.Place.TV && connected ? getString(R.string.detail_stream_value) : null,
                R.string.caption_fixed);

        String audio = null;
        int audioCaption = R.string.caption_measured;
        if (place == Hero.Place.TV && connected) {
            audio = getString(cast.sound() ? R.string.detail_audio_tv : R.string.detail_audio_phone);
        } else if (mode == Hero.Mode.DEX_ON_PC) {
            audio = getString(pc.soundThere() ? R.string.detail_audio_pc : R.string.detail_audio_phone);
        } else if (place == Hero.Place.PHONE) {
            audio = getString(R.string.detail_audio_phone);
            audioCaption = 0;
        }
        detail(detailAudio, audio, audioCaption);

        detail(detailSize, mirror ? null : getString(SEGMENT_NAMES[Hero.segment(Density.level(this))]),
                R.string.caption_setting);
    }

    private static void detailLabel(View row, int label) {
        ((TextView) row.findViewById(R.id.detail_label)).setText(label);
    }

    /** Shows {@code value} on the row, with its caption if any; hides the row for null. */
    private void detail(View row, CharSequence value, int caption) {
        row.setVisibility(value == null ? View.GONE : View.VISIBLE);
        if (value == null) return;
        ((TextView) row.findViewById(R.id.detail_value)).setText(value);
        TextView c = row.findViewById(R.id.detail_caption);
        c.setVisibility(caption == 0 ? View.GONE : View.VISIBLE);
        if (caption != 0) c.setText(caption);
    }

    /** The elapsed time, each second; the measured facts follow along. */
    private void tick() {
        long ms = Math.max(0, SystemClock.elapsedRealtime() - elapsedBase);
        long s = ms / 1000;
        sessionElapsed.setText(String.format(Locale.ROOT, "%02d:%02d:%02d", s / 3600, s / 60 % 60, s % 60));
        sessionElapsed.setContentDescription(DateUtils.formatElapsedTime(s));
        Hero.Place place = lastMode == null ? null : Hero.place(lastMode);
        if (place != null) refreshDetails(lastMode, place);
        handler.postDelayed(tick, 1000 - ms % 1000);
    }

    /** When the session at {@code place} began (elapsedRealtime); 0 if unknown. */
    private long since(Hero.Place place) {
        switch (place) {
            case TV:
                return cast.since();
            case PC:
                return pc.since();
            default:
                return dex.since();
        }
    }

    private static DexController.Where where(Hero.Place place) {
        switch (place) {
            case TV:
                return DexController.Where.TV;
            case PC:
                return DexController.Where.PC;
            case OTHER:
                return DexController.Where.CAR;
            default:
                return null;
        }
    }

    /** The drawing of {@code place}, as it is in {@code mode}. */
    private int art(Hero.Place place, Hero.Mode mode) {
        switch (place) {
            case TV:
                return mode == Hero.Mode.DEX_ON_TV || mode != Hero.Mode.MIRRORING && wantsSeparate()
                        ? DesktopArt.TV_SEPARATE : DesktopArt.TV_MIRROR;
            case PC:
                return DesktopArt.LAPTOP;
            case OTHER:
                return DesktopArt.CAR;
            default:
                return DesktopArt.FOLDABLE;
        }
    }

    private static int artDescription(int art) {
        switch (art) {
            case DesktopArt.TV_SEPARATE:
                return R.string.tv_art_separate_description;
            case DesktopArt.TV_MIRROR:
                return R.string.tv_art_mirror_description;
            case DesktopArt.LAPTOP:
                return R.string.pc_art_description;
            case DesktopArt.CAR:
                return R.string.other_art_description;
            default:
                return R.string.home_art_description;
        }
    }

    /** A separate desktop on the TV: asked for, and Shizuku lets F-Dex make one. */
    private boolean wantsSeparate() {
        return castPrefs.getBoolean(CastController.PREF_DEX, true) && ShizukuLink.granted();
    }

    private String placeName(Hero.Place place) {
        switch (place) {
            case TV:
                String last = lastTvName();
                return last == null ? getString(R.string.the_tv) : last;
            case PC:
                return getString(R.string.dest_pc);
            case OTHER:
                return getString(R.string.session_car);
            default:
                return getString(R.string.dest_phone);
        }
    }

    /** Shows {@code b} as the button for {@code action}, or hides it. */
    private void setUp(Button b, Hero.Action action, Hero.Mode mode, boolean granted) {
        b.setVisibility(action == Hero.Action.NONE ? View.GONE : View.VISIBLE);
        // DeX on a computer needs Shizuku.
        b.setEnabled(granted || action != Hero.Action.PC_START);
        int icon = 0;
        CharSequence text;
        switch (action) {
            case OPEN_DEX:
                text = getString(R.string.button_back_to_dex);
                b.setOnClickListener(v -> startActivity(new Intent(this, DexActivity.class)));
                break;
            case CAST:
                icon = R.drawable.ic_tv;
                text = getString(R.string.button_move_to_tv);
                b.setOnClickListener(v -> {
                    if (launching()) startActivity(CastActivity.intent(this, false));
                });
                break;
            case TOUCHPAD:
                icon = R.drawable.ic_touchpad;
                text = getString(R.string.button_touchpad);
                b.setOnClickListener(v -> startActivity(TouchpadActivity.intent(this)));
                break;
            case PC_START:
                icon = R.drawable.ic_computer;
                text = getString(R.string.button_move_to_computer);
                b.setOnClickListener(v -> {
                    if (launching()) pc.start();
                });
                break;
            case PC_ALLOW:
                text = getString(R.string.pc_allow);
                b.setOnClickListener(v -> pc.answer(true));
                break;
            case PC_DENY:
                text = getString(R.string.pc_deny);
                b.setOnClickListener(v -> pc.answer(false));
                break;
            case STOP_DEX:
                text = getString(R.string.button_stop_dex);
                b.setOnClickListener(v -> dex.stop());
                break;
            case STOP_CAST:
                text = getString(mode == Hero.Mode.CONNECTING ? R.string.button_cancel : R.string.button_stop_casting);
                b.setOnClickListener(v -> cast.stop());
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
        SpannableStringBuilder s = new SpannableStringBuilder("  ").append(text);
        s.setSpan(new ImageSpan(d, ImageSpan.ALIGN_CENTER), 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return s;
    }

    /** The Chromecast being cast to, by name. */
    private String castName() {
        String name = cast.deviceName();
        return name == null || name.isEmpty() ? getString(R.string.the_tv) : name;
    }

    /** The name of the Chromecast chosen last, if a name is known for it. */
    private String lastTvName() {
        return Hero.deviceName(castPrefs.getString(CastController.PREF_NAME, null),
                castPrefs.getString(CastController.PREF_HOST, null));
    }

    private static String firstNonNull(String... all) {
        for (String s : all) {
            if (s != null) return s;
        }
        return null;
    }

    // ---- Rows ----

    /** A row_value or row_switch row, with its icon and title. */
    private View row(int id, int icon, int title) {
        View row = findViewById(id);
        ((ImageView) row.findViewById(R.id.row_icon)).setImageResource(icon);
        ((TextView) row.findViewById(R.id.row_title)).setText(title);
        return row;
    }

    /** A row that only tells: no tap, no arrow; read out as one. */
    private View infoRow(int id, int icon, int title) {
        View row = row(id, icon, title);
        row.findViewById(R.id.row_end).setVisibility(View.GONE);
        row.setScreenReaderFocusable(true);
        return row;
    }

    /** A card folded to its title: a tap shows or hides {@code body}, and brings it into view. */
    private void foldedCard(int rowId, int title, int bodyId) {
        View row = row(rowId, R.drawable.ic_info, title);
        View body = findViewById(bodyId);
        View arrow = row.findViewById(R.id.row_end);
        Runnable show = () -> {
            boolean open = body.getVisibility() == View.VISIBLE;
            arrow.setRotation(open ? 180 : 0);
            row.setStateDescription(getString(open ? R.string.card_open : R.string.card_closed));
        };
        row.setOnClickListener(v -> {
            boolean open = body.getVisibility() != View.VISIBLE;
            body.setVisibility(open ? View.VISIBLE : View.GONE);
            show.run();
            if (open) body.post(() -> body.requestRectangleOnScreen(
                    new Rect(0, 0, body.getWidth(), body.getHeight()), false));
        });
        show.run();
    }

    private static void setRowTitle(View row, CharSequence title) {
        ((TextView) row.findViewById(R.id.row_title)).setText(title);
    }

    private static void setRowText(View row, CharSequence text) {
        TextView t = row.findViewById(R.id.row_text);
        t.setText(text);
        t.setVisibility(text == null || text.length() == 0 ? View.GONE : View.VISIBLE);
    }

    /** A switch row for a saved setting; a tap anywhere on it flips the switch. */
    private Switch switchRow(int id, int icon, int title, int text, boolean on,
                             CompoundButton.OnCheckedChangeListener changed) {
        View row = row(id, icon, title);
        setRowText(row, getString(text));
        Switch s = row.findViewById(R.id.row_switch);
        s.setChecked(on);
        s.setOnCheckedChangeListener(changed);
        row.setOnClickListener(v -> {
            if (s.isEnabled()) s.toggle();
        });
        return s;
    }

    /** A resolution row: it shows the choice for {@code where}, and a tap offers them all. */
    private View resolutionRow(int id, int icon, int title, DexController.Where where) {
        View row = row(id, icon, title);
        row.setOnClickListener(v -> {
            PopupMenu menu = new PopupMenu(this, row.findViewById(R.id.row_end));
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
                dex.densityChanged();
                refresh();
                return true;
            });
            menu.show();
        });
        return row;
    }

    /** The resolution chosen for {@code where}, short. */
    private String resolutionValue(DexController.Where where) {
        int lines = Resolution.lines(this, where);
        if (where == DexController.Where.TV && automatic(lines)) return getString(R.string.resolution_auto_short_tv);
        return resolutionName(where, lines);
    }

    private static boolean automatic(int lines) {
        for (int i = 1; i < Resolution.LINES.length; i++) {
            if (Resolution.LINES[i] == lines) return false;
        }
        return true;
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

    // ---- The desktop size ----

    /** The desktop size in {@code page}: its drawing and its choices. */
    private void setUpDensity(View page, int art) {
        DesktopArt a = page.findViewById(R.id.density_art);
        a.setMode(art);
        densityArts.add(a);
        RadioGroup group = page.findViewById(R.id.density);
        densityGroups.add(group);
        group.setOnCheckedChangeListener((g, id) -> {
            if (showingDensity) return;
            for (int i = 0; i < SEGMENT_IDS.length; i++) {
                if (SEGMENT_IDS[i] == id) Density.setLevel(this, Hero.SEGMENT_LEVELS[i]);
            }
            dex.densityChanged();
            showDensity(true);
            refresh();
        });
    }

    /** Every desktop size choice and drawing, at the saved size. */
    private void showDensity(boolean animate) {
        int level = Density.level(this);
        int segment = Hero.segment(level);
        showingDensity = true;
        for (RadioGroup g : densityGroups) {
            if (g.getCheckedRadioButtonId() != SEGMENT_IDS[segment]) g.check(SEGMENT_IDS[segment]);
        }
        showingDensity = false;
        String description = getString(R.string.density_preview_description, getString(SEGMENT_NAMES[segment]));
        for (DesktopArt a : densityArts) {
            a.setLevel(level, animate);
            if (a != homeArt) a.setContentDescription(description);
        }
    }

    // ---- This screen ----

    private void refreshPhonePage(Hero.Place live, boolean granted) {
        boolean session = live == Hero.Place.PHONE;
        phoneStart.setOnClickListener(v -> start(Hero.Place.PHONE));
        phoneStart.setVisibility(session ? View.GONE : View.VISIBLE);
        phoneStart.setEnabled(granted);
        phoneNote.setVisibility(!session && !granted ? View.VISIBLE : View.GONE);
    }

    // ---- The TV ----

    private void setUpTvPage() {
        tvReceiver = row(R.id.tv_receiver, R.drawable.ic_cast, R.string.tv_receiver_none);
        ((ImageView) tvReceiver.findViewById(R.id.row_end)).setImageResource(R.drawable.ic_chevron);
        tvReceiver.setOnClickListener(v -> startActivity(CastActivity.pick(this)));

        tvSeparateSwitch = switchRow(R.id.tv_separate, R.drawable.ic_devices, R.string.tv_separate_title,
                R.string.tv_separate_text, castPrefs.getBoolean(CastController.PREF_DEX, true),
                (b, on) -> castPrefs.edit().putBoolean(CastController.PREF_DEX, on).apply());
        switchRow(R.id.tv_audio, R.drawable.ic_volume, R.string.tv_audio_title, R.string.tv_audio_text,
                castPrefs.getBoolean(CastController.PREF_AUDIO, true), (b, on) -> {
                    castPrefs.edit().putBoolean(CastController.PREF_AUDIO, on).apply();
                    if (on && checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                        requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_AUDIO);
                    }
                });
        resolutionRow(R.id.tv_resolution, R.drawable.ic_resolution, R.string.resolution_title, DexController.Where.TV);
        foldedCard(R.id.tv_help, R.string.tv_help_title, R.id.tv_explain);
        tvStart.setOnClickListener(v -> start(Hero.Place.TV));
    }

    /** Checks in the background that the TV chosen last answers; Start waits for it. */
    private void checkReceiver() {
        String host = castPrefs.getString(CastController.PREF_HOST, null);
        int check = ++receiverCheck;
        if (host == null || host.isEmpty()) {
            receiver = Receiver.NONE;
            refresh();
            return;
        }
        if (cast.state() != CastController.State.OFF) return;  // in use: it answers the cast
        if (receiver != Receiver.READY) receiver = Receiver.CHECKING;
        refresh();
        new Thread(() -> {
            boolean answers = CastDiscovery.answers(host);
            runOnUiThread(() -> {
                if (check != receiverCheck || isDestroyed()) return;
                receiver = answers ? Receiver.READY : Receiver.MISSING;
                refresh();
            });
        }, "fdex-receiver").start();
    }

    private void refreshTvPage(Hero.Place live, boolean granted) {
        boolean session = live == Hero.Place.TV;
        boolean separate = castPrefs.getBoolean(CastController.PREF_DEX, true) && granted;
        int art = separate ? DesktopArt.TV_SEPARATE : DesktopArt.TV_MIRROR;
        tvArt.setMode(art);
        tvArt.setContentDescription(getString(artDescription(art)));
        tvExplain.setText(separate ? R.string.tv_explain_separate : R.string.tv_explain_mirror);

        String name = lastTvName();
        setRowTitle(tvReceiver, name == null ? getString(R.string.tv_receiver_none)
                : getString(R.string.tv_receiver_named, name));
        int state;
        if (session) {
            state = R.string.tv_receiver_busy;
        } else if (name == null || receiver == Receiver.NONE) {
            state = R.string.tv_receiver_none_text;
        } else if (receiver == Receiver.READY) {
            state = R.string.tv_receiver_ready;
        } else if (receiver == Receiver.MISSING) {
            state = R.string.tv_receiver_missing;
        } else {
            state = R.string.tv_receiver_checking;
        }
        setRowText(tvReceiver, getString(state));
        tvReceiver.setEnabled(!session);
        tvReceiver.findViewById(R.id.row_end).setVisibility(session ? View.INVISIBLE : View.VISIBLE);

        tvSeparateSwitch.setEnabled(granted);
        setRowText(tvSeparate, getString(granted ? R.string.tv_separate_text : R.string.tv_separate_needs_setup));
        setRowText(tvResolution, resolutionValue(DexController.Where.TV));

        int note = session ? R.string.tv_next_time : name == null ? R.string.tv_choose_first : 0;
        tvNote.setVisibility(note == 0 ? View.GONE : View.VISIBLE);
        if (note != 0) tvNote.setText(note);
        tvStart.setVisibility(session ? View.GONE : View.VISIBLE);
        tvStart.setEnabled(receiver == Receiver.READY);
    }

    // ---- A computer ----

    private void setUpPcPage() {
        DesktopArt art = findViewById(R.id.pc_art);
        art.setMode(DesktopArt.LAPTOP);
        art.setLevel(Density.level(this), false);
        int[] steps = {R.id.pc_step_1, R.id.pc_step_2, R.id.pc_step_3, R.id.pc_step_4};
        int[] texts = {R.string.pc_step_1, R.string.pc_step_2, R.string.pc_step_3, R.string.pc_step_4};
        for (int i = 0; i < steps.length; i++) {
            View step = findViewById(steps[i]);
            ((TextView) step.findViewById(R.id.step_number)).setText(String.valueOf(i + 1));
            ((TextView) step.findViewById(R.id.step_text)).setText(texts[i]);
        }
        foldedCard(R.id.pc_help, R.string.pc_steps_section, R.id.pc_steps);
        resolutionRow(R.id.pc_resolution, R.drawable.ic_resolution, R.string.resolution_title, DexController.Where.PC);
        switchRow(R.id.pc_audio, R.drawable.ic_volume, R.string.pc_audio_title, R.string.pc_audio_text,
                PcController.soundOn(this), (b, on) -> {
                    castPrefs.edit().putBoolean(PcController.PREF_SOUND, on).apply();
                    pc.soundChanged();
                });
        switchRow(R.id.pc_clip, R.drawable.ic_clipboard, R.string.pc_clip_title, R.string.pc_clip_short,
                PcController.clipOn(this), (b, on) -> {
                    castPrefs.edit().putBoolean(PcController.PREF_CLIP, on).apply();
                    pc.clipChanged();
                });
        row(R.id.pc_lock, R.drawable.ic_lock, R.string.pc_lock_code_title).setOnClickListener(v -> editLockCode());
        ((ImageView) pcLock.findViewById(R.id.row_end)).setImageResource(R.drawable.ic_chevron);
        setUpLockAfter();
        showLockSetting();
        pcStart.setOnClickListener(v -> start(Hero.Place.PC));
    }

    private void refreshPcPage(Hero.Place live, boolean granted) {
        boolean session = live == Hero.Place.PC;
        pcHelp.setVisibility(session ? View.GONE : View.VISIBLE);
        setRowText(pcResolution, resolutionValue(DexController.Where.PC));
        pcNote.setVisibility(!session && !granted ? View.VISIBLE : View.GONE);
        pcStart.setVisibility(session ? View.GONE : View.VISIBLE);
        pcStart.setEnabled(granted);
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
        pc.lockChanged();
    }

    /** The idle timeout: a tap offers the minutes, once there is a lock code. */
    private void setUpLockAfter() {
        row(R.id.pc_lock_after, R.drawable.ic_timer, R.string.pc_lock_after_short).setOnClickListener(v -> {
            if (!PcLock.isSet(this)) {
                editLockCode();
                return;
            }
            PopupMenu menu = new PopupMenu(this, pcLockAfter.findViewById(R.id.row_end));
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
                pc.lockChanged();
                return true;
            });
            menu.show();
        });
    }

    private void showLockSetting() {
        boolean on = PcLock.isSet(this);
        setRowText(pcLock, getString(on ? R.string.pc_lock_on : R.string.pc_lock_off));
        setRowText(pcLockAfter, on ? getString(R.string.pc_lock_after_value, PcLock.minutes(this))
                : getString(R.string.pc_lock_after_off));
        pcLockAfter.setAlpha(on ? 1f : 0.5f);
    }

    // ---- Other devices ----

    private void setUpOtherPage() {
        DesktopArt art = findViewById(R.id.other_art);
        art.setMode(DesktopArt.CAR);
        art.setLevel(Density.level(this), false);
        resolutionRow(R.id.car_resolution, R.drawable.ic_car, R.string.resolution_car_title, DexController.Where.CAR);
        View source = infoRow(R.id.car_source_row, R.drawable.ic_play, R.string.car_source_title);
        source.setScreenReaderFocusable(false);
        setRowText(source, getString(R.string.car_source_text));
        carSourceAction = source.findViewById(R.id.row_button);
        carSourceAction.setVisibility(View.VISIBLE);
        carSourceAction.setText(R.string.car_source_action);
        carSourceAction.setOnClickListener(v -> whenAllowed(updater::reinstallFromPlay));
        foldedCard(R.id.other_help, R.string.other_help_title, R.id.other_how);
    }

    private void refreshOtherPage() {
        setRowText(carResolution, resolutionValue(DexController.Where.CAR));
    }

    // ---- Settings ----

    private void setUpSettingsPage() {
        chipDex.setOnClickListener(v -> requestTile(FdexTileService.class,
                R.string.tile_label, R.drawable.ic_tile, R.string.toast_tile_exists));
        chipCast.setOnClickListener(v -> requestTile(CastTileService.class,
                R.string.cast_tile_label, R.drawable.ic_cast, R.string.toast_cast_tile_exists));

        setUpDefaultPlace();

        row(R.id.updates, R.drawable.ic_update, R.string.updates_title);
        updatesRow.findViewById(R.id.row_end).setVisibility(View.GONE);
        updatesRow.setOnClickListener(v -> {
            if (updatesAction.getVisibility() == View.VISIBLE) updatesAction.performClick();
        });

        View help = row(R.id.help, R.drawable.ic_info, R.string.help_row);
        setRowText(help, null);
        ((ImageView) help.findViewById(R.id.row_end)).setImageResource(R.drawable.ic_chevron);
        help.setOnClickListener(v -> startActivity(new Intent(this, HelpActivity.class)));

        View version = infoRow(R.id.version, R.drawable.ic_logo, R.string.settings_version_title);
        setRowText(version, BuildConfig.VERSION_NAME);
    }

    /** The screen F-Dex opens on: a tap offers them, and picks the one chosen now too. */
    private void setUpDefaultPlace() {
        defaultPlaceRow = row(R.id.default_place, R.drawable.ic_home, R.string.default_place_title);
        defaultPlaceRow.setOnClickListener(v -> {
            PopupMenu menu = new PopupMenu(this, defaultPlaceRow.findViewById(R.id.row_end));
            Menu items = menu.getMenu();
            for (Hero.Place place : DEFAULT_PLACES) {
                items.add(Menu.NONE, place.ordinal(), Menu.NONE, destName(place));
            }
            items.setGroupCheckable(Menu.NONE, true, true);
            items.findItem(defaultPlace().ordinal()).setChecked(true);
            menu.setOnMenuItemClickListener(item -> {
                Hero.Place place = Hero.Place.values()[item.getItemId()];
                castPrefs.edit().putString(PREF_DEFAULT_PLACE, place.name()).apply();
                selected = place;
                showDefaultPlace();
                return true;
            });
            menu.show();
        });
        showDefaultPlace();
    }

    private void showDefaultPlace() {
        setRowText(defaultPlaceRow, getString(R.string.default_place_value, getString(destName(defaultPlace()))));
    }

    /** The screen picked when F-Dex opens. */
    private Hero.Place defaultPlace() {
        String name = castPrefs.getString(PREF_DEFAULT_PLACE, null);
        for (Hero.Place place : DEFAULT_PLACES) {
            if (place.name().equals(name)) return place;
        }
        return Hero.Place.PHONE;
    }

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
}
