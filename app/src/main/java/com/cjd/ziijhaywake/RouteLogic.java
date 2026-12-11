package com.cjd.ziijhaywake;

import java.io.UnsupportedEncodingException;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Pure road-route logic for Wake by CJVFX v0.6: OSRM response
 * parsing, refresh throttling and the on-device route cache
 * format. No Android dependencies, so the desktop tests exercise
 * exactly this code. The network fetch itself lives in MapView.
 *
 * Routes come from the public OSRM demo router (driving profile,
 * the roads jeepneys and buses use). No API key. When there is
 * no route (offline, no road, server error) the map falls back
 * to a faint dotted straight guide and says so. The road line
 * itself is only ever the OSRM polyline: a rider joining a
 * cached route mid-way gets the route trimmed to the nearest
 * road point, never a solid straight segment across buildings.
 */
public final class RouteLogic {

    private RouteLogic() {}

    /** One turn instruction from OSRM (maneuver + street). */
    public static final class Step {
        public final String type;     // turn, depart, arrive, fork...
        public final String modifier; // left, slight right, uturn...
        public final String name;     // street name, may be empty
        public final double distanceM; // length of this step
        public final double durationS;
        public final double lat, lon;  // maneuver location
        public final int exit;         // roundabout exit, else 0

        public Step(String type, String modifier, String name,
                    double distanceM, double durationS,
                    double lat, double lon, int exit) {
            this.type = type == null ? "" : type;
            this.modifier = modifier == null ? "" : modifier;
            this.name = name == null ? "" : name;
            this.distanceM = distanceM; this.durationS = durationS;
            this.lat = lat; this.lon = lon; this.exit = exit;
        }
    }

    /** One road route: geometry points plus road distance/time. */
    public static final class Route {
        public final double[] lats;
        public final double[] lons;
        public final double distanceM;   // road distance, meters
        public final double durationS;   // road time, seconds
        public final double fromLat, fromLon; // requested start
        public final double destLat, destLon; // requested stop
        public final long fetchedAtMs;
        public final List<Step> steps;

        public Route(double[] lats, double[] lons, double distanceM,
                     double durationS, double fromLat, double fromLon,
                     double destLat, double destLon, long fetchedAtMs) {
            this(lats, lons, distanceM, durationS, fromLat, fromLon,
                    destLat, destLon, fetchedAtMs, new ArrayList<>());
        }

        public Route(double[] lats, double[] lons, double distanceM,
                     double durationS, double fromLat, double fromLon,
                     double destLat, double destLon, long fetchedAtMs,
                     List<Step> steps) {
            this.lats = lats; this.lons = lons;
            this.distanceM = distanceM; this.durationS = durationS;
            this.fromLat = fromLat; this.fromLon = fromLon;
            this.destLat = destLat; this.destLon = destLon;
            this.fetchedAtMs = fetchedAtMs;
            this.steps = steps == null ? new ArrayList<>() : steps;
        }

        public int points() { return lats.length; }
    }

    // Refresh policy: fetch a fresh route when the rider has moved
    // at least 150 m since the route was requested (but never more
    // than once per 10 s), or after 30 s if they moved at least
    // 40 m, or right away when the destination changes. Failed
    // attempts (offline) retry at most once per 30 s so the app
    // never hammers the free router.
    public static final double REFRESH_MOVE_M = 150;
    public static final double REFRESH_SLOW_MOVE_M = 40;
    public static final long REFRESH_MIN_GAP_MS = 10_000;
    public static final long REFRESH_AGE_MS = 30_000;
    public static final long RETRY_GAP_MS = 30_000;
    public static final double DEST_CHANGED_M = 50;

    public static String urlFor(double fromLat, double fromLon,
                                double destLat, double destLon) {
        // OSRM wants lon,lat order.
        return String.format(Locale.US,
                "https://router.project-osrm.org/route/v1/driving/"
                + "%.6f,%.6f;%.6f,%.6f"
                + "?overview=full&geometries=geojson&steps=true",
                fromLon, fromLat, destLon, destLat);
    }

    /** Prefs key for the cached route to one destination. */
    public static String cacheKeyFor(double destLat, double destLon) {
        return "route_" + Math.round(destLat * 1000) + "_"
                + Math.round(destLon * 1000);
    }

