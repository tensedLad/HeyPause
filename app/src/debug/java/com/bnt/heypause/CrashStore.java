package com.bnt.heypause;

import android.content.Context;
import android.os.Build;
import android.util.Log;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Date;

/** Keeps the last crash as a text file in the app's private folder. */
final class CrashStore {

    /** Keeps the text small enough for the clipboard. */
    private static final int MAX_CHARS = 100_000;

    private CrashStore() {
    }

    static void save(Context context, Thread thread, Throwable error) throws IOException {
        String text = "HeyPause " + BuildConfig.VERSION_NAME
                + "\nPhone: " + Build.MANUFACTURER + " " + Build.MODEL
                + "\nAndroid: " + Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + ")"
                + "\nTime: " + new Date()
                + "\nThread: " + thread.getName()
                + "\n\n" + Log.getStackTraceString(error);
        if (text.length() > MAX_CHARS) {
            text = text.substring(0, MAX_CHARS);
        }
        Files.write(file(context).toPath(), text.getBytes(StandardCharsets.UTF_8));
    }

    static boolean exists(Context context) {
        return file(context).exists();
    }

    static String read(Context context) {
        try {
            return new String(Files.readAllBytes(file(context).toPath()), StandardCharsets.UTF_8);
        } catch (IOException error) {
            return "Could not read the saved crash: " + error;
        }
    }

    static void clear(Context context) {
        if (!file(context).delete()) {
            Log.w("CrashStore", "No saved crash to delete");
        }
    }

    private static File file(Context context) {
        return new File(context.getFilesDir(), "last_crash.txt");
    }
}
