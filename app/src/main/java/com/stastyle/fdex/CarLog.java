package com.stastyle.fdex;

import android.content.Context;
import android.util.Log;

import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * What happens in the car (or on a computer), in Android's log and in car.log (pc.log) in the
 * app's files on the phone's storage too (Android/data/com.stastyle.fdex/files), since Android's
 * log rolls over long before a drive's events can be read. The file keeps the last two times
 * {@link #MAX_BYTES}.
 */
final class CarLog {

    static final long MAX_BYTES = 512 * 1024;
    private static final ExecutorService writer = Executors.newSingleThreadExecutor(r -> new Thread(r, "fdex-carlog"));

    private final File file;
    private final String name;
    private final SimpleDateFormat time = new SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US);

    CarLog(Context context) {
        this(context, "car");
    }

    /** Writes {@code name}.log, and marks the lines in Android's log with {@code name}. */
    CarLog(Context context, String name) {
        this.name = name;
        File dir = context.getExternalFilesDir(null);
        file = dir == null ? null : new File(dir, name + ".log");
    }

    synchronized void i(String message) {
        Log.i(FdexDisplayService.TAG, name + ": " + message);
        File f = file;
        if (f == null) return;
        String line = time.format(new Date()) + " " + message + "\n";
        writer.execute(() -> {
            if (f.length() > MAX_BYTES) f.renameTo(new File(f.getPath() + ".1"));
            try (FileWriter w = new FileWriter(f, true)) {
                w.write(line);
            } catch (IOException e) {
                Log.w(FdexDisplayService.TAG, f.getName() + ": " + e);
            }
        });
    }
}
