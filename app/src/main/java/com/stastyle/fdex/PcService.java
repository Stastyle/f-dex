package com.stastyle.fdex;

import android.app.KeyguardManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.drawable.Icon;
import android.net.wifi.WifiManager;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.util.Log;

/**
 * Keeps DeX on a computer running while the phone is in a pocket, and shows it: the ongoing
 * notification says the server waits (with the address and PIN, hidden on the lock screen) or
 * that a computer sees and controls DeX, with Stop; a second, urgent one asks the user to allow a
 * computer. Holds the CPU and the Wi-Fi awake while the server runs, and checks every minute
 * whether it was left on with the phone locked.
 */
public final class PcService extends Service implements PcController.Listener {

    static final String ACTION_START = "com.stastyle.fdex.action.PC";
    static final String ACTION_STOP = "com.stastyle.fdex.action.PC_STOP";
    static final String ACTION_ALLOW = "com.stastyle.fdex.action.PC_ALLOW";
    static final String ACTION_DENY = "com.stastyle.fdex.action.PC_DENY";
    private static final String CHANNEL = "pc";
    private static final String CHANNEL_ASK = "pc_requests";
    private static final int NOTIFICATION_ID = 3;
    private static final int ASK_ID = 4;
    private static final long CHECK_MS = 60_000;
    private static final String TAG = FdexDisplayService.TAG;

    static void start(Context context) {
        context.startForegroundService(new Intent(context, PcService.class).setAction(ACTION_START));
    }

    private static PendingIntent action(Context context, String action, int code) {
        return PendingIntent.getService(context, code,
                new Intent(context, PcService.class).setAction(action), PendingIntent.FLAG_IMMUTABLE);
    }

    static PendingIntent stopIntent(Context context) {
        return action(context, ACTION_STOP, 3);
    }

    /** Asks the user whether the computer at {@code address} may control DeX. */
    static void ask(Context context, String address) {
        NotificationManager nm = context.getSystemService(NotificationManager.class);
        createChannels(context, nm);
        PendingIntent open = PendingIntent.getActivity(context, 4, PcAllowActivity.intent(context),
                PendingIntent.FLAG_IMMUTABLE);
        Notification n = new Notification.Builder(context, CHANNEL_ASK)
                .setSmallIcon(R.drawable.ic_computer)
                .setContentTitle(context.getString(R.string.pc_ask_title, address))
                .setContentText(context.getString(R.string.pc_ask_text))
                .setContentIntent(open)
                .setCategory(Notification.CATEGORY_STATUS)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setOngoing(true)
                .setTimeoutAfter(PcController.ASK_TIMEOUT_MS)
                .addAction(new Notification.Action.Builder(Icon.createWithResource(context, R.drawable.ic_computer),
                        context.getString(R.string.pc_deny), action(context, ACTION_DENY, 5)).build())
                .addAction(new Notification.Action.Builder(Icon.createWithResource(context, R.drawable.ic_computer),
                        context.getString(R.string.pc_allow), action(context, ACTION_ALLOW, 6))
                        .setAuthenticationRequired(true)  // not from a locked phone
                        .build())
                .build();
        nm.notify(ASK_ID, n);
        // On screen at once if F-Dex is (the user just started the server); else the notification asks.
        try {
            context.startActivity(PcAllowActivity.intent(context));
        } catch (RuntimeException e) {
            Log.i(TAG, "allow dialog: " + e);
        }
    }

    static void cancelAsk(Context context) {
        context.getSystemService(NotificationManager.class).cancel(ASK_ID);
    }

    private static void createChannels(Context context, NotificationManager nm) {
        NotificationChannel channel = new NotificationChannel(CHANNEL, context.getString(R.string.pc_channel_name),
                NotificationManager.IMPORTANCE_LOW);
        channel.setDescription(context.getString(R.string.pc_channel_description));
        channel.setShowBadge(false);
        nm.createNotificationChannel(channel);
        NotificationChannel ask = new NotificationChannel(CHANNEL_ASK, context.getString(R.string.pc_ask_channel_name),
                NotificationManager.IMPORTANCE_HIGH);
        ask.setDescription(context.getString(R.string.pc_ask_channel_description));
        ask.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
        nm.createNotificationChannel(ask);
    }

