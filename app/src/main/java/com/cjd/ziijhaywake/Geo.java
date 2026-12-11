package com.cjd.ziijhaywake;

import java.util.Locale;

/** Pure location math for Wake by CJVFX. No Android dependencies,
 *  so the desktop tests exercise exactly this code. */
public final class Geo {

    private Geo() {}

    private static final double EARTH_R = 6371000.0;

    /** Great-circle distance in meters (haversine). */
    public static double distanceMeters(double lat1, double lon1,
                                        double lat2, double lon2) {
        double dLat = Math.toRadians(lat2 - lat1);
        double dLon = Math.toRadians(lon2 - lon1);
        double a = Math.sin(dLat / 2) * Math.sin(dLat / 2)
                + Math.cos(Math.toRadians(lat1))
                * Math.cos(Math.toRadians(lat2))
                * Math.sin(dLon / 2) * Math.sin(dLon / 2);
        return 2 * EARTH_R * Math.asin(Math.min(1, Math.sqrt(a)));
    }

    /**
     * Adaptive GPS polling interval. Far away we check rarely to
     * save battery; close to the stop we check often so the wake
     * moment is not missed. Interval also never lets the user
     * travel more than half the remaining distance between fixes
     * at the current speed (when speed is known).
     */
    public static long pollIntervalMs(double distanceM, double radiusM,
                                      double speedMps) {
        double remaining = Math.max(0, distanceM - radiusM);
        long base;
        if (remaining > 20000) base = 60000;
        else if (remaining > 10000) base = 30000;
        else if (remaining > 5000) base = 20000;
        else if (remaining > 2000) base = 10000;
        else if (remaining > 1000) base = 5000;
        else if (remaining > 300) base = 3000;
        else base = 1500;
        if (speedMps > 1 && remaining > 0) {
            long bySpeed = (long) (remaining * 0.5 / speedMps * 1000);
            base = Math.min(base, Math.max(1500, bySpeed));
        }
        return base;
    }

    /**
     * Effective GPS interval honoring the user's choice
     * (fixedSec: 0 = Auto/adaptive, else 1/3/5/10/30 seconds).
     * Safety floor: within twice the wake radius the app never
     * waits longer than the adaptive interval, so a slow chosen
     * interval can never sleep through the stop. Offline
     * navigation uses the same fixes against the cached route.
     */
    public static long effectivePollMs(int fixedSec, double distanceM,
                                       double radiusM, double speedMps) {
        return effectivePollMs(fixedSec, distanceM, radiusM, speedMps, 25.0);
    }

    /**
     * As above, with the fastest speed this ride could plausibly
     * reach (jeep/bus mode lowers it). Audit fix: a fixed 30 s
     * interval used to be honored until twice the radius, so at
     * highway speed one gap could jump clean over a small wake
     * radius. Now the interval is always capped so the rider
     * cannot cover more than about 70% of the remaining distance
     * to the radius edge in one gap, at the known speed or, when
     * speed is unknown, at the plausible maximum. The cap
     * shrinks geometrically on approach, so no single gap can
     * leap from outside to past the stop.
     */
    public static long effectivePollMs(int fixedSec, double distanceM,
                                       double radiusM, double speedMps,
                                       double assumedMaxMps) {
        long adaptive = pollIntervalMs(distanceM, radiusM, speedMps);
        long chosen = fixedSec <= 0 ? adaptive
                : (distanceM <= radiusM * 2
                        ? Math.min(fixedSec * 1000L, adaptive)
                        : fixedSec * 1000L);
        double remaining = Math.max(0, distanceM - radiusM);
        if (remaining <= 0) return Math.min(chosen, 1500L);
        double capSpeed = speedMps > 1 ? speedMps
                : Math.max(5.0, assumedMaxMps);
        long jumpCap = Math.max(1500L,
                (long) (remaining * 0.7 / capSpeed * 1000));
        return Math.min(chosen, jumpCap);
    }

    /** Minimum movement between fixes, paired with the interval. */
    public static float minDistanceM(double distanceM, double radiusM) {
        double remaining = Math.max(0, distanceM - radiusM);
        if (remaining > 10000) return 100f;
        if (remaining > 5000) return 50f;
        if (remaining > 2000) return 25f;
        if (remaining > 1000) return 10f;
        return 0f;
    }

