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
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.content.ComponentName;
import android.service.quicksettings.TileService;

/**
 * Watches the trip in the background: adaptive GPS polling,
 * persistent notification with distance + ETA, gentle early
 * warning, then the full wake alarm at the chosen radius.
 * Alert type (vibration / sound / both) comes from Settings.
 */
public class TripService extends Service implements LocationListener {

    public static final String ACTION_START = "com.cjd.ziijhaywake.START";
    public static final String ACTION_STOP = "com.cjd.ziijhaywake.STOP";
    public static final String ACTION_SNOOZE = "com.cjd.ziijhaywake.SNOOZE";
    public static final String ACTION_AWAKE = "com.cjd.ziijhaywake.AWAKE";
    public static final String EXTRA_PLACE_ID = "placeId";

    private static final String CH_TRIP = "trip";
    private static final String CH_ALERT = "alert";
    private static final int NOTIF_TRIP = 1;
    private static final int NOTIF_EARLY = 2;
    private static final int NOTIF_ALERT = 3;

    private Store store;
    private LocationManager lm;
    private Handler handler;
    private Store.Place place;
    private long startedAt;
    private boolean alarming;
    private MediaPlayer player;
    private PowerManager.WakeLock wakeLock;
    private long currentInterval = -1;
    private float currentMinDist = -1;
    private TripLogic.MissedStopDetector missedDetector;
    private long currentPlaceId = -1;
    private boolean missedRecorded;
    private boolean foregroundStarted;
    private final TripLogic.SpeedEta speedEta = new TripLogic.SpeedEta();
    private double prevLat = Double.NaN, prevLon = Double.NaN;

    public static void start(Context ctx, long placeId) {
        Intent i = new Intent(ctx, TripService.class);
        i.setAction(ACTION_START);
        i.putExtra(EXTRA_PLACE_ID, placeId);
        ctx.startForegroundService(i);
    }

    public static void send(Context ctx, String action) {
        Intent i = new Intent(ctx, TripService.class);
        i.setAction(action);
        // Foreground-service start: snooze/awake/stop can arrive
        // while the app is backgrounded or the process was
        // restarted, where a plain startService is blocked.
        // onStartCommand promotes to foreground before acting,
        // so this never trips the FGS start deadline.
        ctx.startForegroundService(i);
    }

    @Override
    public void onCreate() {
        super.onCreate();
        store = new Store(this);
        lm = (LocationManager) getSystemService(LOCATION_SERVICE);
        handler = new Handler(Looper.getMainLooper());
        createChannels();
    }