    /**
     * Should we ask OSRM for a fresh route now?
     * route may be null (none yet, or last attempt failed).
     * lastAttemptMs is when we last tried, success or failure.
     */
    public static boolean shouldRefresh(Route route, long lastAttemptMs,
                                        double userLat, double userLon,
                                        double destLat, double destLon,
                                        long nowMs) {
        long sinceAttempt = nowMs - lastAttemptMs;
        if (route == null) {
            return lastAttemptMs <= 0 || sinceAttempt >= RETRY_GAP_MS;
        }
        double destMoved = Geo.distanceMeters(route.destLat, route.destLon,
                destLat, destLon);
        if (destMoved > DEST_CHANGED_M) {
            return sinceAttempt >= 2_000;
        }
        double moved = Geo.distanceMeters(route.fromLat, route.fromLon,
                userLat, userLon);
        // Off the polyline (e.g. joined a cached route from
        // somewhere else): reroute from here so the fresh route
        // starts at the rider. Throttled to once per 20 s.
        if (NavLogic.nearestOnRoute(route, userLat, userLon)[0] > 80
                && sinceAttempt >= 20_000) {
            return true;
        }
        long age = nowMs - route.fetchedAtMs;
        if (moved >= REFRESH_MOVE_M && sinceAttempt >= REFRESH_MIN_GAP_MS) {
            return true;
        }
        return moved >= REFRESH_SLOW_MOVE_M && age >= REFRESH_AGE_MS
                && sinceAttempt >= REFRESH_MIN_GAP_MS;
    }

    /**
     * Is a cached route still honest to draw for this rider/stop?
     * Same stop, and the rider is within 1 km of some point on
     * the polyline (not necessarily its start: joining mid-route
     * is fine because drawing trims to the nearest road point).
     * Farther than that, the route says nothing about this ride.
     */
    public static boolean usableFor(Route route, double userLat,
                                    double userLon, double destLat,
                                    double destLon) {
        if (route == null || route.points() < 2) return false;
        if (Geo.distanceMeters(route.destLat, route.destLon,
                destLat, destLon) > DEST_CHANGED_M) return false;
        return NavLogic.nearestOnRoute(route, userLat, userLon)[0]
                <= 1000;
    }

    /**
     * The part of the route still ahead of the rider: geometry
     * from the nearest point on the polyline to the stop, with
     * remaining distance/time and only the steps still ahead.
     * This is what gets drawn and navigated, so a cached route
     * whose start is far behind never produces a straight
     * segment from the rider across buildings.
     */
    public static Route trimmedFor(Route route, double userLat,
                                   double userLon) {
        if (route == null || route.points() < 2) return route;
        double[] near = NavLogic.nearestPointOnRoute(route,
                userLat, userLon);
        int seg = (int) near[4];
        if (seg < 0) return route;
        double[] cum = NavLogic.cumulative(route);
        double total = cum[cum.length - 1];
        double progress = near[1];
        // Already at the start: nothing to trim.
        if (progress < 1) return route;
        List<Double> la = new ArrayList<>();
        List<Double> lo = new ArrayList<>();
        la.add(near[2]); lo.add(near[3]);
        for (int i = seg + 1; i < route.points(); i++) {
            la.add(route.lats[i]);
            lo.add(route.lons[i]);
        }
        if (la.size() < 2) { // at/past the final point
            la.add(route.lats[route.points() - 1]);
            lo.add(route.lons[route.points() - 1]);
        }
        double[] lats = new double[la.size()];
        double[] lons = new double[lo.size()];
        for (int i = 0; i < la.size(); i++) {
            lats[i] = la.get(i); lons[i] = lo.get(i);
        }
        double remaining = Math.max(0, total - progress);
        double frac = total > 0 ? remaining / total : 0;
        List<Step> steps = new ArrayList<>();
        for (Step st : route.steps) {
            boolean last = st == route.steps.get(route.steps.size() - 1);
            if (last || NavLogic.stepProgress(route, st)
                    >= progress - 15) {
                steps.add(st);
            }
        }
        return new Route(lats, lons,
                route.distanceM > 0 ? route.distanceM * frac : remaining,
                route.durationS > 0 ? route.durationS * frac : 0,
                userLat, userLon, route.destLat, route.destLon,
                route.fetchedAtMs, steps);
    }