    /** Min-distance paired with the interval, also capped so the
     *  movement gate alone can never skip over the stop. */
    public static float minDistanceM(double distanceM, double radiusM,
                                     double speedMps) {
        double remaining = Math.max(0, distanceM - radiusM);
        float base = minDistanceM(distanceM, radiusM);
        return (float) Math.min(base, remaining * 0.5);
    }

    /** ETA in seconds, or -1 when speed is unknown/too slow. */
    public static long etaSeconds(double distanceM, double radiusM,
                                  double speedMps) {
        double remaining = Math.max(0, distanceM - radiusM);
        if (remaining == 0) return 0;
        if (speedMps < 0.8) return -1;
        return Math.round(remaining / speedMps);
    }

    public static String formatDistance(double meters) {
        if (meters < 1000) {
            return String.format(Locale.US, "%d m", Math.round(meters));
        }
        if (meters < 10000) {
            return String.format(Locale.US, "%.1f km", meters / 1000);
        }
        return String.format(Locale.US, "%.0f km", meters / 1000);
    }

    public static String formatEta(long seconds) {
        if (seconds < 0) return "";
        if (seconds < 60) return "under a minute";
        long min = Math.round(seconds / 60.0);
        if (min < 60) return "about " + min + (min == 1 ? " min" : " min");
        long h = min / 60, m = min % 60;
        return "about " + h + " h" + (m > 0 ? " " + m + " min" : "");
    }

    public static double clampRadius(double meters) {
        return Math.max(100, Math.min(5000, meters));
    }

    // --- Slippy-map tile math (OpenStreetMap) ---

    public static double lonToTileX(double lon, int zoom) {
        return (lon + 180.0) / 360.0 * (1 << zoom);
    }

    public static double latToTileY(double lat, int zoom) {
        double r = Math.toRadians(Math.max(-85.05, Math.min(85.05, lat)));
        return (1 - Math.log(Math.tan(r) + 1 / Math.cos(r)) / Math.PI)
                / 2 * (1 << zoom);
    }

    public static double tileXToLon(double x, int zoom) {
        return x / (1 << zoom) * 360.0 - 180.0;
    }

    public static double tileYToLat(double y, int zoom) {
        double n = Math.PI - 2 * Math.PI * y / (1 << zoom);
        return Math.toDegrees(Math.atan(Math.sinh(n)));
    }

    /** Ground meters per screen pixel at a latitude/zoom. */
    public static double metersPerPixel(double lat, int zoom) {
        return 156543.03392 * Math.cos(Math.toRadians(lat)) / (1 << zoom);
    }

    // --- Fractional (continuous) zoom, Google-Maps style ---
    // The map zooms smoothly through fractional levels; tiles are
    // drawn from the integer base level below, scaled up by
    // tileScale (1..2), so the picture never jumps or blanks
    // while the next level loads.

    public static final double MIN_ZOOM = 3.0;
    public static final double MAX_ZOOM = 19.0;

    public static double clampZoom(double zoomF) {
        return Math.max(MIN_ZOOM, Math.min(MAX_ZOOM, zoomF));
    }

    /** Integer tile level drawn for a fractional zoom. */
    public static int baseZoom(double zoomF) {
        return (int) Math.floor(clampZoom(zoomF));
    }

    /** Screen scale of base-level tiles: 2^(zoomF - base), 1..2. */
    public static double tileScale(double zoomF) {
        double z = clampZoom(zoomF);
        return Math.pow(2.0, z - Math.floor(z));
    }

    /** Tile X at a fractional zoom (continuous world units). */
    public static double lonToTileXF(double lon, double zoomF) {
        return (lon + 180.0) / 360.0 * Math.pow(2.0, zoomF);
    }

    /** Tile Y at a fractional zoom (continuous world units). */
    public static double latToTileYF(double lat, double zoomF) {
        double r = Math.toRadians(Math.max(-85.05, Math.min(85.05, lat)));
        return (1 - Math.log(Math.tan(r) + 1 / Math.cos(r)) / Math.PI)
                / 2 * Math.pow(2.0, zoomF);
    }

    public static double tileXFToLon(double x, double zoomF) {
        return x / Math.pow(2.0, zoomF) * 360.0 - 180.0;
    }

    public static double tileYFToLat(double y, double zoomF) {
        double n = Math.PI - 2 * Math.PI * y / Math.pow(2.0, zoomF);
        return Math.toDegrees(Math.atan(Math.sinh(n)));
    }

