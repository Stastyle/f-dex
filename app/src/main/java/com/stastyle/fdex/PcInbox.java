package com.stastyle.fdex;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Environment;
import android.os.StatFs;
import android.provider.MediaStore;
import android.util.Log;
import android.webkit.MimeTypeMap;

import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Where files dropped on DeX in a computer's browser land: Download/F-Dex, through MediaStore (so
 * no storage permission), each with a notification that opens it.
 */
final class PcInbox {

    static final String FOLDER = Environment.DIRECTORY_DOWNLOADS + "/F-Dex";
    private static final String CHANNEL = "pc_files";
    /** Left free on the phone besides the files (bytes). */
    private static final long SPARE = 256L << 20;
    private static final String TAG = FdexDisplayService.TAG;
    private static final AtomicInteger NEXT_ID = new AtomicInteger(100);

    private PcInbox() {
    }

    /** Whether a file of {@code size} bytes fits on the phone, with room to spare. */
    static boolean fits(Context context, long size) {
        try {
            return size >= 0 && new StatFs(context.getFilesDir().getPath()).getAvailableBytes() - SPARE >= size;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    /** A file saved: where, and as what name (MediaStore numbers a name already taken). */
    record Saved(Uri uri, String name, String type) {
    }

    /**
     * Saves the {@code length} bytes of {@code t} read from {@code in}; nothing is left behind
     * if they do not all come, or the transfer is cancelled.
     */
    static Saved save(Context context, PcTransfers.Ticket t, InputStream in, long length) throws IOException {
        ContentResolver cr = context.getContentResolver();
        String type = typeOf(t.name);
        ContentValues v = new ContentValues();
        v.put(MediaStore.MediaColumns.DISPLAY_NAME, t.name);
        v.put(MediaStore.MediaColumns.MIME_TYPE, type);
        v.put(MediaStore.MediaColumns.RELATIVE_PATH, FOLDER);
        v.put(MediaStore.MediaColumns.IS_PENDING, 1);
        Uri uri = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
        if (uri == null) throw new IOException("Downloads refused the file");
        boolean ok = false;
        try {
            try (OutputStream out = cr.openOutputStream(uri, "w")) {
                if (out == null) throw new IOException("Downloads gave nothing to write to");
                byte[] b = new byte[64 * 1024];
                long left = length;
                while (left > 0) {
                    if (t.cancelled) throw new InterruptedIOException("cancelled");
                    int n = in.read(b, 0, (int) Math.min(b.length, left));
                    if (n < 0) throw new EOFException(left + " bytes short");
                    out.write(b, 0, n);
                    left -= n;
                }
            }
            v.clear();
            v.put(MediaStore.MediaColumns.IS_PENDING, 0);
            cr.update(uri, v, null, null);
            ok = true;
        } finally {
            if (!ok) {
                try {
                    cr.delete(uri, null, null);
                } catch (RuntimeException e) {
                    Log.w(TAG, "half a file left in Downloads: " + e);
                }
            }
        }
        String name = t.name;
        try (Cursor c = cr.query(uri, new String[]{MediaStore.MediaColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst() && c.getString(0) != null) name = c.getString(0);
        } catch (RuntimeException e) {
            Log.w(TAG, "saved name: " + e);
        }
        return new Saved(uri, name, type);
    }

    /** The type Android gives a file by the extension of its name. */
    static String typeOf(String name) {
        int dot = name.lastIndexOf('.');
        String type = dot < 0 ? null
                : MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substring(dot + 1).toLowerCase(Locale.ROOT));
        return type != null ? type : "application/octet-stream";
    }

    /** Tells that {@code saved} came from the computer; tapping it opens the file. */
    static void notify(Context context, Saved saved) {
        NotificationManager nm = context.getSystemService(NotificationManager.class);
        NotificationChannel channel = new NotificationChannel(CHANNEL,
                context.getString(R.string.pc_files_channel_name), NotificationManager.IMPORTANCE_LOW);
        channel.setDescription(context.getString(R.string.pc_files_channel_description));
        channel.setShowBadge(false);
        nm.createNotificationChannel(channel);
        int id = NEXT_ID.getAndIncrement();
        Intent view = new Intent(Intent.ACTION_VIEW)
                .setDataAndType(saved.uri(), saved.type())
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
        PendingIntent open = PendingIntent.getActivity(context, id, view, PendingIntent.FLAG_IMMUTABLE);
        Notification n = new Notification.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_download)
                .setContentTitle(saved.name())
                .setContentText(context.getString(R.string.pc_file_text))
                .setContentIntent(open)
                .setAutoCancel(true)
                .setCategory(Notification.CATEGORY_STATUS)
                .setVisibility(Notification.VISIBILITY_PRIVATE)
                .build();
        nm.notify(id, n);
    }
}