    /**
     * Parse an OSRM route response (geometries=geojson). Returns
     * null for NoRoute, errors, or anything malformed. Hand-rolled
     * scanning instead of a JSON library keeps the APK light and
     * the code desktop-testable; it only reads the fields we need.
     * Coordinates in GeoJSON are [lon, lat] pairs.
     */
    public static Route parseOsrm(String json, double fromLat,
                                  double fromLon, double destLat,
                                  double destLon, long nowMs) {
        if (json == null || json.isEmpty()) return null;
        if (!json.contains("\"code\":\"Ok\"")
                && !json.contains("\"code\": \"Ok\"")) return null;
        // With steps=true each step carries its own geometry and
        // the legs come first, so the route overview geometry is
        // the one after "weight_name". Fall back to the first
        // coordinates for steps=false style responses.
        int anchor = json.indexOf("\"weight_name\"");
        int coordKey = anchor >= 0
                ? json.indexOf("\"coordinates\"", anchor)
                : json.indexOf("\"coordinates\"");
        if (coordKey < 0) return null;
        int open = json.indexOf('[', coordKey);
        if (open < 0) return null;
        // Find the matching close of the coordinates array.
        int depth = 0, close = -1;
        for (int i = open; i < json.length(); i++) {
            char ch = json.charAt(i);
            if (ch == '[') depth++;
            else if (ch == ']') {
                depth--;
                if (depth == 0) { close = i; break; }
            }
        }
        if (close < 0) return null;
        List<Double> lats = new ArrayList<>();
        List<Double> lons = new ArrayList<>();
        int i = open;
        while (i < close) {
            int pairOpen = json.indexOf('[', i + 1);
            if (pairOpen < 0 || pairOpen >= close) break;
            int pairClose = json.indexOf(']', pairOpen);
            if (pairClose < 0 || pairClose > close) break;
            String pair = json.substring(pairOpen + 1, pairClose);
            int comma = pair.indexOf(',');
            if (comma > 0) {
                try {
                    double lon = Double.parseDouble(
                            pair.substring(0, comma).trim());
                    double lat = Double.parseDouble(
                            pair.substring(comma + 1).trim());
                    if (lat >= -90 && lat <= 90
                            && lon >= -180 && lon <= 180) {
                        lons.add(lon);
                        lats.add(lat);
                    }
                } catch (NumberFormatException ignored) {
                    // skip a malformed pair, keep the rest
                }
            }
            i = pairClose;
        }
        if (lats.size() < 2) return null;
        // Route totals sit after the overview geometry; earlier
        // distance/duration values belong to individual steps.
        String tail = json.substring(close);
        double distance = numberAfter(tail, "\"distance\"");
        double duration = numberAfter(tail, "\"duration\"");
        if (distance < 0) distance = numberAfter(json, "\"distance\"");
        if (duration < 0) duration = numberAfter(json, "\"duration\"");
        if (distance < 0) distance = pathLength(lats, lons);
        // Cap the point count so drawing stays smooth on cheap
        // phones even for very long routes.
        int n = lats.size();
        int stride = Math.max(1, (n + 1999) / 2000);
        List<Double> keepLat = new ArrayList<>();
        List<Double> keepLon = new ArrayList<>();
        for (int k = 0; k < n; k += stride) {
            keepLat.add(lats.get(k));
            keepLon.add(lons.get(k));
        }
        if ((n - 1) % stride != 0) {
            keepLat.add(lats.get(n - 1));
            keepLon.add(lons.get(n - 1));
        }
        double[] la = new double[keepLat.size()];
        double[] lo = new double[keepLon.size()];
        for (int k = 0; k < la.length; k++) {
            la[k] = keepLat.get(k);
            lo[k] = keepLon.get(k);
        }
        return new Route(la, lo, distance, duration,
                fromLat, fromLon, destLat, destLon, nowMs,
                parseSteps(json));
    }

    /**
     * Parse legs[0].steps[] maneuvers. Each step object is cut
     * out by brace balancing (string-aware), then the fields we
     * need are read from it. Malformed steps are skipped.
     */
    static List<Step> parseSteps(String json) {
        List<Step> out = new ArrayList<>();
        int stepsKey = json.indexOf("\"steps\"");
        if (stepsKey < 0) return out;
        int open = json.indexOf('[', stepsKey);
        if (open < 0) return out;
        int i = open + 1;
        while (i < json.length()) {
            int objOpen = json.indexOf('{', i);
            int arrClose = json.indexOf(']', i);
            if (objOpen < 0 || (arrClose >= 0 && arrClose < objOpen)) break;
            int objClose = matchingBrace(json, objOpen);
            if (objClose < 0) break;
            Step step = parseStep(json.substring(objOpen, objClose + 1));
            if (step != null) out.add(step);
            i = objClose + 1;
        }
        return out;
    }

