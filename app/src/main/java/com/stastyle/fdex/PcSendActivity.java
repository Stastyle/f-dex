package com.stastyle.fdex;

import android.app.Activity;
import android.content.ClipData;
import android.content.ComponentName;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.AssetFileDescriptor;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.OpenableColumns;
import android.util.Log;
import android.webkit.MimeTypeMap;
import android.widget.Toast;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * "Send to computer" in the share sheet, there only while a computer shows DeX: the files shared
 * go to its browser, which downloads them at once, and shared text goes on its clipboard. Shows
 * nothing but a toast.
 */
public final class PcSendActivity extends Activity {

    private static final Pattern TYPE = Pattern.compile("[A-Za-z0-9!#$&^_.+-]{1,64}/[A-Za-z0-9!#$&^_.+-]{1,64}");
    private static final String TAG = FdexDisplayService.TAG;

    /** Puts "Send to computer" in the share sheet, or takes it out. */
    static void offer(Context context, boolean on) {
        PackageManager pm = context.getPackageManager();
        ComponentName me = new ComponentName(context, PcSendActivity.class);
        // The default is the manifest's: out.
        int want = on ? PackageManager.COMPONENT_ENABLED_STATE_ENABLED : PackageManager.COMPONENT_ENABLED_STATE_DEFAULT;
        try {
            if (pm.getComponentEnabledSetting(me) != want) pm.setComponentEnabledSetting(me, want, PackageManager.DONT_KILL_APP);
        } catch (RuntimeException e) {
            Log.w(TAG, "share sheet: " + e);
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Context app = getApplicationContext();
        PcController pc = PcController.get(this);
        Intent intent = getIntent();
        if (!pc.canShare()) {
            Toast.makeText(app, pc.computerLocked() ? R.string.pc_send_locked : R.string.pc_send_none,
                    Toast.LENGTH_LONG).show();
            finish();
            return;
        }
        List<Uri> uris = streams(intent);
        if (uris.isEmpty()) {
            CharSequence text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT);
            boolean sent = text != null && pc.sendText(text.toString());
            Toast.makeText(app, sent ? R.string.pc_send_text : R.string.pc_send_nothing, Toast.LENGTH_SHORT).show();
            finish();
            return;
        }
        // Opened before this activity goes, while the grant to read them lasts; a slow provider
        // (a file in the cloud) is not waited for on the main thread.
        ContentResolver cr = getContentResolver();
        String sharedType = intent.getType();
        Handler main = new Handler(Looper.getMainLooper());
        new Thread(() -> {
            List<PcController.Outgoing> files = new ArrayList<>();
            for (Uri uri : uris) {
                PcController.Outgoing f = open(cr, uri, sharedType);
                if (f != null) files.add(f);
            }
            main.post(() -> {
                int sent = pc.send(files);
                for (int i = sent; i < files.size(); i++) {
                    try {
                        files.get(i).source().close();
                    } catch (IOException ignored) {
                        // closed anyway
                    }
                }
                String said = sent > 0
                        ? app.getResources().getQuantityString(R.plurals.pc_send_files, sent, sent)
                        : app.getString(files.isEmpty() ? R.string.pc_send_unreadable : R.string.pc_send_none);
                Toast.makeText(app, said, Toast.LENGTH_SHORT).show();
                finish();
            });
        }, "fdex-pc-send").start();
    }

    /** The files shared: one or several, in the extras or the clip. */
    private static List<Uri> streams(Intent intent) {
        List<Uri> out = new ArrayList<>();
        if (Intent.ACTION_SEND_MULTIPLE.equals(intent.getAction())) {
            ArrayList<Uri> many = intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri.class);
            if (many != null) {
                for (Uri u : many) if (u != null) out.add(u);
            }
        } else {
            Uri one = intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri.class);
            if (one != null) out.add(one);
        }
        ClipData clip = intent.getClipData();
        if (out.isEmpty() && clip != null) {
            for (int i = 0; i < clip.getItemCount(); i++) {
                Uri u = clip.getItemAt(i).getUri();
                if (u != null) out.add(u);
            }
        }
        return out;
    }

    /** {@code uri} opened to read, with its name, size and type; null if it cannot be read. */
    private static PcController.Outgoing open(ContentResolver cr, Uri uri, String sharedType) {
        try {
            AssetFileDescriptor afd = cr.openAssetFileDescriptor(uri, "r");
            if (afd == null) return null;
            String type = typeOf(cr, uri, sharedType);
            return new PcController.Outgoing(nameOf(cr, uri, type), afd.getLength(), type, afd.createInputStream());
        } catch (IOException | RuntimeException e) {
            Log.w(TAG, "shared file not read: " + e);
            return null;
        }
    }

    private static String typeOf(ContentResolver cr, Uri uri, String sharedType) {
        String type = null;
        try {
            type = cr.getType(uri);
        } catch (RuntimeException ignored) {
            // the shared type, then
        }
        if (type == null || !TYPE.matcher(type).matches() || type.contains("*")) type = sharedType;
        if (type == null || !TYPE.matcher(type).matches() || type.contains("*")) type = "application/octet-stream";
        return type;
    }

    /** The file's name, with an extension for its type if it has none. */
    private static String nameOf(ContentResolver cr, Uri uri, String type) {
        String name = null;
        try (Cursor c = cr.query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst()) name = c.getString(0);
        } catch (RuntimeException ignored) {
            // from the address, then
        }
        if (name == null || name.isEmpty()) name = uri.getLastPathSegment();
        name = PcTransfers.safeName(name);
        if (name.indexOf('.') < 0) {
            String ext = MimeTypeMap.getSingleton().getExtensionFromMimeType(type);
            if (ext != null) name += "." + ext;
        }
        return name;
    }
}
