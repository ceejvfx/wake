package com.cjd.ziijhaywake;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Lightweight OpenStreetMap slippy map: drag + pinch, disk tile
 * cache, center pin and radius circle. No Google Play services,
 * so it works on any Android phone worldwide. Cached tiles keep
 * working offline; uncached areas show a calm grid.
 */
public class MapView extends View {

    public interface Listener { void onCenterChanged(double lat, double lon); }

    /** Road-route state for honest labels + road ETA in the UI. */
    public interface RouteListener {
        void onRouteChanged(boolean roadRoute, double distanceM,
                            double durationS, boolean cached,
                            RouteLogic.Route route);
    }

    private static final int TILE = 256;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bmpPaint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Map<String, Bitmap> cache = new HashMap<>();
    private final Set<String> loading = new HashSet<>();
    // Failed tiles wait before retrying, so offline maps never
    // spam the network on every redraw.
    private final Map<String, Long> tileRetryAfter = new HashMap<>();
    private final ExecutorService io = Executors.newFixedThreadPool(3);
    private final ExecutorService routeIo =
            Executors.newSingleThreadExecutor();
    private final Context appCtx;
    private final File tileDir;
    private final ScaleGestureDetector scaler;
    private final boolean dark;
    private final Bitmap mascot;
    private final float dp;

    private double centerLat = 14.6760, centerLon = 121.0437; // Quezon City
    private int zoom = 15;
    private double radiusM = 500;
    private boolean showPin = true;
    private Listener listener;
    private float lastX, lastY;
    private boolean moved;

    // Trip mode: geo-anchored destination + user markers instead of
    // the center pin (place editor keeps the center-pin behavior).
    private boolean tripMode;
    private boolean hasDest, hasUser;
    private double destLat, destLon, userLat, userLon;
    private Runnable tapListener, panListener;
    private float downX, downY;
    private long downAt;
    private boolean panNotified;

    // Road route (OSRM), shared by the trip map and the full-screen
    // map so they never fetch twice for the same ride. The last
    // good route is also cached in prefs for offline restarts.
    private static RouteLogic.Route sharedRoute;
    private static long lastRouteAttemptMs;
    private static boolean routeFetchInFlight;
    private static boolean lastRouteAttemptFailed;
    private static boolean sharedRouteFromCache;
    private final NavLogic.OffRouteDetector offRouteDetector =
            new NavLogic.OffRouteDetector();
    private RouteListener routeListener;
    private boolean routeStateKnown;
    private boolean routeStateRoad;
    private double routeStateDist = -1, routeStateDur = -1;
    private boolean routeStateCached;
    private long routeStateFetchedAt = -1;

    public MapView(Context ctx, boolean dark) {
        super(ctx);
        appCtx = ctx.getApplicationContext();
        this.dark = dark;
        dp = getResources().getDisplayMetrics().density;
        mascot = BitmapFactory.decodeResource(getResources(),
                R.drawable.mini_base);
        // filesDir (not cacheDir): downloaded offline maps must
        // survive the system clearing caches. Same folder the
        // offline downloader writes to; reading is cache-first.
        tileDir = OfflineMaps.tileDir(ctx);
        //noinspection ResultOfMethodCallIgnored
        tileDir.mkdirs();
        scaler = new ScaleGestureDetector(ctx,
                new ScaleGestureDetector.SimpleOnScaleGestureListener() {
                    private float acc = 1f;
                    @Override public boolean onScaleBegin(
                            ScaleGestureDetector d) {
                        notifyPan();
                        return true;
                    }
                    @Override public boolean onScale(ScaleGestureDetector d) {
                        acc *= d.getScaleFactor();
                        if (acc > 1.6f && zoom < 19) { zoom++; acc = 1f; }
                        else if (acc < 0.62f && zoom > 3) { zoom--; acc = 1f; }
                        invalidate();
                        return true;
                    }
                });
    }

    public void setListener(Listener l) { listener = l; }
    public void setShowPin(boolean b) { showPin = b; invalidate(); }
    public void setRadiusM(double m) { radiusM = m; invalidate(); }
    public double centerLat() { return centerLat; }
    public double centerLon() { return centerLon; }

    public void centerOn(double lat, double lon, int z) {
        centerLat = lat; centerLon = lon;
        if (z > 0) zoom = Math.max(3, Math.min(19, z));
        invalidate();
        notifyCenter();
    }

