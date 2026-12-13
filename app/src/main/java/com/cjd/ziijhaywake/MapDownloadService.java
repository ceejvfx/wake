package com.cjd.ziijhaywake;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

/**
 * Downloads offline map tiles in the background (v0.28).
 * Before this, downloads ran on an activity executor with
 * progress only inside a dialog: leaving the app hid the
 * progress and risked the process being killed mid-download.
 * This foreground service keeps the download alive, shows a
 * progress notification with a Cancel action, and posts a
 * completion notification when it finishes. MainActivity
 * mirrors the same progress in its dialog via the static
 * state + Listener below; hiding the dialog never cancels.
 */
public class MapDownloadService extends Service {

    public static final String ACTION_START =
            "com.cjd.ziijhaywake.MAP_DOWNLOAD_START";
    public static final String ACTION_CANCEL =
            "com.cjd.ziijhaywake.MAP_DOWNLOAD_CANCEL";

    private static final String EXTRA_KIND = "kind";
    private static final String EXTRA_PLACE_ID = "placeId";
    private static final String EXTRA_NAME = "name";
    private static final String EXTRA_LAT = "lat";
    private static final String EXTRA_LON = "lon";
    private static final String EXTRA_REGION_CODE = "regionCode";

    private static final String CH_PROGRESS = "map_downloads";
    private static final String CH_DONE = "map_download_done";
    private static final int NOTIF_PROGRESS = 10;
    private static final int NOTIF_DONE = 11;

    /** UI mirror, updated on the download thread. */
    public static volatile boolean running;
    public static volatile int done;
    public static volatile int total;
    public static volatile long bytes;
    public static volatile String displayName = "";
    public static volatile boolean isRegion;

    /** Result waiting for the UI to consume (toast + refresh). */
    private static volatile OfflineMaps.Result pendingResult;
    private static volatile String pendingName;
    private static volatile boolean pendingIsRegion;

    public interface Listener {
        /** Called on the main thread. */
        void onProgress(int done, int total, long bytes);
        /** Called on the main thread. */
        void onFinished(OfflineMaps.Result r, String name,
                        boolean isRegion);
    }

    private static volatile Listener listener;

    public static void setListener(Listener l) { listener = l; }

    public static void clearListener(Listener l) {
        if (listener == l) listener = null;
    }

    /** Take the finished result once, or null if none pending. */
    public static OfflineMaps.Result consumeFinished() {
        OfflineMaps.Result r = pendingResult;
        pendingResult = null;
        return r;
    }

    public static String pendingName() { return pendingName; }
    public static boolean pendingIsRegion() { return pendingIsRegion; }

    public static void startPlace(Context ctx, long placeId,
                                  String name, double lat,
                                  double lon) {
        Intent i = new Intent(ctx, MapDownloadService.class);
        i.setAction(ACTION_START);
        i.putExtra(EXTRA_KIND, "place");
        i.putExtra(EXTRA_PLACE_ID, placeId);
        i.putExtra(EXTRA_NAME, name);
        i.putExtra(EXTRA_LAT, lat);
        i.putExtra(EXTRA_LON, lon);
        ctx.startForegroundService(i);
    }

    public static void startRegion(Context ctx, String code,
                                   String name) {
        Intent i = new Intent(ctx, MapDownloadService.class);
        i.setAction(ACTION_START);
        i.putExtra(EXTRA_KIND, "region");
        i.putExtra(EXTRA_REGION_CODE, code);
        i.putExtra(EXTRA_NAME, name);
        ctx.startForegroundService(i);
    }

    public static void cancel(Context ctx) {
        Intent i = new Intent(ctx, MapDownloadService.class);
        i.setAction(ACTION_CANCEL);
        ctx.startForegroundService(i);
    }

    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile boolean cancelled;
    private boolean foregroundStarted;
    private int lastPercent = -1;
    private long lastNotifMs;

    @Override
    public void onCreate() {
        super.onCreate();
        createChannels();
    }

    private void createChannels() {
        NotificationManager nm =
                getSystemService(NotificationManager.class);
        NotificationChannel progress = new NotificationChannel(
                CH_PROGRESS, "Map downloads",
                NotificationManager.IMPORTANCE_LOW);
        progress.setDescription(
                "Shows offline map download progress.");
        nm.createNotificationChannel(progress);
        NotificationChannel doneCh = new NotificationChannel(
                CH_DONE, "Map download finished",
                NotificationManager.IMPORTANCE_DEFAULT);
        doneCh.setDescription(
                "Tells you when an offline map is ready.");
        nm.createNotificationChannel(doneCh);
    }

