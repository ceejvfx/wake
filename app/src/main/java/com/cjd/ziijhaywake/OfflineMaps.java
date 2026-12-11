package com.cjd.ziijhaywake;

import android.content.Context;
import android.content.SharedPreferences;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Offline map storage + downloader (v0.7). Tiles live in
 * filesDir/osm_tiles -- the same folder MapView reads cache-first
 * -- so downloaded areas work fully offline and survive the
 * system clearing the cache. Downloads are user-initiated,
 * sequential with a pause between requests, skip tiles already
 * on disk, and send a proper User-Agent, per the OpenStreetMap
 * tile usage policy. Attribution stays on the map.
 */
public final class OfflineMaps {

    public static final String USER_AGENT =
            "ZiiJHayWake/0.8 (Android; commuter wake alarm; "
            + "+https://github.com/ziijhayvfx/ziijhaywake)";

    /** Pseudo-place id for "around my current area". */
    public static final long CURRENT_AREA_ID = -1;

    private final Context ctx;
    private final File tileDir;
    private final SharedPreferences manifest;

    public OfflineMaps(Context ctx) {
        this.ctx = ctx.getApplicationContext();
        tileDir = tileDir(this.ctx);
        //noinspection ResultOfMethodCallIgnored
        tileDir.mkdirs();
        manifest = this.ctx.getSharedPreferences("offline_maps",
                Context.MODE_PRIVATE);
    }

    public static File tileDir(Context ctx) {
        return new File(ctx.getFilesDir(), "osm_tiles");
    }

    public File dir() { return tileDir; }

    /** What is on disk for one place's coverage right now. */
    public static final class Coverage {
        public int totalTiles;
        public int presentTiles;
        public long presentBytes;
        public long downloadedAtMs; // 0 = never completed
        public boolean complete() {
            return totalTiles > 0 && presentTiles >= totalTiles;
        }
        public int missingTiles() { return totalTiles - presentTiles; }
    }

    public Coverage coverage(long placeId, double lat, double lon) {
        Coverage c = new Coverage();
        List<int[]> tiles = OfflineTiles.tilesFor(lat, lon);
        c.totalTiles = tiles.size();
        for (int[] t : tiles) {
            File f = new File(tileDir,
                    OfflineTiles.tileKey(t[0], t[1], t[2]));
            if (f.exists() && f.length() > 0) {
                c.presentTiles++;
                c.presentBytes += f.length();
            }
        }
        c.downloadedAtMs = manifestLatLonMatches(placeId, lat, lon)
                ? manifest.getLong("at_" + placeId, 0) : 0;
        return c;
    }

    private boolean manifestLatLonMatches(long placeId,
                                          double lat, double lon) {
        String s = manifest.getString("ll_" + placeId, "");
        if (s.isEmpty()) return false;
        try {
            String[] p = s.split(",");
            double mLat = Double.parseDouble(p[0]);
            double mLon = Double.parseDouble(p[1]);
            return Geo.distanceMeters(mLat, mLon, lat, lon) <= 100;
        } catch (Exception e) {
            return false;
        }
    }

    /** Remembered center for the current-area download, or null. */
    public double[] currentAreaCenter() {
        String s = manifest.getString("ll_" + CURRENT_AREA_ID, "");
        if (s.isEmpty()) return null;
        try {
            String[] p = s.split(",");
            return new double[]{Double.parseDouble(p[0]),
                    Double.parseDouble(p[1])};
        } catch (Exception e) {
            return null;
        }
    }

    public long totalBytes() {
        long total = 0;
        File[] files = tileDir.listFiles();
        if (files != null) {
            for (File f : files) if (f.isFile()) total += f.length();
        }
        return total;
    }

    public int totalTileFiles() {
        File[] files = tileDir.listFiles();
        return files == null ? 0 : files.length;
    }

    public interface Progress {
        /** Called on the download thread. */
        void onProgress(int done, int total, long bytes);
        boolean isCancelled();
    }

    public static final class Result {
        public int downloaded;
        public int skippedExisting;
        public int failed;
        public long bytes;
        public boolean cancelled;
    }

    /**
     * Download every missing tile for a place, one at a time.
     * Blocking: call from a background thread. Already-present
     * tiles are skipped, so resuming a partial download (or
     * re-downloading after moving the pin a little) is cheap.
     */
    public Result download(long placeId, double lat, double lon,
                           Progress progress) {
        List<int[]> tiles = OfflineTiles.tilesFor(lat, lon);
        Result r = downloadTiles(tiles, progress);
        if (!r.cancelled && r.failed == 0) {
            manifest.edit()
                    .putString("ll_" + placeId, lat + "," + lon)
                    .putLong("at_" + placeId, System.currentTimeMillis())
                    .apply();
        } else if (!r.cancelled) {
            manifest.edit()
                    .putString("ll_" + placeId, lat + "," + lon)
                    .remove("at_" + placeId)
                    .apply();
        }
        return r;
    }

    /** Shared sequential downloader (skip existing = resume). */
    public Result downloadTiles(List<int[]> tiles, Progress progress) {
        Result r = new Result();
        int total = tiles.size();
        int done = 0;
        for (int[] t : tiles) {
            if (progress != null && progress.isCancelled()) {
                r.cancelled = true;
                break;
            }
            File f = new File(tileDir,
                    OfflineTiles.tileKey(t[0], t[1], t[2]));
            if (f.exists() && f.length() > 0) {
                r.skippedExisting++;
                r.bytes += f.length();
            } else if (fetchTile(t[0], t[1], t[2], f)) {
                r.downloaded++;
                r.bytes += f.length();
                sleepQuietly(OfflineTiles.DOWNLOAD_GAP_MS);
            } else {
                r.failed++;
                sleepQuietly(OfflineTiles.DOWNLOAD_GAP_MS);
            }
            done++;
            if (progress != null) progress.onProgress(done, total, r.bytes);
        }
        return r;
    }