    /** Trip display: C2 on the road at the stop, user dot, route. */
    public void setTripMarkers(double dLat, double dLon, double radius) {
        tripMode = true;
        hasDest = !Double.isNaN(dLat) && !Double.isNaN(dLon);
        destLat = dLat; destLon = dLon; radiusM = radius;
        maybeFetchRoute();
        invalidate();
    }

    public void setUserLocation(double lat, double lon) {
        if (Double.isNaN(lat) || Double.isNaN(lon)) return;
        hasUser = true; userLat = lat; userLon = lon;
        checkOffRoute();
        maybeFetchRoute();
        invalidate();
    }

    /**
     * Sustained >80 m from the route polyline asks OSRM for a
     * fresh route from here (throttled; offline the cached route
     * simply stays and is labelled cached).
     */
    private void checkOffRoute() {
        RouteLogic.Route r = activeRoute();
        if (r == null) return;
        double off = NavLogic.nearestOnRoute(r, userLat, userLon)[0];
        if (offRouteDetector.onFix(off)
                && System.currentTimeMillis() - lastRouteAttemptMs
                        >= 20_000) {
            fetchRouteNow();
        }
    }

    public void setRouteListener(RouteListener l) {
        routeListener = l;
        routeStateKnown = false;
        reportRouteState();
    }

    /** The route to draw, or null for the straight-guide fallback. */
    private RouteLogic.Route activeRoute() {
        if (!hasDest || !hasUser) return null;
        RouteLogic.Route r = sharedRoute;
        return RouteLogic.usableFor(r, userLat, userLon, destLat, destLon)
                ? r : null;
    }

    private void reportRouteState() {
        if (routeListener == null || !tripMode || !hasDest || !hasUser) {
            return;
        }
        RouteLogic.Route r = activeRoute();
        boolean road = r != null;
        // Still looking for the first route: keep the UI's
        // "finding a road route" wording instead of claiming
        // offline before we know.
        if (!road && (routeFetchInFlight || lastRouteAttemptMs == 0)) {
            return;
        }
        double dist = road ? r.distanceM : -1;
        double dur = road ? r.durationS : -1;
        boolean cached = road && sharedRouteFromCache;
        long fetchedAt = road ? r.fetchedAtMs : -1;
        if (routeStateKnown && routeStateRoad == road
                && routeStateDist == dist && routeStateDur == dur
                && routeStateCached == cached
                && routeStateFetchedAt == fetchedAt) return;
        routeStateKnown = true;
        routeStateRoad = road;
        routeStateDist = dist;
        routeStateDur = dur;
        routeStateCached = cached;
        routeStateFetchedAt = fetchedAt;
        routeListener.onRouteChanged(road, dist, dur, cached, r);
    }

    /**
     * Fetch the road route from OSRM off the UI thread, throttled
     * by RouteLogic (moved 150 m / 30 s / new stop; failed tries
     * retry at most every 30 s). Any failure simply leaves the
     * straight dashed guide, labelled as such by the UI.
     */
    private void maybeFetchRoute() {
        if (!tripMode || !hasDest || !hasUser) return;
        if (sharedRoute == null) loadCachedRoute();
        reportRouteState();
        long now = System.currentTimeMillis();
        if (routeFetchInFlight) return;
        if (!RouteLogic.shouldRefresh(sharedRoute, lastRouteAttemptMs,
                userLat, userLon, destLat, destLon, now)) return;
        fetchRouteNow();
    }

    private void fetchRouteNow() {
        if (!tripMode || !hasDest || !hasUser || routeFetchInFlight) {
            return;
        }
        long now = System.currentTimeMillis();
        routeFetchInFlight = true;
        lastRouteAttemptMs = now;
        final double fLat = userLat, fLon = userLon;
        final double dLat = destLat, dLon = destLon;
        routeIo.execute(() -> {
            RouteLogic.Route fetched = null;
            try {
                URL url = new URL(RouteLogic.urlFor(fLat, fLon, dLat, dLon));
                HttpURLConnection conn =
                        (HttpURLConnection) url.openConnection();
                conn.setRequestProperty("User-Agent",
                        OfflineMaps.USER_AGENT);
                conn.setConnectTimeout(8000);
                conn.setReadTimeout(8000);
                if (conn.getResponseCode() == 200) {
                    try (InputStream in = conn.getInputStream()) {
                        String json = new String(readAll(in), "UTF-8");
                        fetched = RouteLogic.parseOsrm(json, fLat, fLon,
                                dLat, dLon, System.currentTimeMillis());
                    }
                }
                conn.disconnect();
            } catch (Exception ignored) {
                // offline / no road / server error: straight guide
            }
            final RouteLogic.Route result = fetched;
            post(() -> {
                routeFetchInFlight = false;
                lastRouteAttemptFailed = result == null;
                if (result != null) {
                    sharedRoute = result;
                    sharedRouteFromCache = false;
                    offRouteDetector.reset();
                    saveCachedRoute(result);
                } else if (sharedRoute != null && !RouteLogic.usableFor(
                        sharedRoute, userLat, userLon, destLat, destLon)) {
                    sharedRoute = null; // stale route: be honest
                }
                reportRouteState();
                invalidate();
            });
        });
    }

