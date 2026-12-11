package com.cjd.ziijhaywake;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Pure offline-map tile math for Wake by CJVFX v0.7: which OSM
 * tiles cover a saved place, size estimates, and delete-set
 * logic. No Android dependencies; desktop tests cover this.
 *
 * Coverage is deliberately modest to respect the OpenStreetMap
 * tile usage policy: zooms 13-17, up to 3 km around the place,
 * with the finest zoom covering the inner 1.5 km where street
 * detail matters near the stop. A typical city place is a few
 * hundred tiles (a few MB), downloaded once, sequentially.
 */
public final class OfflineTiles {

    private OfflineTiles() {}

    public static final int MIN_ZOOM = 13;
    public static final int MAX_ZOOM = 17;
    /** Rough average OSM tile size for estimates (urban tiles). */
    public static final long EST_BYTES_PER_TILE = 20_000;
    /** Hard cap so high-latitude places stay reasonable. */
    public static final int MAX_TILES = 900;
    /** Pause between tile requests while downloading. */
    public static final long DOWNLOAD_GAP_MS = 120;

    /** Radius covered at each zoom, meters. */
    public static double radiusForZoom(int zoom) {
        switch (zoom) {
            case 13: case 14: case 15: return 3000;
            case 16: return 2500;
            case 17: return 1500;
            default: return 0;
        }
    }

    public static String tileKey(int z, int x, int y) {
        return z + "_" + x + "_" + y + ".png";
    }

    /**
     * All tiles intersecting the coverage circle at each zoom.
     * Each entry is {zoom, x, y}. A tile is included when its
     * center is within radius + half the tile diagonal, so the
     * circle edge is fully covered without a big square margin.
     */
    public static List<int[]> tilesFor(double lat, double lon) {
        // Near the poles a meter-radius covers far more tiles;
        // shrink coverage until the count is reasonable.
        for (double scale : new double[]{1.0, 0.8, 0.65, 0.5, 0.4, 0.3}) {
            List<int[]> out = tilesForScaled(lat, lon, scale);
            if (out.size() <= MAX_TILES || scale == 0.3) return out;
        }
        return tilesForScaled(lat, lon, 0.3);
    }

    private static List<int[]> tilesForScaled(double lat, double lon,
                                              double scale) {
        List<int[]> out = new ArrayList<>();
        double clampedLat = Math.max(-85, Math.min(85, lat));
        for (int z = MIN_ZOOM; z <= MAX_ZOOM; z++) {
            double radius = radiusForZoom(z) * scale;
            double tileM = Geo.metersPerPixel(clampedLat, z) * 256;
            double reach = radius + tileM * 0.71;
            int span = (int) Math.ceil(reach / tileM);
            int cx = (int) Math.floor(Geo.lonToTileX(lon, z));
            int cy = (int) Math.floor(Geo.latToTileY(clampedLat, z));
            int max = 1 << z;
            for (int x = cx - span; x <= cx + span; x++) {
                for (int y = cy - span; y <= cy + span; y++) {
                    if (y < 0 || y >= max) continue;
                    int wx = ((x % max) + max) % max;
                    double tLat = Geo.tileYToLat(y + 0.5, z);
                    double tLon = Geo.tileXToLon(x + 0.5, z);
                    if (Geo.distanceMeters(clampedLat, lon, tLat, tLon)
                            <= reach) {
                        out.add(new int[]{z, wx, y});
                    }
                }
            }
        }
        return out;
    }

    public static Set<String> keysFor(double lat, double lon) {
        Set<String> keys = new HashSet<>();
        for (int[] t : tilesFor(lat, lon)) {
            keys.add(tileKey(t[0], t[1], t[2]));
        }
        return keys;
    }

    /**
     * Tiles safe to delete for one place: its tiles minus any
     * tile another downloaded place still needs.
     */
    public static Set<String> deletableKeys(Set<String> placeKeys,
                                            List<Set<String>> otherKeys) {
        Set<String> out = new HashSet<>(placeKeys);
        for (Set<String> other : otherKeys) out.removeAll(other);
        return out;
    }

    public static long estimateBytes(int tileCount) {
        return tileCount * EST_BYTES_PER_TILE;
    }

    public static String formatBytes(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024 * 1024) {
            return String.format(Locale.US, "%.0f KB", bytes / 1024.0);
        }
        if (bytes < 1024L * 1024 * 1024) {
            return String.format(Locale.US, "%.1f MB",
                    bytes / (1024.0 * 1024));
        }
        return String.format(Locale.US, "%.2f GB",
                bytes / (1024.0 * 1024 * 1024));
    }

    /** Human summary shown before the user confirms a download. */
    public static String coverageSummary() {
        return "Zooms " + MIN_ZOOM + "\u2013" + MAX_ZOOM
                + ", up to 3 km around the place "
                + "(finest zoom covers the inner 1.5 km).";
    }
}