    private PcController pc;
    private final Handler main = new Handler(Looper.getMainLooper());
    private PowerManager.WakeLock cpu;
    private WifiManager.WifiLock wifi;
    private final Runnable check = new Runnable() {
        @Override
        public void run() {
            pc.checkIdle(phoneLocked());
            pc.checkPort();
            if (pc.isActive()) main.postDelayed(this, CHECK_MS);
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        pc = PcController.get(this);
        createChannels(this, getSystemService(NotificationManager.class));
        pc.addListener(this);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent != null ? intent.getAction() : null;
        // Always foreground first: startForegroundService promised it.
        startForeground(NOTIFICATION_ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        if (ACTION_STOP.equals(action)) {
            pc.stop();
        } else if (ACTION_ALLOW.equals(action)) {
            pc.answer(true);
        } else if (ACTION_DENY.equals(action)) {
            pc.answer(false);
        }
        if (!pc.isActive()) {
            finish();
        } else {
            awake(true);
            main.removeCallbacks(check);
            main.postDelayed(check, CHECK_MS);
        }
        return START_NOT_STICKY;
    }

    @Override
    public void onPcStateChanged(PcController.State state) {
        if (state == PcController.State.OFF) {
            finish();
        } else {
            getSystemService(NotificationManager.class).notify(NOTIFICATION_ID, notification());
        }
    }

    private void finish() {
        cancelAsk(this);
        awake(false);
        main.removeCallbacks(check);
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    /** The phone's screen is off or shows the lock screen. */
    private boolean phoneLocked() {
        PowerManager pm = getSystemService(PowerManager.class);
        KeyguardManager km = getSystemService(KeyguardManager.class);
        return !pm.isInteractive() || km.isKeyguardLocked();
    }

    /** Keeps the CPU and Wi-Fi up for the computer while the server runs, the screen off or not. */
    private void awake(boolean on) {
        if (on && cpu == null) {
            cpu = getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "fdex:pc");
            cpu.setReferenceCounted(false);
            cpu.acquire();
            wifi = getSystemService(WifiManager.class).createWifiLock(WifiManager.WIFI_MODE_FULL_LOW_LATENCY, "fdex:pc");
            wifi.setReferenceCounted(false);
            wifi.acquire();
        } else if (!on && cpu != null) {
            cpu.release();
            cpu = null;
            wifi.release();
            wifi = null;
        }
    }

    private Notification notification() {
        PendingIntent open = PendingIntent.getActivity(this, 3,
                new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE);
        String title, text;
        String computer = pc.computer();
        boolean secret = false;
        if (computer != null) {
            title = getString(R.string.pc_notif_on, computer);
            text = getString(!pc.connected() ? R.string.pc_notif_dropped_text
                    : pc.computerLocked() ? R.string.pc_notif_on_locked_text : R.string.pc_notif_on_text);
        } else if (pc.locked()) {
            title = getString(R.string.pc_notif_locked);
            text = getString(R.string.pc_notif_locked_text);
        } else if (pc.askingAbout() != null) {
            title = getString(R.string.pc_ask_title, pc.askingAbout());
            text = getString(R.string.pc_ask_text);
        } else {
            String url = pc.url();
            title = getString(R.string.pc_notif_waiting);
            if (pc.port() == 0) {
                text = getString(R.string.pc_notif_starting);
            } else if (url == null) {
                text = getString(R.string.pc_no_network);
            } else {
                // Not the PIN: it shows only in the app.
                text = getString(R.string.pc_notif_waiting_text, url);
                secret = true;
            }
        }
        Notification.Builder b = new Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_computer)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .setContentIntent(open)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setCategory(Notification.CATEGORY_SERVICE)
                .setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
                .addAction(new Notification.Action.Builder(Icon.createWithResource(this, R.drawable.ic_computer),
                        getString(R.string.action_stop), stopIntent(this)).build());
        if (secret) {
            // Not even the address on the lock screen.
            b.setVisibility(Notification.VISIBILITY_PRIVATE)
                    .setPublicVersion(new Notification.Builder(this, CHANNEL)
                            .setSmallIcon(R.drawable.ic_computer)
                            .setContentTitle(title)
                            .setContentText(getString(R.string.pc_notif_waiting_public))
                            .build());
        }
        return b.build();
    }

    @Override
    public void onDestroy() {
        pc.removeListener(this);
        awake(false);
        main.removeCallbacks(check);
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