    private void loadCachedRoute() {
        try {
            SharedPreferences prefs = appCtx.getSharedPreferences(
                    "wake_route", Context.MODE_PRIVATE);
            RouteLogic.Route cached = RouteLogic.decode(prefs.getString(
                    RouteLogic.cacheKeyFor(destLat, destLon), ""));
            if (cached == null) { // legacy single-slot cache (v0.6)
                cached = RouteLogic.decode(
                        prefs.getString("route_cache", ""));
            }
            if (RouteLogic.usableFor(cached, userLat, userLon,
                    destLat, destLon)) {
                sharedRoute = cached;
                sharedRouteFromCache = true;
            }
        } catch (Exception ignored) {}
    }

    private void saveCachedRoute(RouteLogic.Route r) {
        try {
            appCtx.getSharedPreferences("wake_route", Context.MODE_PRIVATE)
                    .edit().putString(
                            RouteLogic.cacheKeyFor(r.destLat, r.destLon),
                            RouteLogic.encode(r))
                    .apply();
        } catch (Exception ignored) {}
    }

    public void setOnTap(Runnable r) { tapListener = r; }
    public void setOnUserPan(Runnable r) { panListener = r; }

    private void notifyPan() {
        if (!panNotified && panListener != null) {
            panNotified = true;
            panListener.run();
        }
    }

    private float projX(double lon) {
        return (float) ((Geo.lonToTileX(lon, zoom)
                - Geo.lonToTileX(centerLon, zoom)) * TILE + getWidth() / 2.0);
    }

    private float projY(double lat) {
        return (float) ((Geo.latToTileY(lat, zoom)
                - Geo.latToTileY(centerLat, zoom)) * TILE + getHeight() / 2.0);
    }

    /** Frame destination (+radius, +marker headroom) and user. */
    public void fitTrip() {
        if (getWidth() == 0 || getHeight() == 0) {
            post(this::fitTrip);
            return;
        }
        if (!hasDest && !hasUser) return;
        double aLat = hasDest ? destLat : userLat;
        double aLon = hasDest ? destLon : userLon;
        double bLat = hasUser ? userLat : aLat;
        double bLon = hasUser ? userLon : aLon;
        float padX = 44 * dp, padTop = 118 * dp, padBot = 44 * dp;
        int best = 15;
        for (int z = 19; z >= 3; z--) {
            double spanX = Math.abs(Geo.lonToTileX(aLon, z)
                    - Geo.lonToTileX(bLon, z)) * TILE;
            double spanY = Math.abs(Geo.latToTileY(aLat, z)
                    - Geo.latToTileY(bLat, z)) * TILE;
            double rPx = hasDest
                    ? radiusM / Geo.metersPerPixel(aLat, z) : 0;
            if (spanX + 2 * Math.min(rPx, 120 * dp)
                    <= getWidth() - 2 * padX
                    && spanY + Math.min(rPx, 120 * dp)
                    <= getHeight() - padTop - padBot) {
                best = z;
                break;
            }
            best = z;
        }
        zoom = best;
        double midTx = (Geo.lonToTileX(aLon, zoom)
                + Geo.lonToTileX(bLon, zoom)) / 2;
        double midTy = (Geo.latToTileY(aLat, zoom)
                + Geo.latToTileY(bLat, zoom)) / 2;
        // shift so the pair sits below the marker headroom
        midTy -= (padTop - padBot) / 2.0 / TILE;
        centerLon = Geo.tileXToLon(midTx, zoom);
        centerLat = Math.max(-85, Math.min(85,
                Geo.tileYToLat(midTy, zoom)));
        invalidate();
    }

    private void notifyCenter() {
        if (listener != null) listener.onCenterChanged(centerLat, centerLon);
    }