    private void createChannels() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        NotificationChannel trip = new NotificationChannel(CH_TRIP,
                "Trip in progress", NotificationManager.IMPORTANCE_LOW);
        trip.setDescription("Shows distance to your stop while a trip runs.");
        nm.createNotificationChannel(trip);
        NotificationChannel alert = new NotificationChannel(CH_ALERT,
                "Wake-up alerts", NotificationManager.IMPORTANCE_HIGH);
        alert.setDescription("Early warning and wake-up alerts.");
        nm.createNotificationChannel(alert);
    }

    /** Promote to foreground exactly once, before any stopSelf,
     *  so a stop/snooze/awake start can never crash with
     *  ForegroundServiceDidNotStartInTimeException. */
    private void ensureForeground(String text) {
        if (foregroundStarted) return;
        foregroundStarted = true;
        Notification notif = tripNotification(text);
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIF_TRIP, notif,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION);
        } else {
            startForeground(NOTIF_TRIP, notif);
        }
    }

    private Store.Place restorePlace() {
        if (place != null) return place;
        long id = store.activeTripPlaceId();
        if (id >= 0) place = store.placeById(id);
        if (place != null && missedDetector == null) {
            missedDetector =
                    new TripLogic.MissedStopDetector(place.radiusM);
        }
        return place;
    }

    private void refreshTile() {
        try {
            TileService.requestListeningState(this,
                    new ComponentName(this, WakeTileService.class));
        } catch (Exception ignored) {}
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent != null ? intent.getAction() : null;
        ensureForeground(place != null
                ? "Trip to " + place.name : "Wake trip");
        if (ACTION_STOP.equals(action)) {
            finishTrip(false);
            return START_NOT_STICKY;
        }
        if (ACTION_AWAKE.equals(action)) {
            finishTrip(true);
            return START_NOT_STICKY;
        }
        if (ACTION_SNOOZE.equals(action)) {
            snooze();
            return START_STICKY;
        }
        long placeId = intent != null
                ? intent.getLongExtra(EXTRA_PLACE_ID, -1) : -1;
        if (placeId < 0) placeId = store.activeTripPlaceId();
        place = store.placeById(placeId);
        if (place == null) {
            stopSelf();
            return START_NOT_STICKY;
        }
        long savedStart = store.activeTripStartedAt();
        boolean sameSavedTrip = store.activeTripPlaceId() == place.id;
        startedAt = savedStart > 0 && sameSavedTrip
                ? savedStart : System.currentTimeMillis();
        if (!sameSavedTrip) store.clearActiveTrip();
        store.saveActiveTrip(place.id, startedAt);
        store.setLastPlaceId(place.id);
        boolean newTrip = !TripState.get().active
                || place.id != currentPlaceId;
        if (newTrip) {
            missedDetector = new TripLogic.MissedStopDetector(place.radiusM);
            missedRecorded = false;
            TripState.get().missed = false;
            speedEta.reset();
            prevLat = prevLon = Double.NaN;
        }
        currentPlaceId = place.id;

        TripState st = TripState.get();
        st.active = true;
        st.placeId = place.id;
        st.placeName = place.name;
        st.radiusM = place.radiusM;
        st.destLat = place.lat;
        st.destLon = place.lon;
        st.startedAt = startedAt;
        st.startDistanceM = store.tripStartDistance();
        st.notifyChanged();

        updateNotification("Waiting for GPS\u2026");
        refreshTile();
        requestUpdates(3000, 0);
        return START_STICKY;
    }

    private void requestUpdates(long intervalMs, float minDistM) {
        if (intervalMs == currentInterval && minDistM == currentMinDist) return;
        currentInterval = intervalMs;
        currentMinDist = minDistM;
        try { lm.removeUpdates(this); } catch (Exception ignored) {}
        // A missing provider (no GPS hardware, no network
        // provider) throws IllegalArgumentException, not
        // SecurityException; ask each provider separately so
        // one missing provider never kills the other.
        for (String provider : new String[]{
                LocationManager.GPS_PROVIDER,
                LocationManager.NETWORK_PROVIDER}) {
            try {
                if (lm.getProvider(provider) == null) continue;
                lm.requestLocationUpdates(provider,
                        intervalMs, minDistM, this,
                        Looper.getMainLooper());
            } catch (SecurityException
                    | IllegalArgumentException ignored) {}
        }
    }

    @Override
    public void onLocationChanged(Location loc) {
        if (restorePlace() == null) return;
        long ageMs = Math.max(0, (SystemClock.elapsedRealtimeNanos()
                - loc.getElapsedRealtimeNanos()) / 1_000_000L);
        boolean fresh = ageMs <= TripLogic.MAX_FIX_AGE_MS;
        TripState st = TripState.get();
        double dist = Geo.distanceMeters(loc.getLatitude(),
                loc.getLongitude(), place.lat, place.lon);
        st.distanceM = dist;
        st.speedMps = loc.hasSpeed() ? loc.getSpeed() : -1;
        if (loc.hasBearing() && st.speedMps >= 1.2) {
            st.bearingDeg = loc.getBearing();
        } else if (!Double.isNaN(st.userLat)
                && Geo.distanceMeters(st.userLat, st.userLon,
                        loc.getLatitude(), loc.getLongitude()) > 12) {
            // No GPS bearing: direction between fixes.
            st.bearingDeg = Geo.bearingDegrees(st.userLat,
                    st.userLon, loc.getLatitude(),
                    loc.getLongitude());
        }
        st.accuracyM = loc.hasAccuracy() ? loc.getAccuracy() : -1;
        st.lastFixAt = System.currentTimeMillis();
        st.userLat = loc.getLatitude();
        st.userLon = loc.getLongitude();
        if (st.startDistanceM < 0) {
            st.startDistanceM = dist;
            store.saveTripStartDistance(dist);
        }
        st.notifyChanged();

        if (fresh) {
            st.closingMps = speedEta.onFix(dist, st.speedMps,
                    System.currentTimeMillis());
        }
        int fixedSec = store.gpsIntervalSec();
        long interval = Geo.effectivePollMs(fixedSec, dist,
                place.radiusM, st.speedMps,
                TripLogic.rideModeMaxMps(store.rideMode()));
        requestUpdates(interval, fixedSec > 0 ? 0
                : Geo.minDistanceM(dist, place.radiusM, st.speedMps));

        String eta = TripLogic.etaRangeLabel(dist, place.radiusM,
                st.closingMps, store.rideMode());
        if ("--".equals(eta)) eta = "";
        String text = Geo.formatDistance(dist) + " to " + place.name
                + (eta.isEmpty() ? "" : " \u00B7 " + eta);
        if (st.accuracyM > 100) text += " \u00B7 GPS weak";
        if (!fresh) text += " \u00B7 waiting for fresh GPS";
        updateNotification(text);

        // Missed-stop rescue outranks snooze and the normal alarm:
        // you came near the stop and are now clearly moving away.
        double segmentClosest = (!Double.isNaN(prevLat) && fresh)
                ? TripLogic.segmentClosestM(prevLat, prevLon,
                        loc.getLatitude(), loc.getLongitude(),
                        place.lat, place.lon)
                : dist;
        if (fresh) {
            prevLat = loc.getLatitude();
            prevLon = loc.getLongitude();
        }
        if (fresh && missedDetector != null
                && missedDetector.onFix(dist, st.accuracyM,
                        segmentClosest)) {
            st.snoozing = false;
            startMissedAlarm(dist);
            return;
        }
        if (st.snoozing) {
            if (System.currentTimeMillis() >= st.snoozeUntil && !alarming) {
                st.snoozing = false;
                startAlarm(dist, st.missed);
            }
            return;
        }
        if (store.earlyWarning() && !st.earlyWarned
                && TripLogic.earlyTrusted(dist, place.radiusM,
                        st.accuracyM, ageMs)) {
            st.earlyWarned = true;
            earlyWarning(dist);
        }
        if (!alarming && TripLogic.alarmTrusted(dist, place.radiusM,
                st.accuracyM, ageMs)) {
            startAlarm(dist, false);
        } else if (dist <= place.radiusM && !alarming) {
            // Inside the radius on paper, but the fix is stale
            // or too coarse to trust: keep checking fast and
            // say so, instead of a false wake-up.
            requestUpdates(1500, 0);
            updateNotification("Near " + place.name
                    + " \u2014 GPS weak, confirming\u2026");
        }
    }

    private void earlyWarning(double dist) {
        // Gentle: notification + one short buzz if vibration is on.
        Notification n = new Notification.Builder(this, CH_ALERT)
                .setSmallIcon(R.drawable.ic_tab_places)
                .setContentTitle("Getting close")
                .setContentText(place.name + " is "
                        + Geo.formatDistance(dist) + " away.")
                .setContentIntent(openAppIntent())
                .setAutoCancel(true)
                .build();
        getSystemService(NotificationManager.class).notify(NOTIF_EARLY, n);
        if (store.vibrateEnabled()) AlertVibration.buzz(this, 250);
    }

    private void startMissedAlarm(double dist) {
        TripState st = TripState.get();
        st.missed = true;
        if (!missedRecorded) {
            missedRecorded = true;
            Store.TripRecord r = new Store.TripRecord();
            r.placeName = place.name;
            r.startedAt = startedAt;
            r.wokeAt = System.currentTimeMillis();
            r.wokeDistanceM = dist;
            r.completed = false;
            r.type = "missed";
            r.startDistanceM = st.startDistanceM;
            r.radiusM = place.radiusM;
            store.addHistory(r);
        }
        startAlarm(dist, true);
    }

    private void startAlarm(double dist, boolean missed) {
        if (restorePlace() == null) {
            stopForeground(true);
            stopSelf();
            return;
        }
        alarming = true;
        TripState st = TripState.get();
        st.notifyChanged();
        acquireWakeLock();
        if (store.vibrateEnabled()) {
            // Missed stop: longer, harder pattern. Still respects
            // the alert-type setting (vibration/sound/both).
            // Alarm-usage vibration so silent/DND cannot suppress
            // it while the alarm sound rings (see AlertVibration).
            long[] pattern = missed
                    ? new long[]{0, 1000, 150, 1000, 150, 1400, 300}
                    : new long[]{0, 700, 250, 700, 250, 1000, 400};
            AlertVibration.vibrateAlarm(this, pattern, 0);
        }
        if (store.soundEnabled()) startTone(missed);
        Intent i = new Intent(this, WakeActivity.class);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        i.putExtra("placeName", place.name);
        i.putExtra("distanceM", dist);
        i.putExtra("radiusM", place.radiusM);
        i.putExtra("missed", missed);
        // Full-screen-intent notification as the reliable route
        // over the lock screen, plus a direct launch; WakeActivity
        // is singleTop so the two never stack.
        PendingIntent wakePi = PendingIntent.getActivity(this, 7, i,
                PendingIntent.FLAG_UPDATE_CURRENT
                        | PendingIntent.FLAG_IMMUTABLE);
        Notification alert = new Notification.Builder(this, CH_ALERT)
                .setSmallIcon(R.drawable.ic_tab_places)
                .setContentTitle(missed ? "You passed your stop!"
                        : "Wake up \u2014 " + place.name)
                .setContentText(missed
                        ? "Get off at the next safe stop."
                        : "You are near " + place.name + ".")
                .setCategory(Notification.CATEGORY_ALARM)
                .setFullScreenIntent(wakePi, true)
                .setContentIntent(wakePi)
                .setAutoCancel(true)
                .setOngoing(true)
                .build();
        getSystemService(NotificationManager.class)
                .notify(NOTIF_ALERT, alert);
        try { startActivity(i); } catch (Exception ignored) {}
        updateNotification(missed
                ? "You passed " + place.name
                        + " \u2014 get off at the next safe stop"
                : "Wake up \u2014 you are near " + place.name);
    }

    private void startTone(boolean urgent) {
        stopTone();
        AudioAttributes attrs = new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ALARM)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build();
        String custom = store.customSoundUri();
        if (!custom.isEmpty()) {
            try {
                player = new MediaPlayer();
                player.setAudioAttributes(attrs);
                player.setDataSource(this, Uri.parse(custom));
                player.setLooping(true);
                player.prepare();
            } catch (Exception e) {
                // File moved/deleted or permission lost: fall back
                // to the bundled chime rather than staying silent.
                stopTone();
            }
        }
        if (player == null) {
            int res = store.toneChoice() == 1
                    ? R.raw.wake_tone_soft : R.raw.wake_tone;
            player = MediaPlayer.create(this, res);
            if (player == null) return;
            player.setAudioAttributes(attrs);
            player.setLooping(true);
        }
        float target = store.volumePercent() / 100f;
        if (urgent) {
            // Missed stop: full chosen volume at once, no ramp.
            player.setVolume(target, target);
            player.start();
            return;
        }
        player.setVolume(0.15f, 0.15f);
        player.start();
        // Gentle ramp so it does not blast instantly.
        final long t0 = System.currentTimeMillis();
        handler.post(new Runnable() {
            @Override public void run() {
                if (player == null) return;
                float k = Math.min(1f,
                        (System.currentTimeMillis() - t0) / 8000f);
                float v = 0.15f + (target - 0.15f) * k;
                try { player.setVolume(v, v); } catch (Exception ignored) {}
                if (k < 1f) handler.postDelayed(this, 500);
            }
        });
    }

    private void stopTone() {
        if (player != null) {
            try { player.stop(); } catch (Exception ignored) {}
            player.release();
            player = null;
        }
    }

    private void stopAlarm() {
        alarming = false;
        getSystemService(NotificationManager.class).cancel(NOTIF_ALERT);
        stopTone();
        AlertVibration.cancel(this);
        if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
    }

    private void snooze() {
        if (restorePlace() == null) {
            // Snooze arrived after a restart with no trip left:
            // end cleanly instead of crashing on place.name.
            stopAlarm();
            TripState.get().reset();
            stopForeground(true);
            stopSelf();
            return;
        }
        stopAlarm();
        TripState st = TripState.get();
        st.snoozing = true;
        st.snoozeUntil = System.currentTimeMillis() + 2 * 60 * 1000;
        st.notifyChanged();
        updateNotification("Snoozed 2 minutes \u00B7 " + place.name);
        handler.postDelayed(() -> {
            if (place != null && st.active && st.snoozing
                    && !alarming) {
                st.snoozing = false;
                startAlarm(Math.max(0, st.distanceM), st.missed);
            }
        }, 2 * 60 * 1000);
    }

    private void finishTrip(boolean woke) {
        stopAlarm();
        TripState st = TripState.get();
        // A missed stop was already recorded when rescue fired.
        if (place != null && st.active && !missedRecorded) {
            Store.TripRecord r = new Store.TripRecord();
            r.placeName = place.name;
            r.startedAt = startedAt;
            r.wokeAt = System.currentTimeMillis();
            r.wokeDistanceM = st.distanceM;
            r.completed = woke;
            r.type = woke ? "woke" : "cancelled";
            r.startDistanceM = st.startDistanceM;
            r.radiusM = place.radiusM;
            store.addHistory(r);
        }
        missedRecorded = false;
        currentPlaceId = -1;
        if (handler != null) handler.removeCallbacksAndMessages(null);
        store.clearActiveTrip();
        try { lm.removeUpdates(this); } catch (Exception ignored) {}
        st.reset();
        refreshTile();
        try { stopForeground(true); } catch (Exception ignored) {}
        stopSelf();
    }

    private void acquireWakeLock() {
        PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,
                "ziijhaywake:alarm");
        wakeLock.acquire(10 * 60 * 1000L);
    }

    private PendingIntent openAppIntent() {
        Intent i = new Intent(this, MainActivity.class);
        i.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        return PendingIntent.getActivity(this, 0, i,
                PendingIntent.FLAG_UPDATE_CURRENT
                        | PendingIntent.FLAG_IMMUTABLE);
    }

    private Notification tripNotification(String text) {
        Intent stop = new Intent(this, TripService.class);
        stop.setAction(ACTION_STOP);
        PendingIntent stopPi = PendingIntent.getService(this, 1, stop,
                PendingIntent.FLAG_UPDATE_CURRENT
                        | PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, CH_TRIP)
                .setSmallIcon(R.drawable.ic_tab_places)
                .setContentTitle("Wake by CJVFX")
                .setContentText(text)
                .setContentIntent(openAppIntent())
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .addAction(new Notification.Action.Builder(null,
                        "Cancel trip", stopPi).build())
                .build();
    }

    private void updateNotification(String text) {
        getSystemService(NotificationManager.class)
                .notify(NOTIF_TRIP, tripNotification(text));
    }

    @Override public void onStatusChanged(String p, int s, Bundle b) {}
    @Override public void onProviderEnabled(String p) {}
    @Override public void onProviderDisabled(String p) {
        updateNotification("GPS is off \u2014 turn on Location to be woken.");
    }

    @Override
    public void onDestroy() {
        stopAlarm();
        try { lm.removeUpdates(this); } catch (Exception ignored) {}
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) { return null; }
}
