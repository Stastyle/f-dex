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
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.IBinder;
import android.util.Log;

/**
 * Holds the screen capture while casting (Android only hands it to a foreground service of type
 * mediaProjection) and shows the ongoing "casting to …" notification with a Stop action; with
 * DeX on the TV, tapping it opens the touchpad.
 */
public final class CastService extends Service implements CastController.Listener {

    static final String ACTION_START = "com.stastyle.fdex.action.CAST";
    static final String ACTION_STOP = "com.stastyle.fdex.action.CAST_STOP";
    private static final String EXTRA_RESULT = "result";
    private static final String EXTRA_DATA = "data";
    private static final String EXTRA_HOST = "host";
    private static final String EXTRA_NAME = "name";
    private static final String CHANNEL = "cast";
    private static final int NOTIFICATION_ID = 2;

    /** Starts casting with the screen capture the user just allowed. */
    static void start(Context context, int resultCode, Intent data, String host, String name) {
        context.startForegroundService(new Intent(context, CastService.class).setAction(ACTION_START)
                .putExtra(EXTRA_RESULT, resultCode).putExtra(EXTRA_DATA, data)
                .putExtra(EXTRA_HOST, host).putExtra(EXTRA_NAME, name));
    }

    static PendingIntent stopIntent(Context context) {
        return PendingIntent.getService(context, 2,
                new Intent(context, CastService.class).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE);
    }

    private CastController cast;

    @Override
    public void onCreate() {
        super.onCreate();
        cast = CastController.get(this);
        NotificationChannel channel = new NotificationChannel(CHANNEL, getString(R.string.cast_channel_name),
                NotificationManager.IMPORTANCE_LOW);
        channel.setDescription(getString(R.string.cast_channel_description));
        channel.setShowBadge(false);
        getSystemService(NotificationManager.class).createNotificationChannel(channel);
        cast.addListener(this);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null || ACTION_STOP.equals(intent.getAction())) {
            cast.stop();
            stopSelf();
            return START_NOT_STICKY;
        }
        // Must be in the foreground as mediaProjection before the projection is created.
        startForeground(NOTIFICATION_ID, notification(intent.getStringExtra(EXTRA_NAME), false),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
        Intent data = intent.getParcelableExtra(EXTRA_DATA, Intent.class);
        MediaProjection projection = null;
        try {
            if (data != null) {
                projection = getSystemService(MediaProjectionManager.class)
                        .getMediaProjection(intent.getIntExtra(EXTRA_RESULT, 0), data);
            }
        } catch (RuntimeException e) {
            Log.w(FdexDisplayService.TAG, "screen capture: " + e);
        }
        if (projection == null) {
            cast.startFailed(CastController.NO_PROJECTION);
            if (cast.isActive()) {
                onCastStateChanged(cast.state());  // back to the running cast's notification
            } else {
                stopSelf();
            }
            return START_NOT_STICKY;
        }
        cast.start(projection, intent.getStringExtra(EXTRA_HOST), intent.getStringExtra(EXTRA_NAME));
        return START_NOT_STICKY;
    }

    @Override
    public void onCastStateChanged(CastController.State state) {
        if (state == CastController.State.OFF) {
            stopForeground(STOP_FOREGROUND_REMOVE);
            stopSelf();
        } else {
            getSystemService(NotificationManager.class).notify(NOTIFICATION_ID,
                    notification(cast.deviceName(), state == CastController.State.ON));
        }
    }

    private Notification notification(String device, boolean on) {
        boolean tv = on && DexController.get(this).onTv();
        PendingIntent open = PendingIntent.getActivity(this, tv ? 1 : 0,
                tv ? TouchpadActivity.intent(this)
                        : new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE);
        String name = device == null ? "" : device;
        Notification.Builder b = new Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_cast)
                .setContentTitle(getString(on ? R.string.cast_notif_on : R.string.cast_notif_connecting, name))
                .setContentText(getString(tv ? R.string.cast_notif_text_dex : R.string.cast_notif_text))
                .setContentIntent(open)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setCategory(Notification.CATEGORY_SERVICE)
                .setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE);
        if (tv) {
            b.addAction(new Notification.Action.Builder(Icon.createWithResource(this, R.drawable.ic_cast),
                    getString(R.string.touchpad_label), open).build());
        }
        return b.addAction(new Notification.Action.Builder(Icon.createWithResource(this, R.drawable.ic_cast),
                        getString(R.string.action_stop),
                        stopIntent(this)).build())
                .build();
    }

    @Override
    public void onDestroy() {
        cast.removeListener(this);
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
