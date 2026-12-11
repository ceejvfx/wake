package com.cjd.ziijhaywake;

import java.util.List;
import java.util.Locale;

/**
 * Pure turn-by-turn logic for Wake by CJVFX v0.7: where the rider
 * is along the road route, which turn is next, off-route
 * detection, voice-announce timing, and honest instruction
 * wording. No Android dependencies; desktop tests cover this.
 *
 * Honest limit: OSRM's driving profile approximates jeepney/bus
 * roads. The banner says so; the wake alarm never depends on it.
 */
public final class NavLogic {

    private NavLogic() {}

    public enum Arrow {
        STRAIGHT, LEFT, RIGHT, SLIGHT_LEFT, SLIGHT_RIGHT,
        SHARP_LEFT, SHARP_RIGHT, UTURN, ARRIVE, DEPART, ROUNDABOUT
    }

    public static final class NavState {
        public int stepIndex = -1;      // next maneuver, -1 = none
        public double distanceToTurnM = -1;
        public double offRouteM = -1;   // distance from polyline
        public double progressM = 0;    // along-route position
        public boolean arrived;
    }

    /** Cumulative along-route length at each geometry point. */
    public static double[] cumulative(RouteLogic.Route r) {
        double[] cum = new double[r.points()];
        for (int i = 1; i < r.points(); i++) {
            cum[i] = cum[i - 1] + Geo.distanceMeters(
                    r.lats[i - 1], r.lons[i - 1], r.lats[i], r.lons[i]);
        }
        return cum;
    }

    /**
     * Nearest point on the route polyline to the rider.
     * Returns {offRouteMeters, progressMeters}. Local flat-earth
     * projection around the rider; plenty accurate at city scale.
     */
    public static double[] nearestOnRoute(RouteLogic.Route r,
                                          double lat, double lon) {
        if (r == null || r.points() < 2) return new double[]{-1, 0};
        double[] cum = cumulative(r);
        double kx = 111320.0 * Math.cos(Math.toRadians(lat));
        double ky = 110540.0;
        double bestDist = Double.MAX_VALUE, bestProgress = 0;
        for (int i = 1; i < r.points(); i++) {
            double ax = (r.lons[i - 1] - lon) * kx;
            double ay = (r.lats[i - 1] - lat) * ky;
            double bx = (r.lons[i] - lon) * kx;
            double by = (r.lats[i] - lat) * ky;
            double dx = bx - ax, dy = by - ay;
            double len2 = dx * dx + dy * dy;
            double t = len2 == 0 ? 0
                    : Math.max(0, Math.min(1, -(ax * dx + ay * dy) / len2));
            double px = ax + dx * t, py = ay + dy * t;
            double dist = Math.hypot(px, py);
            if (dist < bestDist) {
                bestDist = dist;
                bestProgress = cum[i - 1] + t * (cum[i] - cum[i - 1]);
            }
        }
        return new double[]{bestDist, bestProgress};
    }

    /**
     * Nearest point on the polyline, as
     * {offRouteMeters, progressMeters, lat, lon, segmentIndex}.
     * The lat/lon is where a rider off the route would join it;
     * drawing uses it so the road line itself is only ever the
     * polyline, never a straight segment from the rider.
     */
    public static double[] nearestPointOnRoute(RouteLogic.Route r,
                                               double lat, double lon) {
        if (r == null || r.points() < 2) {
            return new double[]{-1, 0, lat, lon, -1};
        }
        double[] cum = cumulative(r);
        double kx = 111320.0 * Math.cos(Math.toRadians(lat));
        double ky = 110540.0;
        double bestDist = Double.MAX_VALUE, bestProgress = 0;
        double bestLat = r.lats[0], bestLon = r.lons[0];
        int bestSeg = 0;
        for (int i = 1; i < r.points(); i++) {
            double ax = (r.lons[i - 1] - lon) * kx;
            double ay = (r.lats[i - 1] - lat) * ky;
            double bx = (r.lons[i] - lon) * kx;
            double by = (r.lats[i] - lat) * ky;
            double dx = bx - ax, dy = by - ay;
            double len2 = dx * dx + dy * dy;
            double t = len2 == 0 ? 0
                    : Math.max(0, Math.min(1, -(ax * dx + ay * dy) / len2));
            double px = ax + dx * t, py = ay + dy * t;
            double dist = Math.hypot(px, py);
            if (dist < bestDist) {
                bestDist = dist;
                bestProgress = cum[i - 1] + t * (cum[i] - cum[i - 1]);
                bestLat = r.lats[i - 1] + t * (r.lats[i] - r.lats[i - 1]);
                bestLon = r.lons[i - 1] + t * (r.lons[i] - r.lons[i - 1]);
                bestSeg = i - 1;
            }
        }
        return new double[]{bestDist, bestProgress, bestLat, bestLon,
                bestSeg};
    }

    /** Along-route position of a maneuver (its nearest point). */
    public static double stepProgress(RouteLogic.Route r,
                                      RouteLogic.Step step) {
        return nearestOnRoute(r, step.lat, step.lon)[1];
    }

