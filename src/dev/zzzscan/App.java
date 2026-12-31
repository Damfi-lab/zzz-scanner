package dev.zzzscan;

import android.app.ActivityManager;
import android.app.Application;
import android.content.Context;
import android.os.Build;
import android.util.Log;

import java.io.*;
import java.text.SimpleDateFormat;
import java.util.*;

/** Keeps a small log on disk so that a crash or a kill can be diagnosed afterwards. */
public final class App extends Application {
    private static File file;

    @Override
    public void onCreate() {
        super.onCreate();
        dev.zzzscan.core.L.russian = getSharedPreferences("app", MODE_PRIVATE)
                .getBoolean("russian", "ru".equals(Locale.getDefault().getLanguage()));
        new File(getFilesDir(), "last.pcap").delete(); // left over from version 1.4/1.5
        file = new File(getFilesDir(), "log.txt");
        if (file.length() > 100_000) file.delete();
        final Thread.UncaughtExceptionHandler previous = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler(new Thread.UncaughtExceptionHandler() {
            @Override
            public void uncaughtException(Thread t, Throwable e) {
                log("CRASH in " + t.getName() + ": " + Log.getStackTraceString(e));
                if (previous != null) previous.uncaughtException(t, e);
            }
        });
        log("start 1.6, Android " + Build.VERSION.RELEASE + " (" + Build.VERSION.SDK_INT + "), "
                + Build.MANUFACTURER + " " + Build.MODEL);
        exitReasons();
    }

    static synchronized void log(String line) {
        if (file == null) return;
        try (Writer w = new OutputStreamWriter(new FileOutputStream(file, true), "UTF-8")) {
            w.write(new SimpleDateFormat("MM-dd HH:mm:ss ", Locale.US).format(new Date()) + line + "\n");
        } catch (IOException ignored) {
            // logging must never break the app
        }
    }

    static synchronized String report() {
        try (InputStream in = new FileInputStream(file)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            String s = out.toString("UTF-8");
            return s.length() > 30000 ? s.substring(s.length() - 30000) : s;
        } catch (IOException e) {
            return "no log: " + e;
        }
    }

    /** Android 11+ remembers why the process died (crash, low memory, killed by the vendor...). */
    private void exitReasons() {
        if (Build.VERSION.SDK_INT < 30) return;
        try {
            Object manager = getSystemService(Context.ACTIVITY_SERVICE);
            List<?> exits = (List<?>) ActivityManager.class
                    .getMethod("getHistoricalProcessExitReasons", String.class, int.class, int.class)
                    .invoke(manager, getPackageName(), 0, 3);
            for (Object exit : exits) log("previous exit: " + exit);
        } catch (Exception e) {
            log("exit reasons unavailable: " + e);
        }
    }
}
