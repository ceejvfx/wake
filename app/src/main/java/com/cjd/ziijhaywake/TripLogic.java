package com.cjd.ziijhaywake;

import java.util.Locale;

/**
 * Pure trip decisions for Wake by CJVFX v0.5: progress, speed/ETA
 * display, share text, history estimate, missed-stop rescue and
 * auto-start ride detection. No Android dependencies, so the
 * desktop tests exercise exactly this code.
 */
public final class TripLogic {

    private TripLogic() {}

    // --- progress / speed / ETA display ---

    /**
     * "Getting close" progress 0..1: 0 at the trip-start distance,
     * 1 when inside the wake radius. -1 when start/current unknown.
     */
    public static double progressFraction(double startDistanceM,
                                          double currentDistanceM,
                                          double radiusM) {
        if (startDistanceM < 0 || currentDistanceM < 0) return -1;
        if (currentDistanceM <= radiusM) return 1;
        if (startDistanceM <= radiusM) return 0;
        double f = (startDistanceM - currentDistanceM)
                / (startDistanceM - radiusM);
        return Math.max(0, Math.min(1, f));
    }

    /** Speed for display; honest "--" when GPS gives no speed. */
    public static String formatSpeed(double speedMps) {
        if (speedMps < 0) return "--";
        return String.format(Locale.US, "%.0f km/h", speedMps * 3.6);
    }

    /** ETA for display; honest "--" when speed is unknown/slow. */
    public static String formatEtaOrDash(double distanceM, double radiusM,
                                         double speedMps) {
        if (distanceM < 0) return "--";
        long eta = Geo.etaSeconds(distanceM, radiusM, speedMps);
        if (eta < 0) return "--";
        if (eta == 0) return "at your stop";
        return Geo.formatEta(eta);
    }

    // --- share trip (snapshot, not live tracking) ---

    public static String shareText(String placeName, double distanceM,
                                   double radiusM, double speedMps,
                                   double userLat, double userLon,
                                   String timeLabel) {
        StringBuilder sb = new StringBuilder();
        sb.append("Wake by CJVFX trip update");
        if (timeLabel != null && !timeLabel.isEmpty()) {
            sb.append(" (").append(timeLabel).append(")");
        }
        sb.append("\nHeading to: ").append(placeName);
        if (distanceM >= 0) {
            sb.append("\nDistance to stop: ")
                    .append(Geo.formatDistance(distanceM));
        }
        sb.append("\nETA: ")
                .append(formatEtaOrDash(distanceM, radiusM, speedMps));
        sb.append("\nSpeed: ").append(formatSpeed(speedMps));
        if (!Double.isNaN(userLat) && !Double.isNaN(userLon)) {
            sb.append(String.format(Locale.US,
                    "\nMy location now:\n"
                    + "https://www.openstreetmap.org/?mlat=%.6f&mlon=%.6f"
                    + "#map=16/%.6f/%.6f"
                    + "\nhttps://maps.google.com/?q=%.6f,%.6f",
                    userLat, userLon, userLat, userLon, userLat, userLon));
        }
        sb.append("\nThis is a one-time snapshot, not live tracking.");
        return sb.toString();
    }

    // --- history stats estimate ---

    /**
     * Estimated distance saved by one history record. Assumption,
     * shown in the UI: each successful wake-up avoided riding one
     * wake-radius past the stop and coming back, i.e. 2 x radius.
     * Legacy records without a stored radius use the wake distance
     * as a conservative stand-in. Missed/cancelled trips save 0.
     */
    public static double estimatedSavedMeters(String type, double radiusM,
                                              double wokeDistanceM) {
        if (!"woke".equals(type)) return 0;
        double basis = radiusM > 0 ? Math.min(radiusM, 5000)
                : Math.max(0, wokeDistanceM);
        return 2 * basis;
    }

    // --- missed-stop rescue ---

