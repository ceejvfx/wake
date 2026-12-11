package com.cjd.ziijhaywake;

/** Live trip state shared between the service and the UI. */
public final class TripState {

    public interface Listener { void onTripChanged(); }

    private static final TripState INSTANCE = new TripState();
    public static TripState get() { return INSTANCE; }

    public volatile boolean active;
    public volatile long placeId = -1;
    public volatile String placeName = "";
    public volatile double radiusM = 500;
    public volatile long startedAt;
    /** -1 until the first GPS fix. */
    public volatile double distanceM = -1;
    public volatile double speedMps = -1;
    /** Direction of travel, degrees; NaN until known. */
    public volatile double bearingDeg = Double.NaN;
    public volatile float accuracyM = -1;
    public volatile long lastFixAt;
    public volatile boolean earlyWarned;
    public volatile boolean snoozing;
    /** Destination coordinates; NaN when no trip. */
    public volatile double destLat = Double.NaN, destLon = Double.NaN;
    /** Latest user fix from the trip service; NaN until first fix. */
    public volatile double userLat = Double.NaN, userLon = Double.NaN;
    public volatile long snoozeUntil;
    /** Distance when the trip started; -1 until first fix. */
    public volatile double startDistanceM = -1;
    /** True once missed-stop rescue has fired this trip. */
    public volatile boolean missed;
    /** Smoothed closing speed toward the stop; -1 unknown. */
    public volatile double closingMps = -1;

    private Listener listener;

    public void setListener(Listener l) { listener = l; }

    public void notifyChanged() {
        Listener l = listener;
        if (l != null) l.onTripChanged();
    }

    public void reset() {
        active = false;
        placeId = -1;
        placeName = "";
        distanceM = -1;
        speedMps = -1;
        bearingDeg = Double.NaN;
        accuracyM = -1;
        lastFixAt = 0;
        earlyWarned = false;
        snoozing = false;
        snoozeUntil = 0;
        startDistanceM = -1;
        missed = false;
        closingMps = -1;
        destLat = destLon = Double.NaN;
        userLat = userLon = Double.NaN;
        notifyChanged();
    }
}
