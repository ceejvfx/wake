package com.cjd.ziijhaywake;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Build;
import android.os.Bundle;
import android.os.IBinder;
import android.os.Looper;

/**
 * Opt-in auto-start watch (Settings, default OFF). A visible
 * foreground service checks location about every 30 seconds;
 * sustained speed above 15 km/h for about 60 seconds auto-starts
 * a trip to the last place, with a notification and a Cancel
 * action. Honest limits: this uses extra battery while enabled,
 * GPS speed can be noisy in tunnels/traffic, and it only ever
 * starts a trip to the last place. After an auto-start it will
 * not re-trigger until the phone has clearly slowed down, so
 * cancelling mid-ride does not restart the trip.
 */
public class WatchService extends Service implements LocationListener {

    public static final String ACTION_STOP_WATCH =
            "com.cjd.ziijhaywake.STOP_WATCH";

    private static final String CH_WATCH = "watch";
    private static final String CH_ALERT = "alert";
    private static final int NOTIF_WATCH = 10;
    private static final int NOTIF_AUTO = 11;

    private Store store;
    private LocationManager lm;
    private final TripLogic.SustainedSpeedDetector detector =
            new TripLogic.SustainedSpeedDetector();
    private Location lastLoc;

    public static void start(Context ctx) {
        ctx.startForegroundService(new Intent(ctx, WatchService.class));
    }

    public static void stop(Context ctx) {
        ctx.stopService(new Intent(ctx, WatchService.class));
    }

    @Override
    public void onCreate() {
        super.onCreate();
        store = new Store(this);
        lm = (LocationManager) getSystemService(LOCATION_SERVICE);
        NotificationManager nm = getSystemService(NotificationManager.class);
        NotificationChannel ch = new NotificationChannel(CH_WATCH,
                "Auto-start watch", NotificationManager.IMPORTANCE_LOW);
        ch.setDescription("Visible while auto-start watch is on.");
        nm.createNotificationChannel(ch);
        NotificationChannel alert = new NotificationChannel(CH_ALERT,
                "Wake-up alerts", NotificationManager.IMPORTANCE_HIGH);
        alert.setDescription("Early warning and wake-up alerts.");
        nm.createNotificationChannel(alert);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        // Promote first: every start here is a foreground-service
        // start, so stopping before startForeground would crash
        // with ForegroundServiceDidNotStartInTimeException.
        Notification notif = watchNotification();
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIF_WATCH, notif,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION);
        } else {
            startForeground(NOTIF_WATCH, notif);
        }
        if (intent != null && ACTION_STOP_WATCH.equals(intent.getAction())) {
            store.setAutoStartWatch(false);
            stopForeground(true);
            stopSelf();
            return START_NOT_STICKY;
        }
        if (!store.autoStartWatch()) {
            stopForeground(true);
            stopSelf();
            return START_NOT_STICKY;
        }
        try { lm.removeUpdates(this); } catch (Exception ignored) {}
        // Low-power cadence: a fix about every 30 s / 100 m.
        // Missing provider throws IllegalArgumentException.
        for (String provider : new String[]{
                LocationManager.GPS_PROVIDER,
                LocationManager.NETWORK_PROVIDER}) {
            try {
                if (lm.getProvider(provider) == null) continue;
                lm.requestLocationUpdates(provider,
                        30_000, 100f, this, Looper.getMainLooper());
            } catch (SecurityException
                    | IllegalArgumentException ignored) {}
        }
        return START_STICKY;
    }

    private Notification watchNotification() {
        Intent open = new Intent(this, MainActivity.class);
        open.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent openPi = PendingIntent.getActivity(this, 20, open,
                PendingIntent.FLAG_UPDATE_CURRENT
                        | PendingIntent.FLAG_IMMUTABLE);
        Intent stop = new Intent(this, WatchService.class);
        stop.setAction(ACTION_STOP_WATCH);
        PendingIntent stopPi = PendingIntent.getService(this, 21, stop,
                PendingIntent.FLAG_UPDATE_CURRENT
                        | PendingIntent.FLAG_IMMUTABLE);
        Store.Place last = store.lastPlace();
        String text = "Watching for a ride"
                + (last != null ? " to " + last.name : "")
                + ". Uses extra battery.";
        return new Notification.Builder(this, CH_WATCH)
                .setSmallIcon(R.drawable.ic_tab_trip)
                .setContentTitle("Wake by CJVFX auto-start is on")
                .setContentText(text)
                .setContentIntent(openPi)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .addAction(new Notification.Action.Builder(null,
                        "Turn off", stopPi).build())
                .build();
    }

    @Override
    public void onLocationChanged(Location loc) {
        if (loc.hasAccuracy() && loc.getAccuracy() > 100) return;
        double speed = -1;
        if (loc.hasSpeed()) {
            speed = loc.getSpeed();
        } else if (lastLoc != null) {
            long dtMs = loc.getTime() - lastLoc.getTime();
            if (dtMs >= 5000 && dtMs <= 120_000) {
                double d = Geo.distanceMeters(lastLoc.getLatitude(),
                        lastLoc.getLongitude(),
                        loc.getLatitude(), loc.getLongitude());
                speed = d / (dtMs / 1000.0);
            }
        }
        lastLoc = loc;
        if (speed < 0) return;
        boolean ride = detector.onFix(speed, System.currentTimeMillis());
        if (!ride) return;
        if (TripState.get().active || store.activeTripPlaceId() >= 0) {
            return; // a trip is already running; nothing to start
        }
        Store.Place last = store.lastPlace();
        if (last == null) return;
        TripService.start(this, last.id);
        notifyAutoStarted(last);
    }

    private void notifyAutoStarted(Store.Place place) {
        Intent open = new Intent(this, MainActivity.class);
        open.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent openPi = PendingIntent.getActivity(this, 22, open,
                PendingIntent.FLAG_UPDATE_CURRENT
                        | PendingIntent.FLAG_IMMUTABLE);
        Intent cancel = new Intent(this, TripService.class);
        cancel.setAction(TripService.ACTION_STOP);
        PendingIntent cancelPi = PendingIntent.getService(this, 23, cancel,
                PendingIntent.FLAG_UPDATE_CURRENT
                        | PendingIntent.FLAG_IMMUTABLE);
        Notification n = new Notification.Builder(this, CH_ALERT)
                .setSmallIcon(R.drawable.ic_tab_trip)
                .setContentTitle("Trip auto-started to " + place.name)
                .setContentText("You seem to be riding. "
                        + "We will wake you near " + place.name
                        + ". Not this trip? Cancel it.")
                .setStyle(new Notification.BigTextStyle().bigText(
                        "You seem to be riding, so Wake by CJVFX started "
                        + "a trip to your last place, " + place.name
                        + ", and will wake you near it. "
                        + "Not this trip? Cancel it."))
                .setContentIntent(openPi)
                .setAutoCancel(true)
                .addAction(new Notification.Action.Builder(null,
                        "Cancel trip", cancelPi).build())
                .build();
        getSystemService(NotificationManager.class).notify(NOTIF_AUTO, n);
    }

    @Override public void onStatusChanged(String p, int s, Bundle b) {}
    @Override public void onProviderEnabled(String p) {}
    @Override public void onProviderDisabled(String p) {}

    @Override
    public void onDestroy() {
        try { lm.removeUpdates(this); } catch (Exception ignored) {}
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) { return null; }
}