    @Override
    protected void onDraw(Canvas c) {
        int w = getWidth(), h = getHeight();
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(dark ? 0xFF1C1C1E : 0xFFE8E4DC);
        c.drawRect(0, 0, w, h, paint);

        double cx = Geo.lonToTileX(centerLon, zoom);
        double cy = Geo.latToTileY(centerLat, zoom);
        int tilesX = w / TILE + 2, tilesY = h / TILE + 2;
        int x0 = (int) Math.floor(cx) - tilesX / 2;
        int y0 = (int) Math.floor(cy) - tilesY / 2;
        int max = 1 << zoom;

        for (int tx = x0; tx < x0 + tilesX; tx++) {
            for (int ty = y0; ty < y0 + tilesY; ty++) {
                if (ty < 0 || ty >= max) continue;
                int wx = ((tx % max) + max) % max;
                float left = (float) ((tx - cx) * TILE + w / 2.0);
                float top = (float) ((ty - cy) * TILE + h / 2.0);
                Bitmap bmp = tile(zoom, wx, ty);
                if (bmp != null) {
                    c.drawBitmap(bmp, left, top, bmpPaint);
                } else {
                    paint.setColor(dark ? 0xFF2C2C2E : 0xFFDDD8CC);
                    paint.setStyle(Paint.Style.STROKE);
                    paint.setStrokeWidth(1);
                    c.drawRect(left, top, left + TILE, top + TILE, paint);
                    paint.setStyle(Paint.Style.FILL);
                }
            }
        }

        if (showPin && !tripMode) {
            float px = w / 2f, py = h / 2f;
            // radius circle
            double mpp = Geo.metersPerPixel(centerLat, zoom);
            float rPx = (float) (radiusM / mpp);
            paint.setColor(0x33007AFF);
            c.drawCircle(px, py, rPx, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(3);
            paint.setColor(0xFF007AFF);
            c.drawCircle(px, py, rPx, paint);
            paint.setStyle(Paint.Style.FILL);
            drawDestinationMarker(c, px, py);
            // flag wave animation while the marker is on screen
            postInvalidateDelayed(60);
        }

        if (tripMode) drawTripOverlay(c);

        // attribution (required by OpenStreetMap)
        String attr = activeRoute() != null
                ? "\u00A9 OpenStreetMap contributors \u00B7 Route OSRM"
                : "\u00A9 OpenStreetMap contributors";
        paint.setTextSize(26f);
        float tw = paint.measureText(attr);
        paint.setColor(dark ? 0xB3000000 : 0xB3FFFFFF);
        c.drawRect(w - tw - 16, h - 40, w, h, paint);
        paint.setColor(dark ? Color.WHITE : 0xFF333333);
        c.drawText(attr, w - tw - 8, h - 12, paint);
    }

    /**
     * Destination marker: C2 standing directly on the road at the
     * stop, feet exactly on the pinned coordinate (px, py), with
     * her violet flag planted on the ground beside her. No moon,
     * no floating: the ground shadow and the exact-point dot sit
     * on the coordinate, and her feet never leave it (only the
     * flag waves).
     */
    private void drawDestinationMarker(Canvas c, float px, float py) {
        float t = (System.currentTimeMillis() % 2400) / 2400f;

        // small ground shadow under her feet, on the road
        paint.setColor(0x40000000);
        c.drawOval(new RectF(px - 20 * dp, py - 4 * dp,
                px + 20 * dp, py + 4 * dp), paint);
        // exact-point dot on the coordinate
        paint.setColor(0xFF7C3AED);
        c.drawCircle(px, py, 3 * dp, paint);
        paint.setColor(Color.WHITE);
        c.drawCircle(px, py, 1.4f * dp, paint);

        float feetY = py; // nakatapak sa daan: feet on the coordinate

        // flag pole, planted on the ground beside her
        float poleX = px + 16 * dp;
        float poleTop = feetY - 58 * dp;
        paint.setColor(0xFF8A6D3B);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(2.4f * dp);
        paint.setStrokeCap(Paint.Cap.ROUND);
        c.drawLine(poleX, feetY, poleX, poleTop, paint);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0xFFFFCC00);
        c.drawCircle(poleX, poleTop - 2 * dp, 3 * dp, paint);

        // waving violet flag with a white star
        float wave = (float) Math.sin(t * Math.PI * 2 + 1.2) * 2.4f * dp;
        float flagW = 34 * dp, flagH = 20 * dp;
        Path flag = new Path();
        flag.moveTo(poleX, poleTop);
        flag.quadTo(poleX + flagW * 0.5f, poleTop - 3 * dp + wave,
                poleX + flagW, poleTop + 2 * dp + wave);
        flag.lineTo(poleX + flagW, poleTop + flagH + wave * 0.6f);
        flag.quadTo(poleX + flagW * 0.5f,
                poleTop + flagH - 3 * dp + wave * 0.6f,
                poleX, poleTop + flagH);
        flag.close();
        paint.setColor(0xFF7C3AED);
        c.drawPath(flag, paint);
        paint.setColor(0xFF22D3EE);
        Path stripe = new Path();
        stripe.moveTo(poleX, poleTop + flagH * 0.68f);
        stripe.quadTo(poleX + flagW * 0.5f,
                poleTop + flagH * 0.68f - 3 * dp + wave * 0.6f,
                poleX + flagW, poleTop + flagH * 0.68f + wave * 0.6f);
        stripe.lineTo(poleX + flagW, poleTop + flagH + wave * 0.6f);
        stripe.quadTo(poleX + flagW * 0.5f,
                poleTop + flagH - 3 * dp + wave * 0.6f,
                poleX, poleTop + flagH);
        stripe.close();
        c.drawPath(stripe, paint);
        paint.setColor(Color.WHITE);
        drawStar(c, poleX + flagW * 0.42f,
                poleTop + flagH * 0.36f + wave * 0.5f, 5.2f * dp);

        // C2 herself, standing on the road at the stop
        if (mascot != null) {
            float mh = 62 * dp;
            float mw = mh * mascot.getWidth() / mascot.getHeight();
            float left = px - mw * 0.58f;
            RectF dst = new RectF(left, feetY - mh, left + mw, feetY);
            c.drawBitmap(mascot, null, dst, bmpPaint);
        }
    }