    // ---------------------------------------------------- region packs

    public Coverage regionCoverage(Regions.Region region) {
        Coverage c = new Coverage();
        List<int[]> tiles = Regions.tilesFor(region);
        c.totalTiles = tiles.size();
        for (int[] t : tiles) {
            File f = new File(tileDir,
                    OfflineTiles.tileKey(t[0], t[1], t[2]));
            if (f.exists() && f.length() > 0) {
                c.presentTiles++;
                c.presentBytes += f.length();
            }
        }
        c.downloadedAtMs = manifest.getLong(
                "region_at_" + region.code, 0);
        return c;
    }

    public Result downloadRegion(Regions.Region region,
                                 Progress progress) {
        Result r = downloadTiles(Regions.tilesFor(region), progress);
        if (!r.cancelled && r.failed == 0) {
            manifest.edit().putLong("region_at_" + region.code,
                    System.currentTimeMillis()).apply();
        } else if (!r.cancelled) {
            manifest.edit().remove("region_at_" + region.code)
                    .apply();
        }
        return r;
    }

    public boolean regionDownloaded(String code) {
        return manifest.contains("region_at_" + code);
    }

    /**
     * Delete a region pack, keeping tiles other downloaded
     * regions or places still need. Returns bytes freed.
     */
    public long deleteRegion(Regions.Region region,
                             List<Store.Place> places) {
        List<Set<String>> others = new ArrayList<>();
        for (Regions.Region o : Regions.ALL) {
            if (!o.code.equals(region.code)
                    && regionDownloaded(o.code)) {
                others.add(Regions.keysFor(o));
            }
        }
        for (Store.Place p : places) {
            if (manifest.contains("ll_" + p.id)) {
                others.add(OfflineTiles.keysFor(p.lat, p.lon));
            }
        }
        double[] cur = currentAreaCenter();
        if (cur != null) others.add(OfflineTiles.keysFor(cur[0], cur[1]));
        long freed = 0;
        for (String key : OfflineTiles.deletableKeys(
                Regions.keysFor(region), others)) {
            File f = new File(tileDir, key);
            if (f.exists()) {
                long len = f.length();
                if (f.delete()) freed += len;
            }
        }
        manifest.edit().remove("region_at_" + region.code).apply();
        return freed;
    }

    private boolean fetchTile(int z, int x, int y, File dest) {
        HttpURLConnection conn = null;
        try {
            URL url = new URL("https://tile.openstreetmap.org/"
                    + z + "/" + x + "/" + y + ".png");
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestProperty("User-Agent", USER_AGENT);
            conn.setConnectTimeout(8000);
            conn.setReadTimeout(8000);
            if (conn.getResponseCode() != 200) return false;
            byte[] data;
            try (InputStream in = conn.getInputStream()) {
                ByteArrayOutputStream bos = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
                data = bos.toByteArray();
            }
            if (data.length == 0) return false;
            File tmp = new File(dest.getAbsolutePath() + ".tmp");
            try (FileOutputStream out = new FileOutputStream(tmp)) {
                out.write(data);
            }
            if (!tmp.renameTo(dest)) {
                //noinspection ResultOfMethodCallIgnored
                tmp.delete();
                return false;
            }
            return true;
        } catch (Exception e) {
            return false;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static void sleepQuietly(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /**
     * Delete one place's tiles, keeping tiles other downloaded
     * places still need. otherCenters = {lat, lon} of every other
     * place (plus current area) that has a manifest entry.
     * Returns bytes freed.
     */
    public long deletePlace(long placeId, double lat, double lon,
                            List<double[]> otherCenters) {
        Set<String> mine = OfflineTiles.keysFor(lat, lon);
        List<Set<String>> others = new ArrayList<>();
        for (double[] c : otherCenters) {
            others.add(OfflineTiles.keysFor(c[0], c[1]));
        }
        for (Regions.Region o : Regions.ALL) {
            if (regionDownloaded(o.code)) {
                others.add(Regions.keysFor(o));
            }
        }
        long freed = 0;
        for (String key : OfflineTiles.deletableKeys(mine, others)) {
            File f = new File(tileDir, key);
            if (f.exists()) {
                long len = f.length();
                if (f.delete()) freed += len;
            }
        }
        manifest.edit().remove("ll_" + placeId)
                .remove("at_" + placeId).apply();
        return freed;
    }

    /** Delete every downloaded/cached tile. Returns bytes freed. */
    public long deleteAll() {
        long freed = 0;
        File[] files = tileDir.listFiles();
        if (files != null) {
            for (File f : files) {
                if (f.isFile()) {
                    long len = f.length();
                    if (f.delete()) freed += len;
                }
            }
        }
        manifest.edit().clear().apply();
        return freed;
    }

    /** Centers of all manifest entries except one id (for delete). */
    public List<double[]> otherManifestCenters(long exceptId,
                                               List<Store.Place> places) {
        List<double[]> out = new ArrayList<>();
        Set<Long> seen = new HashSet<>();
        for (Store.Place p : places) {
            if (p.id == exceptId || seen.contains(p.id)) continue;
            if (manifest.contains("ll_" + p.id)) {
                out.add(new double[]{p.lat, p.lon});
                seen.add(p.id);
            }
        }
        if (exceptId != CURRENT_AREA_ID) {
            double[] c = currentAreaCenter();
            if (c != null) out.add(c);
        }
        return out;
    }
}