    /** Promote to foreground exactly once, before any stopSelf,
     *  so a cancel start can never crash with
     *  ForegroundServiceDidNotStartInTimeException. */
    private void ensureForeground() {
        if (foregroundStarted) return;
        foregroundStarted = true;
        Notification notif = progressNotification();
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIF_PROGRESS, notif,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        } else {
            startForeground(NOTIF_PROGRESS, notif);
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags,
                              int startId) {
        String action = intent != null ? intent.getAction() : null;
        ensureForeground();
        if (ACTION_CANCEL.equals(action)) {
            cancelled = true;
            if (!running) finishQuietly();
            return START_NOT_STICKY;
        }
        if (running) {
            // One download at a time; the UI reopens the
            // progress dialog for the running one instead.
            updateNotification(true);
            return START_NOT_STICKY;
        }
        final boolean region = intent != null && "region".equals(
                intent.getStringExtra(EXTRA_KIND));
        final long placeId = intent != null
                ? intent.getLongExtra(EXTRA_PLACE_ID, -1) : -1;
        final double lat = intent != null
                ? intent.getDoubleExtra(EXTRA_LAT, 0) : 0;
        final double lon = intent != null
                ? intent.getDoubleExtra(EXTRA_LON, 0) : 0;
        final String code = intent != null
                ? intent.getStringExtra(EXTRA_REGION_CODE) : null;
        String name = intent != null
                ? intent.getStringExtra(EXTRA_NAME) : null;
        if (name == null) name = "Map";

        running = true;
        cancelled = false;
        done = 0;
        total = 0;
        bytes = 0;
        displayName = name;
        isRegion = region;
        lastPercent = -1;
        updateNotification(true);

        final String runName = name;
        new Thread(() -> {
            OfflineMaps maps = new OfflineMaps(this);
            OfflineMaps.Progress progress = new OfflineMaps.Progress() {
                @Override public void onProgress(int d, int t,
                                                 long b) {
                    done = d;
                    total = t;
                    bytes = b;
                    updateNotification(false);
                    Listener l = listener;
                    if (l != null) {
                        main.post(() -> l.onProgress(d, t, b));
                    }
                }
                @Override public boolean isCancelled() {
                    return cancelled;
                }
            };
            OfflineMaps.Result r;
            if (region) {
                Regions.Region reg = null;
                for (Regions.Region cand : Regions.ALL) {
                    if (cand.code.equals(code)) { reg = cand; break; }
                }
                r = reg == null ? new OfflineMaps.Result()
                        : maps.downloadRegion(reg, progress);
                if (reg == null) r.failed = 1;
            } else {
                r = maps.download(placeId, lat, lon, progress);
            }
            finish(r, runName, region);
        }, "map-download").start();
        return START_NOT_STICKY;
    }

    private void finish(OfflineMaps.Result r, String name,
                        boolean region) {
        running = false;
        pendingResult = r;
        pendingName = name;
        pendingIsRegion = region;
        postDoneNotification(r, name);
        Listener l = listener;
        if (l != null) {
            main.post(() -> l.onFinished(r, name, region));
        }
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    private void finishQuietly() {
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    private void updateNotification(boolean force) {
        int percent = total == 0 ? 0 : done * 100 / total;
        long now = System.currentTimeMillis();
        if (!force && percent == lastPercent
                && now - lastNotifMs < 700) return;
        lastPercent = percent;
        lastNotifMs = now;
        NotificationManager nm =
                getSystemService(NotificationManager.class);
        nm.notify(NOTIF_PROGRESS, progressNotification());
    }

    private Notification progressNotification() {
        Intent open = new Intent(this, MainActivity.class);
        open.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                | Intent.FLAG_ACTIVITY_CLEAR_TOP
                | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent openPi = PendingIntent.getActivity(this, 10,
                open, PendingIntent.FLAG_UPDATE_CURRENT
                        | PendingIntent.FLAG_IMMUTABLE);
        Intent cancelIntent = new Intent(this,
                MapDownloadService.class);
        cancelIntent.setAction(ACTION_CANCEL);
        PendingIntent cancelPi = PendingIntent.getForegroundService(
                this, 11, cancelIntent,
                PendingIntent.FLAG_UPDATE_CURRENT
                        | PendingIntent.FLAG_IMMUTABLE);
        String text = displayName + " \u00B7 " + done + "/"
                + total + " tiles \u00B7 "
                + OfflineTiles.formatBytes(bytes);
        return new Notification.Builder(this, CH_PROGRESS)
                .setSmallIcon(R.drawable.ic_tab_trip)
                .setContentTitle("Downloading offline map")
                .setContentText(text)
                .setProgress(total, done, total == 0)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setContentIntent(openPi)
                .addAction(0, "Cancel", cancelPi)
                .build();
    }

    private void postDoneNotification(OfflineMaps.Result r,
                                      String name) {
        String text;
        if (r.cancelled) {
            text = "Download cancelled. Tiles already saved "
                    + "stay; tap Download to resume.";
        } else if (r.failed > 0) {
            text = "Downloaded " + r.downloaded + " tiles; "
                    + r.failed + " failed. Tap Download again "
                    + "to finish.";
        } else {
            text = name + " map ready \u00B7 "
                    + OfflineTiles.formatBytes(r.bytes)
                    + ". It now works offline.";
        }
        Intent open = new Intent(this, MainActivity.class);
        open.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                | Intent.FLAG_ACTIVITY_CLEAR_TOP
                | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent openPi = PendingIntent.getActivity(this, 12,
                open, PendingIntent.FLAG_UPDATE_CURRENT
                        | PendingIntent.FLAG_IMMUTABLE);
        Notification notif = new Notification.Builder(this, CH_DONE)
                .setSmallIcon(R.drawable.ic_tab_trip)
                .setContentTitle("Offline map")
                .setContentText(text)
                .setStyle(new Notification.BigTextStyle()
                        .bigText(text))
                .setAutoCancel(true)
                .setContentIntent(openPi)
                .build();
        NotificationManager nm =
                getSystemService(NotificationManager.class);
        nm.notify(NOTIF_DONE, notif);
    }

    @Override
    public void onDestroy() {
        cancelled = true;
        running = false;
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }
}
