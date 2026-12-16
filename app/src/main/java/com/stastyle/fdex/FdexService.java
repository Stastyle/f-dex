package com.stastyle.fdex;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.drawable.Icon;
import android.os.IBinder;
import android.util.Log;

/**
 * Keeps the app process (and with it the DeX display) alive while the user is on the phone's own
 * apps, and shows the ongoing notification: tap to return to DeX (or, while DeX is on the TV, to
 * open the touchpad), "Stop" to end it. While DeX is on a computer, the computer's notification
 * ({@link PcService}) says so instead, and this one is hidden.
 */
public final class FdexService extends Service implements DexController.Listener {

    static final String ACTION_STOP = "com.stastyle.fdex.action.STOP";
    private static final String CHANNEL = "fdex";
    private static final int NOTIFICATION_ID = 1;

    static void start(Context context) {
        context.startForegroundService(new Intent(context, FdexService.class));
    }

    static PendingIntent stopIntent(Context context) {
        return PendingIntent.getService(context, 1,
                new Intent(context, FdexService.class).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE);
    }

    private DexController dex;
    /** Out of the foreground while DeX is on a computer. */
    private boolean hidden;

    @Override
    public void onCreate() {
        super.onCreate();
        dex = DexController.get(this);
        NotificationChannel channel = new NotificationChannel(CHANNEL, getString(R.string.channel_name),
                NotificationManager.IMPORTANCE_LOW);
        channel.setDescription(getString(R.string.channel_description));
        channel.setShowBadge(false);
        getSystemService(NotificationManager.class).createNotificationChannel(channel);
        dex.addListener(this);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            dex.stop();
            stopSelf();
            return START_NOT_STICKY;
        }
        startForeground(NOTIFICATION_ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        hidden = false;
        if (!dex.isActive()) {
            stopSelf();
        } else if (dex.onPc()) {
            hide();
        }
        return START_NOT_STICKY;
    }

    @Override
    public void onDexStateChanged(DexController.State state) {
        if (state == DexController.State.OFF) {
            stopForeground(STOP_FOREGROUND_REMOVE);
            stopSelf();
        } else if (dex.onPc()) {
            hide();
        } else if (hidden) {
            // Back from the computer, DeX goes on here.
            try {
                startForeground(NOTIFICATION_ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
                hidden = false;
            } catch (IllegalStateException e) {
                Log.w(FdexDisplayService.TAG, "DeX notification: " + e);
                getSystemService(NotificationManager.class).notify(NOTIFICATION_ID, notification());
            }
        } else {
            getSystemService(NotificationManager.class).notify(NOTIFICATION_ID, notification());
        }
    }

    /** DeX went onto a computer: its notification is the one to show. */
    private void hide() {
        if (hidden) return;
        hidden = true;
        stopForeground(STOP_FOREGROUND_REMOVE);
    }

    private Notification notification() {
        boolean on = dex.state() == DexController.State.ON;
        boolean tv = dex.onTv();
        boolean pc = dex.onPc();
        boolean car = dex.inCar();
        PendingIntent open = PendingIntent.getActivity(this, tv ? 1 : pc ? 2 : car ? 3 : 0,
                tv ? TouchpadActivity.intent(this)
                        : new Intent(this, pc || car ? MainActivity.class : DexActivity.class)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE);
        int title = !on ? R.string.notif_connecting
                : tv ? R.string.notif_on_tv : pc ? R.string.notif_on_pc : car ? R.string.notif_on_car : R.string.notif_on;
        int text = tv ? R.string.notif_text_tv : pc ? R.string.notif_text_pc
                : car ? R.string.notif_text_car : R.string.notif_text;
        return new Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_stat_fdex)
                .setContentTitle(getString(title))
                .setContentText(getString(text))
                .setContentIntent(open)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setCategory(Notification.CATEGORY_SERVICE)
                .setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
                .addAction(new Notification.Action.Builder(Icon.createWithResource(this, R.drawable.ic_stat_fdex),
                        getString(R.string.action_stop),
                        stopIntent(this)).build())
                .build();
    }

    @Override
    public void onDestroy() {
        dex.removeListener(this);
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