    /** Ground meters per screen pixel at a fractional zoom. */
    public static double metersPerPixelF(double lat, double zoomF) {
        return 156543.03392 * Math.cos(Math.toRadians(lat))
                / Math.pow(2.0, zoomF);
    }

    /**
     * Parent tile (one level up) covering tile (x, y), returned as
     * {parentX, parentY, quadrantX, quadrantY} where the quadrant
     * is which quarter of the parent this tile occupies — used to
     * stretch the parent as a placeholder while this tile loads.
     */
    public static int[] parentTile(int x, int y) {
        return new int[]{x >> 1, y >> 1, x & 1, y & 1};
    }

    // --- Navigation (heading-up) + camera fitting ---

    /** Initial bearing from point 1 to point 2, degrees 0..360. */
    public static double bearingDegrees(double lat1, double lon1,
                                        double lat2, double lon2) {
        double p1 = Math.toRadians(lat1), p2 = Math.toRadians(lat2);
        double dl = Math.toRadians(lon2 - lon1);
        double y = Math.sin(dl) * Math.cos(p2);
        double x = Math.cos(p1) * Math.sin(p2)
                - Math.sin(p1) * Math.cos(p2) * Math.cos(dl);
        double deg = Math.toDegrees(Math.atan2(y, x));
        return (deg + 360.0) % 360.0;
    }

    /** Shortest signed turn from one heading to another, -180..180. */
    public static double angleDelta(double fromDeg, double toDeg) {
        double d = (toDeg - fromDeg) % 360.0;
        if (d > 180.0) d -= 360.0;
        if (d < -180.0) d += 360.0;
        return d;
    }

    /**
     * Smooth heading step: move at most maxStepDeg toward the
     * target along the shortest arc (350 -> 10 turns +20, never
     * the long way around), so the map glides instead of spinning.
     */
    public static double lerpAngle(double currentDeg, double targetDeg,
                                   double maxStepDeg) {
        double d = angleDelta(currentDeg, targetDeg);
        double step = Math.max(-maxStepDeg,
                Math.min(maxStepDeg, d));
        return (currentDeg + step + 360.0) % 360.0;
    }

    /**
     * Heading the map should face: the known bearing, held even
     * while stopped (traffic, terminal, trip just started) so
     * navigation never falls back to a flat north-up map with a
     * blue dot. North only when no bearing is known at all.
     */
    public static double navTargetBearing(double bearingDeg,
                                          double speedMps,
                                          long msSinceMoving) {
        if (Double.isNaN(bearingDeg)) return 0;
        return (bearingDeg + 360.0) % 360.0;
    }

    // --- Pseudo-3D navigation tilt (Google-Maps / GTA view) ---
    // Ground-plane perspective around the rider anchor: a point
    // d px ahead (up-screen) lands at
    //   y' = -d*cos(tilt) / (1 + d*sin(tilt)/focal)
    //   x' =  x         / (1 + d*sin(tilt)/focal)
    // so the far field compresses toward a horizon and the road
    // ahead reads like a tilted 3D view. It is a projective
    // transform, so one canvas Matrix tilts tiles, route and
    // radius coherently; markers are drawn upright afterwards
    // at tiltProject()ed positions.
    public static final double TILT_DEG = 42.0;

    /** Focal length (px) for a viewport height: horizon sits
     *  safely above the top edge, bottom never inverts. */
    public static double tiltFocal(double heightPx) {
        return Math.max(200.0, heightPx * 1.6);
    }

    /** Project a point relative to the anchor through the tilt.
     *  tilt01 eases 0 (flat) to 1 (full tilt). Returns {x, y}. */
    public static double[] tiltProject(double x, double y,
                                       double heightPx,
                                       double tilt01) {
        if (tilt01 <= 0.001) return new double[]{x, y};
        double t = Math.toRadians(TILT_DEG * Math.min(1, tilt01));
        double w = 1.0 - y * Math.sin(t) / tiltFocal(heightPx);
        if (w < 0.2) w = 0.2;
        return new double[]{x / w, y * Math.cos(t) / w};
    }

    /** Map-space distance (px) ahead that the top edge shows
     *  under tilt: how much extra tile coverage to draw. */
    public static double tiltAheadPx(double anchorY,
                                     double heightPx,
                                     double tilt01) {
        if (tilt01 <= 0.001) return anchorY;
        double t = Math.toRadians(TILT_DEG * Math.min(1, tilt01));
        double denom = Math.cos(t)
                - anchorY * Math.sin(t) / tiltFocal(heightPx);
        if (denom < 0.15) denom = 0.15;
        return anchorY / denom;
    }