    /**
     * Next turn for the rider. lastStepIndex keeps progression
     * monotonic (GPS jitter near a corner must not flip back to
     * the turn just passed); pass -1 for a fresh route. A maneuver
     * counts as passed once the rider is 15 m beyond it along the
     * route. The final "arrive" step stays current until the end.
     */
    public static NavState navigate(RouteLogic.Route r, double lat,
                                    double lon, int lastStepIndex) {
        NavState st = new NavState();
        if (r == null || r.points() < 2) return st;
        double[] near = nearestOnRoute(r, lat, lon);
        st.offRouteM = near[0];
        st.progressM = near[1];
        List<RouteLogic.Step> steps = r.steps;
        if (steps.isEmpty()) return st;
        double total = cumulative(r)[r.points() - 1];
        int idx = steps.size() - 1;
        for (int i = 0; i < steps.size(); i++) {
            double at = stepProgress(r, steps.get(i));
            boolean last = i == steps.size() - 1;
            if (last || st.progressM < at + 15) { idx = i; break; }
        }
        if (lastStepIndex > idx && lastStepIndex < steps.size()) {
            idx = lastStepIndex;
        }
        st.stepIndex = idx;
        double at = stepProgress(r, steps.get(idx));
        st.distanceToTurnM = Math.max(0, at - st.progressM);
        st.arrived = "arrive".equals(steps.get(idx).type)
                && (st.distanceToTurnM <= 30
                    || Geo.distanceMeters(lat, lon,
                            r.destLat, r.destLon) <= 50
                    || st.progressM >= total - 15);
        return st;
    }

    /** Off-route: >80 m from the polyline for 3 fixes in a row. */
    public static final class OffRouteDetector {
        public static final double THRESHOLD_M = 80;
        public static final int FIXES_NEEDED = 3;
        private int streak;
        private boolean latched;

        /** True once, when a reroute should be requested. */
        public boolean onFix(double offRouteM) {
            if (offRouteM < 0) return false;
            if (offRouteM > THRESHOLD_M) {
                streak++;
                if (streak >= FIXES_NEEDED && !latched) {
                    latched = true;
                    return true;
                }
            } else {
                streak = 0;
                latched = false;
            }
            return false;
        }

        public void reset() { streak = 0; latched = false; }
        public int streak() { return streak; }
    }

    /**
     * Voice timing: announce a turn once at about 300 m and once
     * at about 50 m. Returns 0 = stay quiet, 1 = far announce,
     * 2 = near announce. Reset when the route changes.
     */
    public static final class Announcer {
        public static final double FAR_M = 300;
        public static final double NEAR_M = 50;
        private int stepIndex = -1;
        private boolean farSaid, nearSaid;

        public int onNav(int idx, double distanceToTurnM) {
            if (idx < 0 || distanceToTurnM < 0) return 0;
            if (idx != stepIndex) {
                stepIndex = idx;
                farSaid = false;
                nearSaid = false;
            }
            if (distanceToTurnM <= NEAR_M && !nearSaid) {
                nearSaid = true;
                farSaid = true;
                return 2;
            }
            if (distanceToTurnM <= FAR_M && !farSaid) {
                farSaid = true;
                return 1;
            }
            return 0;
        }

        public void reset() {
            stepIndex = -1;
            farSaid = false;
            nearSaid = false;
        }
    }

    public static Arrow arrowFor(RouteLogic.Step s) {
        if (s == null) return Arrow.STRAIGHT;
        switch (s.type) {
            case "arrive": return Arrow.ARRIVE;
            case "depart": return Arrow.DEPART;
            case "roundabout": case "rotary": case "roundabout turn":
                return Arrow.ROUNDABOUT;
            default:
                switch (s.modifier) {
                    case "left": return Arrow.LEFT;
                    case "right": return Arrow.RIGHT;
                    case "slight left": return Arrow.SLIGHT_LEFT;
                    case "slight right": return Arrow.SLIGHT_RIGHT;
                    case "sharp left": return Arrow.SHARP_LEFT;
                    case "sharp right": return Arrow.SHARP_RIGHT;
                    case "uturn": return Arrow.UTURN;
                    default: return Arrow.STRAIGHT;
                }
        }
    }

