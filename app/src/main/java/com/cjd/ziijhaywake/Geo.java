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
        long adaptive = pollIntervalMs(distanceM, radiusM, speedMps);
        if (fixedSec <= 0) return adaptive;
        long fixed = fixedSec * 1000L;
        if (distanceM <= radiusM * 2) return Math.min(fixed, adaptive);
        return fixed;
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
}
