package com.cjd.ziijhaywake;

import android.app.Application;
import android.content.pm.PackageInfo;
import android.os.Build;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * App entry point. Installs a crash recorder: if Wake ever
 * crashes, the report is saved on the phone only (never sent
 * anywhere) so the user can copy it from Settings and share it
 * if they choose. The original handler still runs afterwards.
 */
public class WakeApp extends Application {

    @Override
    public void onCreate() {
        super.onCreate();
        final Thread.UncaughtExceptionHandler previous =
                Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((thread, error) -> {
            try {
                StringWriter sw = new StringWriter();
                error.printStackTrace(new PrintWriter(sw));
                String version = "?";
                try {
                    PackageInfo pi = getPackageManager()
                            .getPackageInfo(getPackageName(), 0);
                    version = pi.versionName;
                } catch (Exception ignored) {}
                String device = Build.MANUFACTURER + " " + Build.MODEL
                        + " · Android " + Build.VERSION.RELEASE
                        + " (API " + Build.VERSION.SDK_INT + ")";
                String when = new SimpleDateFormat(
                        "yyyy-MM-dd HH:mm", Locale.US).format(new Date());
                new Store(this).saveCrashReport(TripLogic.crashReport(
                        version, device, when, sw.toString()));
            } catch (Throwable ignored) {}
            if (previous != null) {
                previous.uncaughtException(thread, error);
            }
        });
    }
}