    /**
     * Street-level navigation zoom: closer when slow or when a
     * turn / the stop is near, wider at speed so the road ahead
     * stays visible. distToTurnM / distToDestM may be -1 unknown.
     */
    public static double navZoom(double speedMps, double distToTurnM,
                                 double distToDestM) {
        double z;
        if (speedMps < 2) z = 17.0;
        else if (speedMps < 6) z = 16.7;
        else if (speedMps < 11) z = 16.2;
        else if (speedMps < 17) z = 15.7;
        else if (speedMps < 25) z = 15.2;
        else z = 14.8;
        if (distToTurnM >= 0 && distToTurnM < 120) z += 0.5;
        else if (distToTurnM >= 0 && distToTurnM < 300) z += 0.25;
        if (distToDestM >= 0 && distToDestM < 400) {
            z = Math.max(z, 16.8);
        }
        return Math.max(14.8, Math.min(17.5, z));
    }

    /**
     * Camera framing user + destination inside a viewport of
     * widthPx x heightPx with the given pixel padding. Returns
     * {zoomF, centerLat, centerLon}. Padding is capped to a
     * fraction of the viewport, so the available area is always
     * positive: in the small PiP window the old fixed 118dp top
     * pad was taller than the window itself, no zoom ever
     * "fitted", and the map fell back to zoom 3 (a whole
     * region). In compact (PiP) mode a far destination instead
     * centers the rider at street level; the overlay carries
     * the remaining distance.
     */
    public static double[] fitCamera(double userLat, double userLon,
                                     double destLat, double destLon,
                                     boolean hasUser, boolean hasDest,
                                     double radiusM, int widthPx,
                                     int heightPx, double padX,
                                     double padTop, double padBot,
                                     boolean compact) {
        double aLat = hasDest ? destLat : userLat;
        double aLon = hasDest ? destLon : userLon;
        double bLat = hasUser ? userLat : aLat;
        double bLon = hasUser ? userLon : aLon;
        if (compact && hasUser && hasDest
                && distanceMeters(userLat, userLon, destLat, destLon)
                        > 3500) {
            return new double[]{16.0, userLat, userLon};
        }
        if (!hasUser || !hasDest) {
            return new double[]{compact ? 16.0 : 15.5, aLat, aLon};
        }
        double px = Math.min(padX, widthPx * 0.18);
        double pt = Math.min(padTop, heightPx * 0.34);
        double pb = Math.min(padBot, heightPx * 0.18);
        double availW = Math.max(60, widthPx - 2 * px);
        double availH = Math.max(60, heightPx - pt - pb);
        // Spans in tile units at zoom 0; pixels at zoom z are
        // span * 256 * 2^z, plus the wake-radius circle.
        double spanTx = Math.abs(lonToTileX(aLon, 0)
                - lonToTileX(bLon, 0));
        double spanTy = Math.abs(latToTileY(aLat, 0)
                - latToTileY(bLat, 0));
        double midLat = (aLat + bLat) / 2;
        // Radius as tile units at zoom 0 (capped so a 5 km
        // radius cannot force a region view in a small window).
        double rTiles = Math.min(radiusM, compact ? 200 : 1500)
                / metersPerPixel(midLat, 0) / 256.0;
        double needTx = spanTx + 2 * rTiles;
        double needTy = spanTy + rTiles;
        double zx = needTx > 1e-9
                ? Math.log(availW / (256.0 * needTx)) / Math.log(2)
                : 19;
        double zy = needTy > 1e-9
                ? Math.log(availH / (256.0 * needTy)) / Math.log(2)
                : 19;
        double z = Math.min(zx, zy);
        z = compact ? Math.max(12.5, Math.min(17.5, z))
                : Math.max(3.0, Math.min(19.0, z));
        double midTx = (lonToTileXF(aLon, z) + lonToTileXF(bLon, z)) / 2;
        double midTy = (latToTileYF(aLat, z) + latToTileYF(bLat, z)) / 2;
        // Shift so the pair sits below the top overlay/headroom.
        midTy -= (pt - pb) / 2.0 / 256.0;
        double cLat = Math.max(-85, Math.min(85, tileYFToLat(midTy, z)));
        double cLon = tileXFToLon(midTx, z);
        return new double[]{z, cLat, cLon};
    }
}