    /** "Turn left onto Quezon Avenue" style instruction. */
    public static String instruction(RouteLogic.Step s) {
        if (s == null) return "";
        String onto = s.name.isEmpty() ? "" : " onto " + s.name;
        String on = s.name.isEmpty() ? "" : " on " + s.name;
        switch (s.type) {
            case "depart":
                return "Head out" + on;
            case "arrive":
                return "Arrive at your stop";
            case "roundabout": case "rotary":
                return s.exit > 0
                        ? "At the roundabout, take exit " + s.exit + onto
                        : "At the roundabout" + onto;
            case "merge":
                return "Merge" + onto;
            case "on ramp":
                return "Take the ramp" + onto;
            case "off ramp":
                return "Take the exit" + onto;
            case "fork":
                return "Keep " + sideWord(s.modifier) + onto;
            case "end of road":
                return "Turn " + sideWord(s.modifier) + onto;
            case "new name":
                return "Continue" + on;
            case "continue":
                if ("uturn".equals(s.modifier)) {
                    return "Make a U-turn" + onto;
                }
                return "Continue straight" + on;
            case "turn":
            default:
                switch (s.modifier) {
                    case "left": return "Turn left" + onto;
                    case "right": return "Turn right" + onto;
                    case "slight left":
                        return "Bear slightly left" + onto;
                    case "slight right":
                        return "Bear slightly right" + onto;
                    case "sharp left":
                        return "Turn sharply left" + onto;
                    case "sharp right":
                        return "Turn sharply right" + onto;
                    case "uturn": return "Make a U-turn" + onto;
                    case "straight": return "Continue straight" + on;
                    default:
                        return s.name.isEmpty() ? "Continue"
                                : "Continue" + on;
                }
        }
    }

    /** Road the rider is on now (name of the step already entered). */
    public static String currentRoad(List<RouteLogic.Step> steps,
                                     int nextIndex) {
        if (steps == null || steps.isEmpty()) return "";
        int i = Math.max(0, Math.min(nextIndex - 1, steps.size() - 1));
        if (nextIndex <= 0) i = 0;
        String n = steps.get(i).name;
        if (n != null && !n.isEmpty()) return n;
        if (nextIndex >= 0 && nextIndex < steps.size()) {
            n = steps.get(nextIndex).name;
            if (n != null) return n;
        }
        return "";
    }

    /** Index of the maneuver after the next one, or -1. */
    public static int thenIndex(List<RouteLogic.Step> steps,
                                int nextIndex) {
        if (steps == null || nextIndex < 0
                || nextIndex + 1 >= steps.size()) return -1;
        return nextIndex + 1;
    }

    /**
     * Step the banner should headline. A "depart" step is where
     * the rider already is, so headlining it reads "Now / <the
     * street you are on>"; headline the next real maneuver
     * instead, like Google Maps.
     */
    public static int bannerStepIndex(List<RouteLogic.Step> steps,
                                      int nextIndex) {
        if (steps == null || nextIndex < 0
                || nextIndex >= steps.size()) return nextIndex;
        if ("depart".equals(steps.get(nextIndex).type)
                && nextIndex + 1 < steps.size()) {
            return nextIndex + 1;
        }
        return nextIndex;
    }

    /** Distance to the banner maneuver (depart length included). */
    public static double bannerDistanceM(List<RouteLogic.Step> steps,
                                         NavState st) {
        if (steps == null || st == null || st.stepIndex < 0
                || st.stepIndex >= steps.size()) {
            return st == null ? -1 : st.distanceToTurnM;
        }
        double d = Math.max(0, st.distanceToTurnM);
        if (bannerStepIndex(steps, st.stepIndex) != st.stepIndex) {
            d += Math.max(0, steps.get(st.stepIndex).distanceM);
        }
        return d;
    }

    /** Banner distance wording: a real distance whenever the
     *  maneuver is still ahead; "Now" only at the corner. */
    public static String bannerDistanceLabel(double distanceM,
                                             boolean arrived) {
        if (arrived) return "Arriving";
        if (distanceM < 0) return "--";
        if (distanceM < 15) return "Now";
        return Geo.formatDistance(distanceM);
    }

    /** Big bottom-bar ETA: "12 min", "1 h 5 min", "--". */
    public static String etaMinutesLabel(double seconds) {
        if (seconds < 0) return "--";
        long min = Math.max(1, Math.round(seconds / 60.0));
        if (min < 60) return min + " min";
        long h = min / 60, m = min % 60;
        return h + " h" + (m > 0 ? " " + m + " min" : "");
    }

    private static String sideWord(String modifier) {
        if (modifier == null || modifier.isEmpty()) return "straight";
        return modifier;
    }

    /** Spoken line for an announce level (1 far, 2 near). */
    public static String spoken(RouteLogic.Step s, int level,
                                double distanceToTurnM) {
        String ins = instruction(s);
        if (s != null && "arrive".equals(s.type)) {
            return level == 2 ? "Arriving at your stop."
                    : "Your stop is coming up in about "
                            + spokenDistance(distanceToTurnM) + ".";
        }
        if (level == 2) return ins + ".";
        return "In about " + spokenDistance(distanceToTurnM)
                + ", " + lowerFirst(ins) + ".";
    }

    public static String spokenDistance(double meters) {
        if (meters < 1000) {
            long rounded = Math.max(50, Math.round(meters / 50.0) * 50);
            return rounded + " meters";
        }
        return String.format(Locale.US, "%.1f kilometers", meters / 1000);
    }

    private static String lowerFirst(String s) {
        if (s.isEmpty()) return s;
        return Character.toLowerCase(s.charAt(0)) + s.substring(1);
    }
}