    private static int matchingBrace(String s, int open) {
        int depth = 0;
        boolean inString = false, escaped = false;
        for (int i = open; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (inString) {
                if (escaped) escaped = false;
                else if (ch == '\\') escaped = true;
                else if (ch == '"') inString = false;
            } else if (ch == '"') inString = true;
            else if (ch == '{') depth++;
            else if (ch == '}') {
                depth--;
                if (depth == 0) return i;
            }
        }
        return -1;
    }

    private static Step parseStep(String obj) {
        int manKey = obj.indexOf("\"maneuver\"");
        if (manKey < 0) return null;
        int manOpen = obj.indexOf('{', manKey);
        if (manOpen < 0) return null;
        int manClose = matchingBrace(obj, manOpen);
        if (manClose < 0) return null;
        String maneuver = obj.substring(manOpen, manClose + 1);
        String type = stringAfter(maneuver, "\"type\"");
        String modifier = stringAfter(maneuver, "\"modifier\"");
        double exitNum = numberAfter(maneuver, "\"exit\"");
        double lat = Double.NaN, lon = Double.NaN;
        int locKey = maneuver.indexOf("\"location\"");
        if (locKey >= 0) {
            int lb = maneuver.indexOf('[', locKey);
            int rb = lb >= 0 ? maneuver.indexOf(']', lb) : -1;
            if (lb >= 0 && rb > lb) {
                String[] pair = maneuver.substring(lb + 1, rb).split(",");
                if (pair.length == 2) {
                    try {
                        lon = Double.parseDouble(pair[0].trim());
                        lat = Double.parseDouble(pair[1].trim());
                    } catch (NumberFormatException ignored) {}
                }
            }
        }
        if (type.isEmpty() || Double.isNaN(lat) || Double.isNaN(lon)) {
            return null;
        }
        // Step-level fields live after the maneuver object; the
        // street name may also appear inside intersections, so
        // only trust name/distance/duration from the tail.
        String tail = obj.substring(manClose);
        String name = stringAfter(tail, "\"name\"");
        double distance = numberAfter(tail, "\"distance\"");
        double duration = numberAfter(tail, "\"duration\"");
        return new Step(type, modifier, name,
                Math.max(0, distance), Math.max(0, duration),
                lat, lon, exitNum > 0 ? (int) exitNum : 0);
    }

    /** Read a JSON string value, unescaping the common escapes. */
    private static String stringAfter(String json, String key) {
        int at = json.indexOf(key);
        if (at < 0) return "";
        int colon = json.indexOf(':', at + key.length());
        if (colon < 0) return "";
        int s = colon + 1;
        while (s < json.length()
                && Character.isWhitespace(json.charAt(s))) s++;
        if (s >= json.length() || json.charAt(s) != '"') return "";
        StringBuilder sb = new StringBuilder();
        for (int i = s + 1; i < json.length(); i++) {
            char ch = json.charAt(i);
            if (ch == '\\' && i + 1 < json.length()) {
                char esc = json.charAt(++i);
                switch (esc) {
                    case 'n': sb.append('\n'); break;
                    case 't': sb.append('\t'); break;
                    case 'r': sb.append('\r'); break;
                    case 'u':
                        if (i + 4 < json.length()) {
                            try {
                                sb.append((char) Integer.parseInt(
                                        json.substring(i + 1, i + 5), 16));
                                i += 4;
                            } catch (NumberFormatException e) {
                                sb.append('u');
                            }
                        }
                        break;
                    default: sb.append(esc);
                }
            } else if (ch == '"') {
                return sb.toString();
            } else {
                sb.append(ch);
            }
        }
        return sb.toString();
    }

    private static double numberAfter(String json, String key) {
        int at = json.indexOf(key);
        if (at < 0) return -1;
        int colon = json.indexOf(':', at + key.length());
        if (colon < 0) return -1;
        int s = colon + 1;
        while (s < json.length()
                && Character.isWhitespace(json.charAt(s))) s++;
        int e = s;
        while (e < json.length()
                && "-+0123456789.eE".indexOf(json.charAt(e)) >= 0) e++;
        if (e == s) return -1;
        try {
            return Double.parseDouble(json.substring(s, e));
        } catch (NumberFormatException ex) {
            return -1;
        }
    }