    /**
     * Detects "you passed your stop": the trip came within
     * 1.5 x radius, then moved beyond radius + 200 m with the
     * distance clearly increasing over consecutive good fixes.
     * GPS jitter is filtered by an accuracy gate, a minimum
     * increase per fix, and requiring 3 fixes in a row.
     */
    public static final class MissedStopDetector {
        public static final double MAX_ACCURACY_M = 75;
        public static final double BEYOND_M = 200;
        public static final double MIN_INCREASE_M = 15;
        public static final int FIXES_NEEDED = 3;

        private final double radiusM;
        private double closestM = Double.MAX_VALUE;
        private double lastCountedM = -1;
        private int awayStreak;
        private boolean triggered;

        public MissedStopDetector(double radiusM) {
            this.radiusM = radiusM;
        }

        public boolean wasNear() {
            return closestM <= radiusM * 1.5;
        }

        public double closestM() { return closestM; }
        public boolean triggered() { return triggered; }

        /**
         * Feed one fix. Returns true exactly once, on the fix that
         * confirms the stop was passed. Fixes with poor or unknown
         * accuracy are ignored entirely.
         */
        public boolean onFix(double distanceM, double accuracyM) {
            if (triggered) return false;
            if (distanceM < 0) return false;
            if (accuracyM < 0 || accuracyM > MAX_ACCURACY_M) return false;
            if (distanceM < closestM) closestM = distanceM;

            boolean beyond = distanceM > radiusM + BEYOND_M;
            if (!wasNear() || !beyond) {
                awayStreak = 0;
                lastCountedM = -1;
                return false;
            }
            if (lastCountedM < 0) {
                awayStreak = 1;
                lastCountedM = distanceM;
                return false;
            }
            if (distanceM >= lastCountedM + MIN_INCREASE_M) {
                awayStreak++;
                lastCountedM = distanceM;
                if (awayStreak >= FIXES_NEEDED) {
                    triggered = true;
                    return true;
                }
            } else if (distanceM < lastCountedM - MIN_INCREASE_M) {
                // Clearly coming back: restart the streak here.
                awayStreak = 1;
                lastCountedM = distanceM;
            }
            // Small wobble within MIN_INCREASE_M: keep waiting,
            // neither count it nor reset (GPS jitter tolerance).
            return false;
        }
    }

    // --- auto-start ride detection ---

    /**
     * Detects a sustained ride for opt-in auto-start: speed above
     * 15 km/h held for about 60 seconds. A slow fix or a long GPS
     * gap resets it. After triggering it stays latched until a
     * clearly slow fix, so cancelling an auto-started trip while
     * still moving does not immediately restart it.
     */
    public static final class SustainedSpeedDetector {
        public static final double FAST_MPS = 15.0 / 3.6;
        public static final double SLOW_MPS = 2.0;
        public static final long SUSTAIN_MS = 60_000;
        public static final long MAX_GAP_MS = 90_000;

        private long fastAccumMs;
        private long lastFixMs = -1;
        private boolean lastWasFast;
        private boolean latched;

        /** Returns true once when a sustained ride is confirmed. */
        public boolean onFix(double speedMps, long nowMs) {
            if (speedMps < 0) return false;
            long gap = lastFixMs >= 0 ? nowMs - lastFixMs : 0;
            if (gap > MAX_GAP_MS) {
                fastAccumMs = 0;
                lastWasFast = false;
            }
            lastFixMs = nowMs;
            if (latched) {
                if (speedMps < SLOW_MPS) latched = false;
                lastWasFast = speedMps > FAST_MPS;
                return false;
            }
            if (speedMps > FAST_MPS) {
                // Only intervals between two fast fixes count, so
                // a long traffic crawl cannot fake a sustained ride.
                if (lastWasFast && gap > 0 && gap <= MAX_GAP_MS) {
                    fastAccumMs += gap;
                }
                lastWasFast = true;
                if (fastAccumMs >= SUSTAIN_MS) {
                    latched = true;
                    fastAccumMs = 0;
                    return true;
                }
            } else if (speedMps < SLOW_MPS) {
                fastAccumMs = 0;
                lastWasFast = false;
            } else {
                // Traffic crawl: keep accumulated fast time (still
                // riding), but this interval does not add to it.
                lastWasFast = false;
            }
            return false;
        }

        public boolean latched() { return latched; }
    }
}
