package com.cjd.ziijhaywake;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Philippine region map packs (v0.8). Pure data + tile math, no
 * Android dependencies; desktop tests cover this.
 *
 * A region pack is an overview-to-town-level download for a
 * whole region, so zoom depth is chosen per region to keep
 * every pack under MAX_REGION_TILES: dense NCR goes to zoom 17 (street detail),
 * most regions to zoom 14, and the two widest (MIMAROPA with
 * Palawan, BARMM) to zoom 13. Carl approved richer detail and
 * bigger packs; downloads stay on-demand, never bundled, and
 * the confirm dialog shows honest size + time estimates. Street-level detail near a stop
 * still comes from the per-place download (zooms 13-17).
 * Bounding boxes are generous rectangles around each region.
 */
public final class Regions {

    private Regions() {}

    public static final int MIN_ZOOM = 10;
    /** Hard cap: no region pack may exceed this many tiles. */
    public static final int MAX_REGION_TILES = 25000;
    /** Above this, the confirm dialog warns about size/time. */
    public static final int BIG_PACK_TILES = 3000;

    public static final class Region {
        public final String code;
        public final String name;
        public final double west, south, east, north;
        public final int maxZoom;

        Region(String code, String name, double west, double south,
               double east, double north, int maxZoom) {
            this.code = code;
            this.name = name;
            this.west = west;
            this.south = south;
            this.east = east;
            this.north = north;
            this.maxZoom = maxZoom;
        }
    }

    public static final Region[] ALL = {
        new Region("NCR", "NCR \u00B7 Metro Manila",
                120.90, 14.35, 121.15, 14.78, 17),
        new Region("CAR", "CAR \u00B7 Cordillera",
                120.45, 16.00, 121.90, 18.65, 14),
        new Region("R1", "Region I \u00B7 Ilocos",
                119.75, 15.90, 120.95, 18.65, 14),
        new Region("R2", "Region II \u00B7 Cagayan Valley",
                121.00, 15.90, 122.35, 18.65, 14),
        new Region("R3", "Region III \u00B7 Central Luzon",
                119.85, 14.55, 121.95, 16.30, 14),
        new Region("R4A", "Region IV-A \u00B7 CALABARZON",
                120.55, 13.50, 122.35, 14.85, 14),
        new Region("R4B", "Region IV-B \u00B7 MIMAROPA",
                117.00, 8.40, 121.70, 13.70, 13),
        new Region("R5", "Region V \u00B7 Bicol",
                122.50, 12.35, 124.55, 14.15, 14),
        new Region("R6", "Region VI \u00B7 Western Visayas",
                121.85, 9.40, 123.50, 12.00, 14),
        new Region("R7", "Region VII \u00B7 Central Visayas",
                122.85, 9.00, 125.05, 11.55, 14),
        new Region("R8", "Region VIII \u00B7 Eastern Visayas",
                124.30, 9.90, 125.85, 12.65, 14),
        new Region("R9", "Region IX \u00B7 Zamboanga Peninsula",
                121.85, 6.85, 123.85, 8.75, 14),
        new Region("R10", "Region X \u00B7 Northern Mindanao",
                123.50, 7.60, 125.75, 9.15, 14),
        new Region("R11", "Region XI \u00B7 Davao",
                125.00, 5.55, 126.65, 8.35, 14),
        new Region("R12", "Region XII \u00B7 SOCCSKSARGEN",
                124.00, 5.60, 125.65, 7.85, 14),
        new Region("R13", "Region XIII \u00B7 Caraga",
                125.35, 7.85, 126.65, 10.05, 14),
        new Region("BARMM", "BARMM \u00B7 Bangsamoro",
                119.70, 4.60, 124.55, 7.90, 13),
    };

    public static Region byCode(String code) {
        for (Region r : ALL) if (r.code.equals(code)) return r;
        return null;
    }

    /** All tiles in the region bbox, MIN_ZOOM..maxZoom. */
    public static List<int[]> tilesFor(Region r) {
        List<int[]> out = new ArrayList<>();
        for (int z = MIN_ZOOM; z <= r.maxZoom; z++) {
            int x0 = (int) Math.floor(Geo.lonToTileX(r.west, z));
            int x1 = (int) Math.floor(Geo.lonToTileX(r.east, z));
            int y0 = (int) Math.floor(Geo.latToTileY(r.north, z));
            int y1 = (int) Math.floor(Geo.latToTileY(r.south, z));
            int max = 1 << z;
            for (int x = x0; x <= x1; x++) {
                for (int y = y0; y <= y1; y++) {
                    if (y < 0 || y >= max) continue;
                    int wx = ((x % max) + max) % max;
                    out.add(new int[]{z, wx, y});
                }
            }
        }
        return out;
    }

    public static Set<String> keysFor(Region r) {
        Set<String> keys = new HashSet<>();
        for (int[] t : tilesFor(r)) {
            keys.add(OfflineTiles.tileKey(t[0], t[1], t[2]));
        }
        return keys;
    }

    public static String summary(Region r) {
        return "Zooms " + MIN_ZOOM + "\u2013" + r.maxZoom
                + " for the whole region. For street detail at "
                + "your stop, also download that place's map.";
    }
}