    private static double pathLength(List<Double> lats, List<Double> lons) {
        double total = 0;
        for (int k = 1; k < lats.size(); k++) {
            total += Geo.distanceMeters(lats.get(k - 1), lons.get(k - 1),
                    lats.get(k), lons.get(k));
        }
        return total;
    }

    // --- Cache format (SharedPreferences string) ---
    // fetchedAt;fromLat,fromLon;destLat,destLon;distance;duration;
    // then space-separated lat,lon points (downsampled to ~400).

    public static String encode(Route r) {
        if (r == null) return "";
        StringBuilder sb = new StringBuilder();
        sb.append(r.fetchedAtMs).append(';');
        sb.append(fmt(r.fromLat)).append(',').append(fmt(r.fromLon))
                .append(';');
        sb.append(fmt(r.destLat)).append(',').append(fmt(r.destLon))
                .append(';');
        sb.append(Math.round(r.distanceM)).append(';');
        sb.append(Math.round(r.durationS)).append(';');
        int n = r.points();
        int stride = Math.max(1, (n + 399) / 400);
        boolean first = true;
        for (int k = 0; k < n; k += stride) {
            if (!first) sb.append(' ');
            first = false;
            sb.append(fmt(r.lats[k])).append(',').append(fmt(r.lons[k]));
        }
        if ((n - 1) % stride != 0) {
            sb.append(' ').append(fmt(r.lats[n - 1]))
                    .append(',').append(fmt(r.lons[n - 1]));
        }
        // Turn steps, so cached routes keep navigation offline.
        sb.append(';');
        boolean firstStep = true;
        for (Step st : r.steps) {
            if (!firstStep) sb.append('|');
            firstStep = false;
            sb.append(fmt(st.lat)).append(',').append(fmt(st.lon))
                    .append(',').append(Math.round(st.distanceM))
                    .append(',').append(st.exit)
                    .append(',').append(enc(st.type))
                    .append(',').append(enc(st.modifier))
                    .append(',').append(enc(st.name));
        }
        return sb.toString();
    }

    private static String enc(String s) {
        try {
            return URLEncoder.encode(s, "UTF-8");
        } catch (UnsupportedEncodingException e) {
            return "";
        }
    }

    private static String dec(String s) {
        try {
            return URLDecoder.decode(s, "UTF-8");
        } catch (Exception e) {
            return "";
        }
    }

    public static Route decode(String s) {
        if (s == null || s.isEmpty()) return null;
        try {
            String[] parts = s.split(";", -1);
            if (parts.length != 6 && parts.length != 7) return null;
            long fetchedAt = Long.parseLong(parts[0].trim());
            double[] from = pair(parts[1]);
            double[] dest = pair(parts[2]);
            double distance = Double.parseDouble(parts[3].trim());
            double duration = Double.parseDouble(parts[4].trim());
            String[] pts = parts[5].trim().split("\\s+");
            if (pts.length < 2) return null;
            double[] la = new double[pts.length];
            double[] lo = new double[pts.length];
            for (int k = 0; k < pts.length; k++) {
                double[] p = pair(pts[k]);
                la[k] = p[0]; lo[k] = p[1];
            }
            List<Step> steps = new ArrayList<>();
            if (parts.length == 7 && !parts[6].trim().isEmpty()) {
                for (String item : parts[6].split("\\|", -1)) {
                    String[] f = item.split(",", -1);
                    if (f.length != 7) continue;
                    steps.add(new Step(dec(f[4]), dec(f[5]), dec(f[6]),
                            Double.parseDouble(f[2]), 0,
                            Double.parseDouble(f[0]),
                            Double.parseDouble(f[1]),
                            Integer.parseInt(f[3])));
                }
            }
            return new Route(la, lo, distance, duration,
                    from[0], from[1], dest[0], dest[1], fetchedAt, steps);
        } catch (Exception e) {
            return null;
        }
    }

    private static double[] pair(String s) {
        int comma = s.indexOf(',');
        return new double[]{
                Double.parseDouble(s.substring(0, comma).trim()),
                Double.parseDouble(s.substring(comma + 1).trim())};
    }

    private static String fmt(double v) {
        return String.format(Locale.US, "%.6f", v);
    }
}
