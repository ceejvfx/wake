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
        sb.append("\nThis is a one-time snapshot, not live tracking."
                + " It will not update as I move; live sharing"
                + " is not included yet.");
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

    // --- ride modes (jeep/bus honest approximation) ---

    public static final int RIDE_GENERAL = 0;
    public static final int RIDE_JEEPNEY = 1;
    public static final int RIDE_BUS = 2;

    public static String rideModeName(int mode) {
        return mode == RIDE_JEEPNEY ? "Jeepney"
                : mode == RIDE_BUS ? "Bus" : "General";
    }

    /** Fastest plausible speed, for the GPS jump-over cap. */
    public static double rideModeMaxMps(int mode) {
        return mode == RIDE_JEEPNEY ? 15.0
                : mode == RIDE_BUS ? 22.0 : 30.0;
    }

    /** Suggested wake radius; a suggestion only, never forced. */
    public static double rideModeSuggestedRadiusM(int mode) {
        return mode == RIDE_BUS ? 800
                : mode == RIDE_JEEPNEY ? 500 : 500;
    }

    public static String rideModeNote(int mode) {
        if (mode == RIDE_JEEPNEY) return "Jeepney mode: the road "
                + "line is only an approximation \u2014 your jeep "
                + "follows its route and stops often, so the ETA "
                + "is a range at your current speed, stops not "
                + "counted. No traffic data is used.";
        if (mode == RIDE_BUS) return "Bus mode: the road line is "
                + "only an approximation \u2014 your bus follows "
                + "its route and stops, so the ETA is a range at "
                + "your current speed, stops not counted. No "
                + "traffic data is used.";
        return "ETA is from your current speed only. No traffic "
                + "data is used.";
    }

    /**
     * Speed-based ETA label. General mode: one honest number at
     * the smoothed closing speed. Jeep/bus: a range (current
     * speed, and 60% of it for stops/slowdowns) because a single
     * number would pretend to know the stops ahead.
     */
    public static String etaRangeLabel(double distanceM, double radiusM,
                                       double closingMps, int mode) {
        long eta = Geo.etaSeconds(distanceM, radiusM, closingMps);
        if (eta < 0) return "--";
        if (eta == 0) return "at your stop";
        if (mode == RIDE_GENERAL) return Geo.formatEta(eta);
        long slow = Math.round(eta / 0.6);
        return Geo.formatEta(eta) + " to " + Geo.formatEta(slow)
                + " (stops not counted)";
    }

    /**
     * Smoothed closing speed toward the stop for the ETA.
     * Blends GPS speed with how fast the distance is actually
     * shrinking, so heading the wrong way or crawling in traffic
     * honestly stretches the ETA instead of faking it. Stale or
     * teleporting fixes are ignored.
     */
    public static final class SpeedEta {
        private double prevDistM = -1;
        private long prevAtMs = -1;
        private double closingMps = -1;

        public double onFix(double distanceM, double gpsSpeedMps,
                            long nowMs) {
            double sample = -1;
            if (prevDistM >= 0 && prevAtMs > 0) {
                double dt = (nowMs - prevAtMs) / 1000.0;
                if (dt >= 1 && dt <= 120) {
                    double closing = (prevDistM - distanceM) / dt;
                    if (closing > -5 && closing < 45) sample = closing;
                }
            }
            if (sample < 0 && gpsSpeedMps >= 0) sample = gpsSpeedMps;
            else if (sample >= 0 && gpsSpeedMps >= 0) {
                sample = 0.65 * sample + 0.35 * gpsSpeedMps;
            }
            if (sample >= 0) {
                closingMps = closingMps < 0 ? sample
                        : 0.55 * closingMps + 0.45 * sample;
                if (closingMps < 0) closingMps = 0;
            }
            prevDistM = distanceM;
            prevAtMs = nowMs;
            return closingMps;
        }

        public double closingMps() { return closingMps; }
        public void reset() {
            prevDistM = -1; prevAtMs = -1; closingMps = -1;
        }
    }

    // --- alarm trust gate (accuracy + staleness) ---

    public static final long MAX_FIX_AGE_MS = 30_000;

    /**
     * May this fix fire the wake alarm? Audit fix: any fix used
     * to fire it, including a stale cached fix from before the
     * trip and a coarse network fix hundreds of meters off.
     * Fresh fixes inside the radius fire when accuracy is sane
     * for the radius, or when even the worst case is inside.
     */
    public static boolean alarmTrusted(double distanceM, double radiusM,
                                       double accuracyM, long ageMs) {
        if (distanceM < 0 || distanceM > radiusM) return false;
        if (ageMs < 0 || ageMs > MAX_FIX_AGE_MS) return false;
        if (accuracyM < 0) return distanceM <= radiusM * 0.8;
        if (distanceM + accuracyM <= radiusM) return true;
        if (accuracyM <= Math.max(75, radiusM * 0.5)) return true;
        return distanceM <= radiusM * 0.5 && accuracyM <= radiusM;
    }

    /** Early warning is gentler, so its gate is looser, but a
     *  stale fix still must not fire it. */
    public static boolean earlyTrusted(double distanceM, double radiusM,
                                       double accuracyM, long ageMs) {
        if (ageMs < 0 || ageMs > MAX_FIX_AGE_MS) return false;
        if (distanceM <= radiusM || distanceM > radiusM * 2) return false;
        return accuracyM < 0 || accuracyM <= Math.max(150, radiusM);
    }

    /**
     * Closest approach of the segment between two fixes to the
     * stop. Arms missed-stop rescue even when one GPS gap jumps
     * clean over the stop and neither endpoint was ever near.
     */
    public static double segmentClosestM(double lat1, double lon1,
                                         double lat2, double lon2,
                                         double destLat, double destLon) {
        double kx = 111320.0 * Math.cos(Math.toRadians(destLat));
        double ky = 110540.0;
        double ax = (lon1 - destLon) * kx, ay = (lat1 - destLat) * ky;
        double bx = (lon2 - destLon) * kx, by = (lat2 - destLat) * ky;
        double dx = bx - ax, dy = by - ay;
        double len2 = dx * dx + dy * dy;
        double t = len2 <= 0 ? 0
                : Math.max(0, Math.min(1, -(ax * dx + ay * dy) / len2));
        return Math.hypot(ax + t * dx, ay + t * dy);
    }

    /** Plain-text crash report the user can copy and send. */
    public static String crashReport(String appVersion, String device,
                                     String whenLabel, String stack) {
        return "Wake by CJVFX crash report\n"
                + "Version: " + appVersion + "\n"
                + "Phone: " + device + "\n"
                + "When: " + whenLabel + "\n\n"
                + (stack == null ? "(no details)" : stack);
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
            return onFix(distanceM, accuracyM, distanceM);
        }

        /**
         * As above, plus the closest approach of the segment
         * from the previous fix to this one. A fast ride with a
         * long GPS gap can jump over the stop with neither
         * endpoint inside 1.5 x radius; the segment still arms
         * the detector. Segment arming tolerates accuracy up to
         * 150 m; the beyond-streak still needs good fixes.
         */
        public boolean onFix(double distanceM, double accuracyM,
                             double segmentClosestM) {
            if (triggered) return false;
            if (distanceM < 0) return false;
            if (accuracyM < 0 || accuracyM > 150) return false;
            if (segmentClosestM >= 0 && segmentClosestM < closestM) {
                closestM = segmentClosestM;
            }
            if (accuracyM > MAX_ACCURACY_M) return false;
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