    private void drawTripOverlay(Canvas c) {
        if (hasDest && hasUser) {
            float ux = projX(userLon), uy = projY(userLat);
            float dx = projX(destLon), dy = projY(destLat);
            RouteLogic.Route route = activeRoute();
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
            if (route != null) {
                // Real road route (OSRM): solid violet polyline
                // following the roads, white casing underneath.
                // Short connectors join the blue dot and C2's feet
                // to the snapped road ends.
                Path path = new Path();
                path.moveTo(ux, uy);
                for (int k = 0; k < route.points(); k++) {
                    path.lineTo(projX(route.lons[k]),
                            projY(route.lats[k]));
                }
                path.lineTo(dx, dy);
                paint.setPathEffect(null);
                paint.setStrokeWidth(7 * dp);
                paint.setColor(0xCCFFFFFF);
                c.drawPath(path, paint);
                paint.setStrokeWidth(4 * dp);
                paint.setColor(0xFF7C3AED);
                c.drawPath(path, paint);
            } else {
                // No road route (offline / no road): straight
                // dashed guide, labelled "straight guide
                // (offline)" by the UI. Dashes march to the stop.
                paint.setPathEffect(null);
                paint.setStrokeWidth(6 * dp);
                paint.setColor(0xCCFFFFFF);
                c.drawLine(ux, uy, dx, dy, paint);
                float phase = -((System.currentTimeMillis() / 40) % 24) * dp;
                paint.setPathEffect(new DashPathEffect(
                        new float[]{13 * dp, 11 * dp}, phase));
                paint.setStrokeWidth(3.5f * dp);
                paint.setColor(0xFF7C3AED);
                c.drawLine(ux, uy, dx, dy, paint);
                paint.setPathEffect(null);
                postInvalidateDelayed(60); // marching dashes
            }
            paint.setStyle(Paint.Style.FILL);
        }
        if (hasDest) {
            float px = projX(destLon), py = projY(destLat);
            double mpp = Geo.metersPerPixel(destLat, zoom);
            float rPx = (float) (radiusM / mpp);
            paint.setColor(0x33007AFF);
            c.drawCircle(px, py, rPx, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(3);
            paint.setColor(0xFF007AFF);
            c.drawCircle(px, py, rPx, paint);
            paint.setStyle(Paint.Style.FILL);
            drawDestinationMarker(c, px, py);
            postInvalidateDelayed(60); // flag wave
        }
        if (hasUser) {
            float ux = projX(userLon), uy = projY(userLat);
            paint.setColor(0x33007AFF);
            c.drawCircle(ux, uy, 18 * dp, paint);
            paint.setColor(Color.WHITE);
            c.drawCircle(ux, uy, 9 * dp, paint);
            paint.setColor(0xFF007AFF);
            c.drawCircle(ux, uy, 6.5f * dp, paint);
        }
    }

    private void drawStar(Canvas c, float cx, float cy, float r) {
        Path star = new Path();
        for (int i = 0; i < 10; i++) {
            double ang = -Math.PI / 2 + i * Math.PI / 5;
            float rr = (i % 2 == 0) ? r : r * 0.45f;
            float x = cx + (float) (Math.cos(ang) * rr);
            float y = cy + (float) (Math.sin(ang) * rr);
            if (i == 0) star.moveTo(x, y); else star.lineTo(x, y);
        }
        star.close();
        c.drawPath(star, paint);
    }

    private Bitmap tile(int z, int x, int y) {
        String key = z + "/" + x + "/" + y;
        Bitmap bmp = cache.get(key);
        if (bmp != null) return bmp;
        if (loading.contains(key)) return null;
        Long retryAfter = tileRetryAfter.get(key);
        if (retryAfter != null
                && System.currentTimeMillis() < retryAfter) {
            return null; // offline backoff: no network spam
        }
        loading.add(key);
        io.execute(() -> {
            Bitmap loaded = loadTile(z, x, y);
            post(() -> {
                loading.remove(key);
                if (loaded != null) {
                    tileRetryAfter.remove(key);
                    if (cache.size() > 120) cache.clear();
                    cache.put(key, loaded);
                    invalidate();
                } else {
                    tileRetryAfter.put(key,
                            System.currentTimeMillis() + 60_000);
                }
            });
        });
        return null;
    }

    private Bitmap loadTile(int z, int x, int y) {
        File f = new File(tileDir, z + "_" + x + "_" + y + ".png");
        try {
            if (f.exists() && f.length() > 0) {
                Bitmap b = BitmapFactory.decodeFile(f.getAbsolutePath());
                if (b != null) return b;
            }
            URL url = new URL("https://tile.openstreetmap.org/"
                    + z + "/" + x + "/" + y + ".png");
            HttpURLConnection conn = (HttpURLConnection) url.openConnection();
            conn.setRequestProperty("User-Agent",
                    OfflineMaps.USER_AGENT);
            conn.setConnectTimeout(6000);
            conn.setReadTimeout(6000);
            try (InputStream in = conn.getInputStream()) {
                byte[] data = readAll(in);
                if (data.length == 0) return null;
                try (FileOutputStream out = new FileOutputStream(f)) {
                    out.write(data);
                }
                return BitmapFactory.decodeByteArray(data, 0, data.length);
            }
        } catch (Exception e) {
            return null;
        }
    }

    private static byte[] readAll(InputStream in) throws Exception {
        java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
        return bos.toByteArray();
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        scaler.onTouchEvent(e);
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                lastX = downX = e.getX(); lastY = downY = e.getY();
                moved = false; panNotified = false;
                downAt = System.currentTimeMillis();
                if (getParent() != null) {
                    getParent().requestDisallowInterceptTouchEvent(true);
                }
                return true;
            case MotionEvent.ACTION_MOVE:
                if (e.getPointerCount() == 1) {
                    float dx = e.getX() - lastX, dy = e.getY() - lastY;
                    if (Math.abs(dx) + Math.abs(dy) > 2) moved = true;
                    if (Math.abs(e.getX() - downX)
                            + Math.abs(e.getY() - downY) > 12 * dp) {
                        notifyPan();
                    }
                    double cx = Geo.lonToTileX(centerLon, zoom) - dx / TILE;
                    double cy = Geo.latToTileY(centerLat, zoom) - dy / TILE;
                    centerLon = Geo.tileXToLon(cx, zoom);
                    centerLat = Math.max(-85, Math.min(85,
                            Geo.tileYToLat(cy, zoom)));
                    lastX = e.getX(); lastY = e.getY();
                    invalidate();
                }
                return true;
            case MotionEvent.ACTION_UP:
                if (moved) notifyCenter();
                if (!moved && tapListener != null
                        && System.currentTimeMillis() - downAt < 350) {
                    tapListener.run();
                }
                performClick();
                return true;
            default:
                return true;
        }
    }

    @Override
    public boolean performClick() {
        super.performClick();
        return true;
    }
}
