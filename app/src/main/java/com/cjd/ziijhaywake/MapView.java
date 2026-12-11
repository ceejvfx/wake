package com.cjd.ziijhaywake;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.DashPathEffect;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Shader;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.view.Surface;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.os.Handler;
import android.os.Looper;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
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
    // Decoded-tile LRU shared by every map surface (trip +
    // full-screen + editor), so zooming never re-decodes what a
    // sibling map already has. Byte-budgeted, evicts oldest only
    // (the old code cleared the WHOLE cache past 120 tiles, which
    // blanked the map mid-zoom).
    private static final long TILE_CACHE_BUDGET = 48L * 1024 * 1024;
    private static final LinkedHashMap<String, Bitmap> cache =
            new LinkedHashMap<>(256, 0.75f, true);
    private static long cacheBytes;
    // When each tile finished loading, for a short crossfade over
    // its stretched parent placeholder.
    private static final Map<String, Long> tileLoadedAt = new HashMap<>();
    private static final Set<String> loading = new HashSet<>();
    // Failed tiles wait before retrying, so offline maps never
    // spam the network on every redraw.
    private static final Map<String, Long> tileRetryAfter = new HashMap<>();
    private static final ExecutorService io = Executors.newFixedThreadPool(4);
    private final ExecutorService routeIo =
            Executors.newSingleThreadExecutor();
    // Completion callbacks go through the main Handler, never
    // View.post(): post() on a detached view queues into a
    // run-queue that may never run, which wedged
    // routeFetchInFlight / the tile loading set forever after
    // a tab switch mid-fetch (audit fix).
    private final Handler mainHandler =
            new Handler(Looper.getMainLooper());
    private boolean pendingFit;
    private int accentColor = 0xFF7C3AED;

    public void setAccentColor(int color) {
        accentColor = color;
        invalidate();
    }

    private final Context appCtx;
    private final File tileDir;
    private final ScaleGestureDetector scaler;
    private final boolean dark;
    private final Bitmap mascot;
    private final float dp;

    private double centerLat = 14.6760, centerLon = 121.0437; // Quezon City
    // Continuous fractional zoom (Google-Maps style): pinch moves
    // through 15.0 -> 15.4 -> 16.0 smoothly, tiles from the base
    // level scale up meanwhile, so there is never a jump to a
    // blank/black screen while the next level loads.
    private double zoomF = 15.0;
    private long lastPrefetchAt;
    private int lastPrefetchZoom = -1;
    // Animated zoom (double-tap / +/- buttons)
    private double animFromZoom, animToZoom;
    private double animFocusLat, animFocusLon;
    private float animFocusX, animFocusY;
    private long animStartMs;
    private boolean animating;
    private long lastTapUpAt;
    private float lastTapX, lastTapY;
    private Runnable pendingTap;
    private double radiusM = 500;
    private boolean showPin = true;
    private Listener listener;
    private float lastX, lastY;
    private boolean moved;

    // Trip mode: geo-anchored destination + user markers instead of
    // the center pin (place editor keeps the center-pin behavior).
    private boolean tripMode;
    // Compact = PiP floating window: small overlay/markers, no
    // zoom buttons, camera refits on every resize.
    private boolean compact;
    // Navigation view: heading-up rotation, rider anchored in
    // the lower third, speed-adaptive street zoom. Off = the
    // classic north-up fit-both-points camera.
    private boolean navMode = true;
    private boolean autoCamera;
    private double gpsBearing = Double.NaN;
    private double moveBearing = Double.NaN;
    private double speedMps = -1;
    private double distToTurnM = -1;
    private double shownBearing; // smoothed heading on screen
    // Pseudo-3D tilt: eased 0 (flat) -> 1 (full navigation
    // tilt) so entering PiP / starting a trip glides into the
    // tilted view instead of snapping.
    private boolean tiltMode = true;
    private double shownTilt;
    private double lastBearing = Double.NaN; // held while stopped
    private double targetZoomF = -1; // smoothed nav zoom
    private long lastMovingAt;
    private long lastFrameAt;
    private double prevUserLat = Double.NaN, prevUserLon = Double.NaN;
    private boolean navActiveCached;
    private double knownBearingCached = Double.NaN;
    private long knownBearingAt;
    // Real device compass (rotation vector, else accel+mag):
    // tilt-compensated heading so the needle behaves like a
    // physical compass when Carl rotates/tilts the phone.
    private SensorManager sensorMgr;
    private Sensor rotSensor, accelSensor, magSensor;
    private final float[] accelVals = new float[3];
    private final float[] magVals = new float[3];
    private boolean haveAccel, haveMag;
    private double compassHeading = Double.NaN; // smoothed, deg
    private double compassPitch, compassRoll;   // deg, for needle tilt
    private boolean compassListening;
    private final SensorEventListener compassListener =
            new SensorEventListener() {
        @Override public void onSensorChanged(SensorEvent e) {
            float[] rot = new float[9];
            boolean ok = false;
            if (e.sensor.getType()
                    == Sensor.TYPE_ROTATION_VECTOR) {
                SensorManager.getRotationMatrixFromVector(rot,
                        e.values);
                ok = true;
            } else {
                if (e.sensor.getType()
                        == Sensor.TYPE_ACCELEROMETER) {
                    System.arraycopy(e.values, 0, accelVals, 0, 3);
                    haveAccel = true;
                } else if (e.sensor.getType()
                        == Sensor.TYPE_MAGNETIC_FIELD) {
                    System.arraycopy(e.values, 0, magVals, 0, 3);
                    haveMag = true;
                }
                if (haveAccel && haveMag) {
                    float[] incl = new float[9];
                    ok = SensorManager.getRotationMatrix(rot, incl,
                            accelVals, magVals);
                }
            }
            if (!ok) return;
            // Remap for display rotation (portrait/landscape).
            int displayRot = Surface.ROTATION_0;
            try {
                if (getDisplay() != null) {
                    displayRot = getDisplay().getRotation();
                }
            } catch (Exception ignored) {}
            int axisX = SensorManager.AXIS_X;
            int axisY = SensorManager.AXIS_Y;
            if (displayRot == Surface.ROTATION_90) {
                axisX = SensorManager.AXIS_Y;
                axisY = SensorManager.AXIS_MINUS_X;
            } else if (displayRot == Surface.ROTATION_180) {
                axisX = SensorManager.AXIS_MINUS_X;
                axisY = SensorManager.AXIS_MINUS_Y;
            } else if (displayRot == Surface.ROTATION_270) {
                axisX = SensorManager.AXIS_MINUS_Y;
                axisY = SensorManager.AXIS_X;
            }
            float[] remapped = new float[9];
            if (!SensorManager.remapCoordinateSystem(rot, axisX,
                    axisY, remapped)) return;
            float[] orient = new float[3];
            SensorManager.getOrientation(remapped, orient);
            double heading = (Math.toDegrees(orient[0]) + 360.0)
                    % 360.0;
            compassPitch = Math.toDegrees(orient[1]);
            compassRoll = Math.toDegrees(orient[2]);
            if (Double.isNaN(compassHeading)) {
                compassHeading = heading;
            } else {
                // Circular low-pass: smooth needle, no jitter,
                // correct across the 350 -> 10 wrap.
                compassHeading = Geo.lerpAngle(compassHeading,
                        heading, Math.max(1.5,
                                Math.abs(Geo.angleDelta(
                                        compassHeading, heading))
                                        * 0.22));
            }
            knownBearingAt = 0; // refresh bearing cache
            if (tripMode) invalidate();
        }
        @Override public void onAccuracyChanged(Sensor sensor,
                                                int accuracy) {}
    };

    /** Register compass sensors only while this map is on
     *  screen (trip / full-screen / PiP); clean unregister on
     *  detach or hide, so no battery drain in background. */
    private void startCompass() {
        if (compassListening) return;
        try {
            if (sensorMgr == null) {
                sensorMgr = (SensorManager) appCtx.getSystemService(
                        Context.SENSOR_SERVICE);
            }
            if (sensorMgr == null) return;
            if (rotSensor == null) {
                rotSensor = sensorMgr.getDefaultSensor(
                        Sensor.TYPE_ROTATION_VECTOR);
                accelSensor = sensorMgr.getDefaultSensor(
                        Sensor.TYPE_ACCELEROMETER);
                magSensor = sensorMgr.getDefaultSensor(
                        Sensor.TYPE_MAGNETIC_FIELD);
            }
            boolean any = false;
            if (rotSensor != null) {
                any |= sensorMgr.registerListener(compassListener,
                        rotSensor, SensorManager.SENSOR_DELAY_UI);
            } else {
                // No rotation vector: tilt-compensated compass
                // from accelerometer + magnetometer. No
                // magnetometer either: GPS bearing fallback.
                if (accelSensor != null) {
                    any |= sensorMgr.registerListener(
                            compassListener, accelSensor,
                            SensorManager.SENSOR_DELAY_UI);
                }
                if (magSensor != null) {
                    any |= sensorMgr.registerListener(
                            compassListener, magSensor,
                            SensorManager.SENSOR_DELAY_UI);
                }
            }
            compassListening = any;
        } catch (Exception ignored) {
            compassListening = false;
        }
    }

    private void stopCompass() {
        if (!compassListening || sensorMgr == null) return;
        try {
            sensorMgr.unregisterListener(compassListener);
        } catch (Exception ignored) {}
        compassListening = false;
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        startCompass();
        if (pendingFit) {
            pendingFit = false;
            fitTrip();
        }
    }

    @Override protected void onDetachedFromWindow() {
        stopCompass();
        super.onDetachedFromWindow();
    }

    @Override protected void onWindowVisibilityChanged(
            int visibility) {
        super.onWindowVisibilityChanged(visibility);
        if (visibility == VISIBLE) startCompass();
        else stopCompass();
    }
    private boolean hasDest, hasUser;
    // Nav UI: GPS accuracy halo, current-road chip, compass
    // north-up override, overlay insets (banner / bottom bar).
    private float accuracyM = -1;
    private String currentRoad = "";
    private boolean northUpOverride;
    private float insetTopDp, insetBottomDp;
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
                    @Override public boolean onScaleBegin(
                            ScaleGestureDetector d) {
                        notifyPan();
                        animating = false;
                        return true;
                    }
                    @Override public boolean onScale(ScaleGestureDetector d) {
                        double dz = Math.log(d.getScaleFactor())
                                / Math.log(2.0);
                        zoomAt(zoomF + dz, d.getFocusX(), d.getFocusY());
                        return true;
                    }
                });
    }

    public void setListener(Listener l) { listener = l; }

    /** Zoom to zoomF keeping the geo point under (fx, fy) fixed. */
    private void zoomAt(double newZoomF, float fx, float fy) {
        newZoomF = Geo.clampZoom(newZoomF);
        if (getWidth() == 0 || Math.abs(newZoomF - zoomF) < 1e-6) {
            zoomF = newZoomF;
            invalidate();
            return;
        }
        // Geo point currently under the focus pixel.
        double cx = Geo.lonToTileXF(centerLon, zoomF)
                + (fx - anchorX()) / TILE;
        double cy = Geo.latToTileYF(centerLat, zoomF)
                + (fy - anchorY()) / TILE;
        double focusLon = Geo.tileXFToLon(cx, zoomF);
        double focusLat = Geo.tileYFToLat(cy, zoomF);
        zoomF = newZoomF;
        // Recenter so that point lands back under the focus pixel.
        double ncx = Geo.lonToTileXF(focusLon, zoomF)
                - (fx - anchorX()) / TILE;
        double ncy = Geo.latToTileYF(focusLat, zoomF)
                - (fy - anchorY()) / TILE;
        centerLon = Geo.tileXFToLon(ncx, zoomF);
        centerLat = Math.max(-85, Math.min(85,
                Geo.tileYFToLat(ncy, zoomF)));
        invalidate();
    }

    /** Smooth animated zoom toward a target level (double-tap/+/-). */
    private void animateZoomTo(double target, float fx, float fy) {
        target = Geo.clampZoom(target);
        animFromZoom = zoomF;
        animToZoom = target;
        animFocusX = fx; animFocusY = fy;
        animStartMs = System.currentTimeMillis();
        animating = true;
        postInvalidateOnAnimation();
    }

    private void stepZoomAnimation() {
        if (!animating) return;
        float t = (System.currentTimeMillis() - animStartMs) / 280f;
        if (t >= 1f) {
            animating = false;
            zoomAt(animToZoom, animFocusX, animFocusY);
            notifyCenter();
            return;
        }
        double e = 1 - Math.pow(1 - t, 3); // ease-out cubic
        zoomAt(animFromZoom + (animToZoom - animFromZoom) * e,
                animFocusX, animFocusY);
        postInvalidateOnAnimation();
    }

    public void setAccuracy(float m) { accuracyM = m; invalidate(); }

    public void setCurrentRoad(String road) {
        String r = road == null ? "" : road.trim();
        if (!r.equals(currentRoad)) { currentRoad = r; invalidate(); }
    }

    /** Space taken by banner (top) and bottom bar, in dp. */
    public void setOverlayInsets(float topDp, float bottomDp) {
        insetTopDp = topDp; insetBottomDp = bottomDp;
        fitTrip();
    }

    public boolean northUpOverride() { return northUpOverride; }

    // Compass button, right side under the banner. Tap toggles
    // north-up override; tap again resumes heading-up.
    private RectF compassRect() {
        float s = 44 * dp;
        float top = (insetTopDp + 12) * dp;
        return new RectF(getWidth() - s - 12 * dp, top,
                getWidth() - 12 * dp, top + s);
    }

    private void drawCompass(Canvas c) {
        RectF r = compassRect();
        float cx = r.centerX(), cy = r.centerY();
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(dark ? 0xE62C2C2E : 0xE6FFFFFF);
        c.drawCircle(cx, cy, r.width() / 2f, paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(1.2f * dp);
        paint.setColor(dark ? 0xFF48484A : 0xFFD8D2E8);
        c.drawCircle(cx, cy, r.width() / 2f, paint);
        paint.setStyle(Paint.Style.FILL);
        c.save();
        // Real compass: needle points true north relative to
        // the phone itself (rotate the phone, needle counter-
        // rotates; tilt it, the face foreshortens). Falls back
        // to map bearing with no magnetometer.
        double needleDeg = Double.isNaN(compassHeading)
                ? -shownBearing : -compassHeading;
        // Face foreshortens as the phone tilts away from a
        // natural ~45-degree hold, like a real compass card.
        double tiltDev = Math.min(45.0,
                Math.abs(Math.abs(compassPitch) - 45.0));
        double tiltSquash = Double.isNaN(compassHeading) ? 1.0
                : 1.0 - (tiltDev / 45.0) * 0.30;
        c.translate(cx, cy);
        c.scale(1f, (float) tiltSquash);
        c.translate(-cx, -cy);
        c.rotate((float) needleDeg, cx, cy);
        Path north = new Path();
        north.moveTo(cx, cy - 15 * dp);
        north.lineTo(cx + 6 * dp, cy + 2 * dp);
        north.lineTo(cx - 6 * dp, cy + 2 * dp);
        north.close();
        paint.setColor(0xFFE5484D);
        c.drawPath(north, paint);
        Path south = new Path();
        south.moveTo(cx, cy + 15 * dp);
        south.lineTo(cx + 6 * dp, cy - 2 * dp);
        south.lineTo(cx - 6 * dp, cy - 2 * dp);
        south.close();
        paint.setColor(dark ? 0xFFAEAEB2 : 0xFF8E8E93);
        c.drawPath(south, paint);
        c.restore();
        paint.setTextSize(9 * dp);
        paint.setFakeBoldText(true);
        paint.setColor(dark ? Color.WHITE : 0xFF333333);
        String n = "N";
        c.drawText(n, cx - paint.measureText(n) / 2f,
                cy - r.width() / 2f + 11 * dp, paint);
        paint.setFakeBoldText(false);
    }

    // +/- zoom buttons, bottom-left above the bottom bar.
    private RectF zoomBtnRect(boolean plus) {
        float s = 40 * dp, m = 12 * dp;
        float bottom = getHeight() - (48 + insetBottomDp) * dp;
        float top = plus ? bottom - 2 * s - 8 * dp : bottom - s;
        return new RectF(m, top, m + s, top + s);
    }

    private void drawZoomButtons(Canvas c) {
        for (int i = 0; i < 2; i++) {
            RectF r = zoomBtnRect(i == 0);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(dark ? 0xE62C2C2E : 0xE6FFFFFF);
            c.drawRoundRect(r, 10 * dp, 10 * dp, paint);
            paint.setColor(dark ? Color.WHITE : 0xFF333333);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(2.2f * dp);
            paint.setStrokeCap(Paint.Cap.ROUND);
            float cx = r.centerX(), cy = r.centerY(), a = 8 * dp;
            c.drawLine(cx - a, cy, cx + a, cy, paint);
            if (i == 0) c.drawLine(cx, cy - a, cx, cy + a, paint);
            paint.setStyle(Paint.Style.FILL);
        }
    }
    public void setShowPin(boolean b) { showPin = b; invalidate(); }

    public void setCompact(boolean b) {
        compact = b;
        if (b) autoCamera = true;
        fitTrip();
    }

    public void setNavigation(boolean b) {
        navMode = b;
        if (!b) targetZoomF = -1;
        fitTrip();
    }

    /** Tilted pseudo-3D navigation view on/off (flat = off). */
    public void setTilt(boolean b) {
        tiltMode = b;
        invalidate();
    }

    /** Follow camera on/off (pan turns it off, Recenter on). */
    public void setAutoCamera(boolean b) {
        autoCamera = b;
        if (b) fitTrip();
    }

    public void setBearing(double bearingDeg, double speed) {
        gpsBearing = bearingDeg;
        if (!Double.isNaN(bearingDeg)) lastBearing = bearingDeg;
        speedMps = speed;
        if (speed >= 1.2) lastMovingAt = System.currentTimeMillis();
        if (autoCamera) applyCamera();
        invalidate();
    }

    public void setNavHints(double distTurnM) {
        distToTurnM = distTurnM;
        if (autoCamera) applyCamera();
    }

    /** Best known heading: GPS, else movement, else route.
     *  Cached briefly: anchor math asks every projection. */
    private double knownBearing() {
        long nowMs = System.currentTimeMillis();
        if (nowMs - knownBearingAt < 400) return knownBearingCached;
        knownBearingAt = nowMs;
        knownBearingCached = computeKnownBearing();
        return knownBearingCached;
    }

    private double computeKnownBearing() {
        boolean moving = speedMps >= 1.2;
        if (moving && !Double.isNaN(gpsBearing)) return gpsBearing;
        if (moving && !Double.isNaN(moveBearing)) {
            return moveBearing;
        }
        // Stationary: the device compass aims the arrow puck
        // (and heading-up map) as Carl turns the phone.
        if (!Double.isNaN(compassHeading)) return compassHeading;
        if (!Double.isNaN(gpsBearing)) return gpsBearing;
        if (!Double.isNaN(moveBearing)) return moveBearing;
        if (!Double.isNaN(lastBearing)) return lastBearing;
        RouteLogic.Route r = activeRoute();
        if (r != null && r.points() > 1 && hasUser) {
            // Aim at a route point a little ahead of the rider,
            // so the arrow + heading exist before moving.
            for (int k = 0; k < r.points(); k++) {
                if (Geo.distanceMeters(userLat, userLon,
                        r.lats[k], r.lons[k]) > 40) {
                    return Geo.bearingDegrees(userLat, userLon,
                            r.lats[k], r.lons[k]);
                }
            }
        }
        if (hasUser && hasDest && Geo.distanceMeters(
                userLat, userLon, destLat, destLon) > 10) {
            return Geo.bearingDegrees(userLat, userLon,
                    destLat, destLon);
        }
        return Double.NaN;
    }

    private boolean navActive() {
        // Heading-up for the whole trip, stopped or moving:
        // the old speed/20s gate dropped PiP back to a flat
        // north-up map with a blue dot at every stop.
        navActiveCached = navMode && !northUpOverride && tripMode
                && hasUser && autoCamera
                && !Double.isNaN(knownBearing());
        return navActiveCached;
    }

    private boolean tiltActive() {
        return tiltMode && navActiveCached;
    }

    /** Screen anchor of the map center geo point. In navigation
     *  the rider sits in the lower third, road ahead above. */
    private float anchorX() { return getWidth() / 2f; }
    private float anchorY() {
        return navActiveCached
                ? getHeight() * (compact ? 0.64f : 0.66f)
                : getHeight() / 2f;
    }
    public void setRadiusM(double m) { radiusM = m; invalidate(); }
    public double centerLat() { return centerLat; }
    public double centerLon() { return centerLon; }

    public void centerOn(double lat, double lon, int z) {
        centerLat = lat; centerLon = lon;
        if (z > 0) zoomF = Geo.clampZoom(z);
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
        if (!Double.isNaN(prevUserLat)
                && Geo.distanceMeters(prevUserLat, prevUserLon,
                        lat, lon) > 12) {
            moveBearing = Geo.bearingDegrees(prevUserLat,
                    prevUserLon, lat, lon);
            lastBearing = moveBearing;
            prevUserLat = lat; prevUserLon = lon;
        } else if (Double.isNaN(prevUserLat)) {
            prevUserLat = lat; prevUserLon = lon;
        }
        hasUser = true; userLat = lat; userLon = lon;
        checkOffRoute();
        maybeFetchRoute();
        if (autoCamera) applyCamera();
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

    // Trimmed-route cache: trimming allocates, and the flag
    // animation redraws every 60 ms, so only re-trim when the
    // route or the rider's along-route position bucket changes.
    private RouteLogic.Route trimmedCache;
    private long trimmedForFetchedAt = -1;
    private long trimmedBucket = Long.MIN_VALUE;

    /**
     * The route to draw/navigate: the road polyline trimmed to
     * the nearest road point ahead of the rider, or null for
     * the faint dotted straight-guide fallback. Never includes
     * a straight segment from the rider.
     */
    private RouteLogic.Route activeRoute() {
        if (!hasDest || !hasUser) return null;
        RouteLogic.Route r = sharedRoute;
        if (!RouteLogic.usableFor(r, userLat, userLon, destLat, destLon)) {
            return null;
        }
        double progress = NavLogic.nearestOnRoute(r, userLat, userLon)[1];
        long bucket = Math.round(progress / 25.0);
        if (trimmedCache == null || trimmedForFetchedAt != r.fetchedAtMs
                || trimmedBucket != bucket) {
            trimmedCache = RouteLogic.trimmedFor(r, userLat, userLon);
            trimmedForFetchedAt = r.fetchedAtMs;
            trimmedBucket = bucket;
        }
        return trimmedCache;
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
     * faint dotted straight guide, labelled as such by the UI.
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
            mainHandler.post(() -> {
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
        return (float) ((Geo.lonToTileXF(lon, zoomF)
                - Geo.lonToTileXF(centerLon, zoomF)) * TILE
                + anchorX());
    }

    private float projY(double lat) {
        return (float) ((Geo.latToTileYF(lat, zoomF)
                - Geo.latToTileYF(centerLat, zoomF)) * TILE
                + anchorY());
    }

    /** Frame the trip: navigation camera while riding, else
     *  fit rider + stop (compact PiP pads stay inside the
     *  little window, so it can never zoom out to a region). */
    public void fitTrip() {
        if (getWidth() == 0 || getHeight() == 0) {
            // Detached or not laid out yet: remember and fit on
            // attach/size instead of a post() that may never run.
            pendingFit = true;
            if (isAttachedToWindow()) {
                mainHandler.postDelayed(() -> {
                    if (pendingFit && getWidth() > 0) {
                        pendingFit = false;
                        fitTrip();
                    }
                }, 50);
            }
            return;
        }
        pendingFit = false;
        applyCamera();
        invalidate();
    }

    private void applyCamera() {
        if (getWidth() == 0 || getHeight() == 0) return;
        if (!hasDest && !hasUser) return;
        if (navActive()) {
            // Rider anchored lower-third, heading up, zoom by
            // speed / next turn / remaining distance. Zoom is
            // eased in onDraw toward this target.
            centerLat = userLat;
            centerLon = userLon;
            double distDest = hasDest ? Geo.distanceMeters(
                    userLat, userLon, destLat, destLon) : -1;
            targetZoomF = Geo.navZoom(speedMps, distToTurnM,
                    distDest) - (compact ? 0.3 : 0);
            if (Math.abs(targetZoomF - zoomF) > 2.5) {
                zoomF = targetZoomF; // first fix: no long glide
            }
            return;
        }
        targetZoomF = -1;
        double padX = compact ? 14 * dp : 44 * dp;
        double padTop = compact ? 64 * dp
                : Math.max(44 * dp, (insetTopDp + 16) * dp);
        double padBot = compact ? 52 * dp
                : Math.max(44 * dp, (insetBottomDp + 16) * dp);
        double[] cam = Geo.fitCamera(userLat, userLon, destLat,
                destLon, hasUser, hasDest, radiusM, getWidth(),
                getHeight(), padX, padTop, padBot, compact);
        zoomF = cam[0];
        centerLat = cam[1];
        centerLon = cam[2];
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        // PiP enter/resize (and rotation): refit to the new
        // window instead of keeping a camera framed for the
        // full screen.
        if (w > 0 && h > 0 && tripMode && (compact || autoCamera)) {
            mainHandler.post(this::fitTrip);
        }
    }

    private void notifyCenter() {
        if (listener != null) listener.onCenterChanged(centerLat, centerLon);
    }

    /** Ease heading + nav zoom toward their targets. */
    private void stepNavAnimation() {
        long now = System.currentTimeMillis();
        double dt = lastFrameAt == 0 ? 0.016
                : Math.min(0.1, (now - lastFrameAt) / 1000.0);
        lastFrameAt = now;
        navActive();
        double target = (navMode && !northUpOverride && tripMode
                && autoCamera)
                ? Geo.navTargetBearing(knownBearing(), speedMps,
                        now - lastMovingAt)
                : 0;
        boolean moving = Math.abs(Geo.angleDelta(shownBearing,
                target)) > 0.05;
        if (moving) {
            shownBearing = Geo.lerpAngle(shownBearing, target,
                    110.0 * dt);
        } else {
            shownBearing = target;
        }
        if (targetZoomF > 0
                && Math.abs(targetZoomF - zoomF) > 0.005) {
            zoomF += (targetZoomF - zoomF)
                    * Math.min(1.0, dt * 2.5);
            moving = true;
        }
        double tiltTarget = tiltActive() ? 1.0 : 0.0;
        if (Math.abs(tiltTarget - shownTilt) > 0.005) {
            shownTilt += (tiltTarget - shownTilt)
                    * Math.min(1.0, dt * 3.0);
            moving = true;
        } else {
            shownTilt = tiltTarget;
        }
        if (moving) postInvalidateDelayed(16);
    }

    /**
     * Scene transform: heading-up rotation around the anchor,
     * then the pseudo-3D ground-plane tilt (projective matrix,
     * see Geo.tiltProject). Tiles, route and radius draw under
     * it; markers draw upright at screenProj() positions.
     */
    private Matrix sceneMatrix() {
        Matrix m = new Matrix();
        m.postRotate((float) -shownBearing, anchorX(), anchorY());
        if (shownTilt > 0.001) {
            double t = Math.toRadians(
                    Geo.TILT_DEG * Math.min(1, shownTilt));
            Matrix tilt = new Matrix();
            tilt.setValues(new float[]{
                    1f, 0f, 0f,
                    0f, (float) Math.cos(t), 0f,
                    0f, (float) (-Math.sin(t)
                            / Geo.tiltFocal(getHeight())), 1f});
            tilt.preTranslate(-anchorX(), -anchorY());
            tilt.postTranslate(anchorX(), anchorY());
            m.postConcat(tilt);
        }
        return m;
    }

    /** Geo point -> final screen px (rotation + tilt applied). */
    private float[] screenProj(double lat, double lon) {
        float[] pt = {projX(lon), projY(lat)};
        sceneMatrix().mapPoints(pt);
        return pt;
    }

    @Override
    protected void onDraw(Canvas c) {
        stepZoomAnimation();
        stepNavAnimation();
        int w = getWidth(), h = getHeight();
        // Map-like neutral background (never a black flash): the
        // pale tone of OSM land, slightly deeper in dark mode.
        paint.setStyle(Paint.Style.FILL);
        if (shownTilt > 0.01) {
            // Sky above the tilted horizon: pale blue melting
            // into the map tone, so the corners the ground
            // plane cannot cover read as sky, never black.
            paint.setShader(new LinearGradient(0, 0, 0, h,
                    new int[]{0xFFBFD9EC, 0xFFDCE9F2, 0xFFE8E4DC},
                    new float[]{0f, 0.34f, 0.62f},
                    Shader.TileMode.CLAMP));
            c.drawRect(0, 0, w, h, paint);
            paint.setShader(null);
        } else {
            paint.setColor(dark ? 0xFF2A2D30 : 0xFFE8E4DC);
            c.drawRect(0, 0, w, h, paint);
        }

        int zb = Geo.baseZoom(zoomF);
        float tilePx = (float) (TILE * Geo.tileScale(zoomF));
        double cx = Geo.lonToTileX(centerLon, zb);
        double cy = Geo.latToTileY(centerLat, zb);
        // Rotated (heading-up) view needs tiles out to the
        // corners: cover the diagonal, not just w x h.
        double diag = Math.hypot(w, h);
        // Tilt shows much farther ahead than the flat view:
        // cover the extra ground toward the horizon.
        double aheadPx = Geo.tiltAheadPx(anchorY(), h, shownTilt);
        int extraAhead = (int) Math.max(0,
                (aheadPx - diag / 2) / tilePx) + 2;
        // Anchor sits in the lower third, so the top corners
        // are much farther than diag/2: cover anchor-to-corner
        // plus the tilted horizon reach, capped for sanity.
        double cover = Math.hypot(w, h) + aheadPx;
        int tilesX = Math.min(27, (int) (cover / tilePx) + 4);
        int tilesY = Math.min(27,
                (int) (cover / tilePx) + 4 + extraAhead);
        int x0 = (int) Math.floor(cx) - tilesX / 2;
        int y0 = (int) Math.floor(cy) - tilesY / 2 - extraAhead / 2;
        int max = 1 << zb;
        long now = System.currentTimeMillis();
        boolean fading = false;
        c.save();
        c.concat(sceneMatrix());

        for (int tx = x0; tx < x0 + tilesX; tx++) {
            for (int ty = y0; ty < y0 + tilesY; ty++) {
                if (ty < 0 || ty >= max) continue;
                int wx = ((tx % max) + max) % max;
                float left = (float) ((tx - cx) * tilePx + anchorX());
                float top = (float) ((ty - cy) * tilePx + anchorY());
                RectF dst = new RectF(left, top, left + tilePx,
                        top + tilePx);
                String key = zb + "/" + wx + "/" + ty;
                Bitmap bmp = cacheGet(key);
                if (bmp == null) {
                    // Not loaded yet: stretch the parent (or
                    // grandparent) tile quadrant, or shrink the
                    // four child tiles, so the map is always a
                    // picture — never blank, never black.
                    drawPlaceholder(c, zb, wx, ty, dst);
                    requestTile(zb, wx, ty);
                } else {
                    Long loadedAt = tileLoadedAt.get(key);
                    int alpha = 255;
                    if (loadedAt != null && now - loadedAt < 200) {
                        // Crossfade the sharp tile in over its
                        // stretched parent.
                        drawPlaceholder(c, zb, wx, ty, dst);
                        alpha = (int) (255 * (now - loadedAt) / 200);
                        fading = true;
                    }
                    bmpPaint.setAlpha(alpha);
                    c.drawBitmap(bmp, null, dst, bmpPaint);
                    bmpPaint.setAlpha(255);
                }
            }
        }
        if (fading) postInvalidateDelayed(16);
        maybePrefetch(zb, cx, cy);

        if (showPin && !tripMode) {
            float px = w / 2f, py = h / 2f;
            // radius circle
            double mpp = Geo.metersPerPixelF(centerLat, zoomF);
            float rPx = (float) (radiusM / mpp);
            paint.setColor(0x33007AFF);
            c.drawCircle(px, py, rPx, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(compact ? 2 : 3);
            paint.setColor(0xFF007AFF);
            c.drawCircle(px, py, rPx, paint);
            paint.setStyle(Paint.Style.FILL);
            drawDestinationMarker(c, px, py);
            // flag wave animation while the marker is on screen
            postInvalidateDelayed(60);
        }

        if (tripMode) drawTripOverlay(c);
        c.restore();
        if (shownTilt > 0.01) {
            // Horizon fade: far field melts into the map tone.
            int fadeTop = 0xB3CFE2F0;
            int fadeBot = 0x00CFE2F0;
            paint.setStyle(Paint.Style.FILL);
            paint.setShader(new LinearGradient(0, 0, 0,
                    h * 0.38f, fadeTop, fadeBot,
                    Shader.TileMode.CLAMP));
            c.drawRect(0, 0, w, h * 0.38f, paint);
            paint.setShader(null);
        }
        if (tripMode) drawTripMarkers(c);

        if (!compact) {
            drawZoomButtons(c);
            if (tripMode) drawCompass(c);
        }

        // attribution (required by OpenStreetMap); tiny single
        // line in the PiP window
        String attr = compact
                ? (activeRoute() != null
                        ? "\u00A9 OpenStreetMap \u00B7 OSRM"
                        : "\u00A9 OpenStreetMap")
                : (activeRoute() != null
                        ? "\u00A9 OpenStreetMap contributors \u00B7 Route OSRM"
                        : "\u00A9 OpenStreetMap contributors");
        paint.setTextSize((compact ? 7.5f : 10f) * dp);
        float tw = paint.measureText(attr);
        float ah = (compact ? 13f : 18f) * dp;
        float abot = h - insetBottomDp * dp;
        float ax = compact ? 0 : w - tw - 10 * dp;
        paint.setColor(0xB3FFFFFF);
        c.drawRect(ax, abot - ah, ax + tw + 10 * dp, abot, paint);
        paint.setColor(0xFF333333);
        c.drawText(attr, ax + 5 * dp, abot - ah * 0.28f, paint);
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
        // Drawn upright in screen space (never tilted/squashed),
        // shrunk in the PiP window.
        c.save();
        float ms = compact ? 0.55f : 1f;
        float t = (System.currentTimeMillis() % 2400) / 2400f;

        // small ground shadow under her feet, on the road
        paint.setColor(0x40000000);
        c.drawOval(new RectF(px - 20 * dp * ms, py - 4 * dp * ms,
                px + 20 * dp * ms, py + 4 * dp * ms), paint);
        // exact-point dot on the coordinate
        paint.setColor(accentColor);
        c.drawCircle(px, py, 3 * dp * ms, paint);
        paint.setColor(Color.WHITE);
        c.drawCircle(px, py, 1.4f * dp * ms, paint);

        float feetY = py; // nakatapak sa daan: feet on the coordinate

        // flag pole, planted on the ground beside her
        float poleX = px + 16 * dp * ms;
        float poleTop = feetY - 58 * dp * ms;
        paint.setColor(0xFF8A6D3B);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(2.4f * dp * ms);
        paint.setStrokeCap(Paint.Cap.ROUND);
        c.drawLine(poleX, feetY, poleX, poleTop, paint);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0xFFFFCC00);
        c.drawCircle(poleX, poleTop - 2 * dp * ms, 3 * dp * ms, paint);

        // waving violet flag with a white star
        float wave = (float) Math.sin(t * Math.PI * 2 + 1.2) * 2.4f * dp * ms;
        float flagW = 34 * dp * ms, flagH = 20 * dp * ms;
        Path flag = new Path();
        flag.moveTo(poleX, poleTop);
        flag.quadTo(poleX + flagW * 0.5f, poleTop - 3 * dp * ms + wave,
                poleX + flagW, poleTop + 2 * dp * ms + wave);
        flag.lineTo(poleX + flagW, poleTop + flagH + wave * 0.6f);
        flag.quadTo(poleX + flagW * 0.5f,
                poleTop + flagH - 3 * dp * ms + wave * 0.6f,
                poleX, poleTop + flagH);
        flag.close();
        paint.setColor(accentColor);
        c.drawPath(flag, paint);
        paint.setColor(0xFF22D3EE);
        Path stripe = new Path();
        stripe.moveTo(poleX, poleTop + flagH * 0.68f);
        stripe.quadTo(poleX + flagW * 0.5f,
                poleTop + flagH * 0.68f - 3 * dp * ms + wave * 0.6f,
                poleX + flagW, poleTop + flagH * 0.68f + wave * 0.6f);
        stripe.lineTo(poleX + flagW, poleTop + flagH + wave * 0.6f);
        stripe.quadTo(poleX + flagW * 0.5f,
                poleTop + flagH - 3 * dp * ms + wave * 0.6f,
                poleX, poleTop + flagH);
        stripe.close();
        c.drawPath(stripe, paint);
        paint.setColor(Color.WHITE);
        drawStar(c, poleX + flagW * 0.42f,
                poleTop + flagH * 0.36f + wave * 0.5f, 5.2f * dp * ms);

        // C2 herself, standing on the road at the stop
        if (mascot != null) {
            float mh = 62 * dp * ms;
            float mw = mh * mascot.getWidth() / mascot.getHeight();
            float left = px - mw * 0.58f;
            RectF dst = new RectF(left, feetY - mh, left + mw, feetY);
            c.drawBitmap(mascot, null, dst, bmpPaint);
        }
        c.restore();
    }

    /**
     * Faint dotted grey connector (rider to nearest road point,
     * stop to road end, or the offline straight guide). Thin,
     * grey and dotted so it can never be mistaken for the solid
     * violet road route. Skipped when the points already meet.
     */
    private void drawDottedConnector(Canvas c, float x1, float y1,
                                     float x2, float y2) {
        if (Math.hypot(x2 - x1, y2 - y1) < 6 * dp) return;
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setPathEffect(new DashPathEffect(
                new float[]{1.5f * dp, 5 * dp}, 0));
        paint.setStrokeWidth(2 * dp);
        paint.setColor(dark ? 0x99CCCCCC : 0x99888888);
        c.drawLine(x1, y1, x2, y2, paint);
        paint.setPathEffect(null);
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
                // Real road route (OSRM): ONLY the road polyline,
                // trimmed to the nearest road point. It never
                // starts at the blue dot, so joining a cached
                // route can never draw a solid straight line
                // across buildings (the old violet triangle).
                Path path = new Path();
                for (int k = 0; k < route.points(); k++) {
                    float x = projX(route.lons[k]);
                    float y = projY(route.lats[k]);
                    if (k == 0) path.moveTo(x, y); else path.lineTo(x, y);
                }
                // Traveled portion (behind the rider) dimmed,
                // from the full route up to the join point.
                RouteLogic.Route full = sharedRoute;
                if (full != null && full.points() > 1
                        && RouteLogic.usableFor(full, userLat,
                                userLon, destLat, destLon)) {
                    double[] near = NavLogic.nearestPointOnRoute(
                            full, userLat, userLon);
                    int seg = (int) near[4];
                    if (seg >= 0 && near[1] > 30) {
                        Path done = new Path();
                        for (int k = 0; k <= seg; k++) {
                            float x = projX(full.lons[k]);
                            float y = projY(full.lats[k]);
                            if (k == 0) done.moveTo(x, y);
                            else done.lineTo(x, y);
                        }
                        done.lineTo(projX(near[3]), projY(near[2]));
                        paint.setPathEffect(null);
                        paint.setStrokeWidth((compact ? 7 : 10) * dp);
                        paint.setColor(0xB3FFFFFF);
                        c.drawPath(done, paint);
                        paint.setStrokeWidth((compact ? 4.5f : 6.5f) * dp);
                        paint.setColor(dark ? 0xFF6E6E73 : 0xFFB9B3CC);
                        c.drawPath(done, paint);
                    }
                }
                // Thick route ahead: white casing + violet core,
                // readable at a glance like a game minimap.
                paint.setPathEffect(null);
                paint.setStrokeWidth((compact ? 11 : 13) * dp);
                paint.setColor(0xE6FFFFFF);
                c.drawPath(path, paint);
                paint.setStrokeWidth((compact ? 7.5f : 9) * dp);
                paint.setColor(accentColor);
                c.drawPath(path, paint);
                paint.setStrokeWidth((compact ? 2 : 3) * dp);
                paint.setColor(0xFFA78BFA);
                c.drawPath(path, paint);
                // Faint dotted grey connectors where the rider /
                // stop sit off the road line: clearly NOT part
                // of the route (thin, grey, dotted, no casing).
                drawDottedConnector(c, ux, uy,
                        projX(route.lons[0]), projY(route.lats[0]));
                drawDottedConnector(c, dx, dy,
                        projX(route.lons[route.points() - 1]),
                        projY(route.lats[route.points() - 1]));
            } else {
                // No road route (offline / no road): faint dotted
                // grey straight guide, labelled as such by the
                // UI. Never solid, never violet.
                drawDottedConnector(c, ux, uy, dx, dy);
            }
            paint.setStyle(Paint.Style.FILL);
        }
        if (hasDest) {
            float px = projX(destLon), py = projY(destLat);
            double mpp = Geo.metersPerPixelF(destLat, zoomF);
            float rPx = (float) (radiusM / mpp);
            paint.setColor(0x33007AFF);
            c.drawCircle(px, py, rPx, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(compact ? 2 : 3);
            paint.setColor(0xFF007AFF);
            c.drawCircle(px, py, rPx, paint);
            paint.setStyle(Paint.Style.FILL);
        }
    }

    /**
     * Markers in upright screen space (positions projected
     * through rotation + tilt): C2 at the stop and the rider
     * puck never squash with the tilted ground plane.
     */
    private void drawTripMarkers(Canvas c) {
        if (hasDest) {
            float[] d = screenProj(destLat, destLon);
            // Only when on/near screen: far ahead under tilt she
            // compresses toward the horizon like the map does.
            if (d[0] > -80 * dp && d[0] < getWidth() + 80 * dp
                    && d[1] > -80 * dp
                    && d[1] < getHeight() + 80 * dp) {
                drawDestinationMarker(c, d[0], d[1]);
            }
            postInvalidateDelayed(60); // flag wave
        }
        if (hasUser) {
            float[] u = screenProj(userLat, userLon);
            float ux = u[0], uy = u[1];
            float us = compact ? 0.9f : 1f;
            // Accuracy halo, sized from real GPS accuracy.
            double mppU = Geo.metersPerPixelF(userLat, zoomF);
            float halo = accuracyM > 0
                    ? (float) Math.max(20 * dp * us, Math.min(
                            72 * dp * us, accuracyM / mppU))
                    : 20 * dp * us;
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0x26007AFF);
            c.drawCircle(ux, uy, halo, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(1.2f * dp);
            paint.setColor(0x40007AFF);
            c.drawCircle(ux, uy, halo, paint);
            paint.setStyle(Paint.Style.FILL);
            // White ring puck under the arrow.
            paint.setColor(0x40000000);
            c.drawCircle(ux, uy + 2 * dp * us, 17 * dp * us, paint);
            paint.setColor(Color.WHITE);
            c.drawCircle(ux, uy, 17 * dp * us, paint);
            {
                // Navigation arrow ALWAYS during a trip, never
                // a blue dot: up-screen heading-up, pointing
                // along the bearing north-up, held while
                // stopped via the bearing fallbacks.
                double kb = knownBearing();
                double arrowDeg = Double.isNaN(kb) ? 0
                        : kb - shownBearing;
                c.save();
                c.rotate((float) arrowDeg, ux, uy);
                float a = 14.5f * dp * us;
                Path arrow = new Path();
                arrow.moveTo(ux, uy - a);
                arrow.lineTo(ux + a * 0.72f, uy + a * 0.85f);
                arrow.lineTo(ux, uy + a * 0.42f);
                arrow.lineTo(ux - a * 0.72f, uy + a * 0.85f);
                arrow.close();
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(Color.WHITE);
                paint.setStrokeWidth(3 * dp * us);
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeJoin(Paint.Join.ROUND);
                c.drawPath(arrow, paint);
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(0xFF007AFF);
                c.drawPath(arrow, paint);
                c.restore();
            }
            // Current road name chip under the puck (upright).
            if (!currentRoad.isEmpty()) {
                c.save();
                String road = currentRoad.length() > 26
                        ? currentRoad.substring(0, 25) + "\u2026"
                        : currentRoad;
                paint.setTextSize((compact ? 10.5f : 13f) * dp);
                paint.setFakeBoldText(true);
                float tw = paint.measureText(road);
                float padX = 9 * dp * us, chipH = 24 * dp * us;
                float chipTop = uy + 21 * dp * us;
                float maxTop = getHeight() - insetBottomDp * dp
                        - chipH - 6 * dp;
                if (chipTop > maxTop) {
                    // PiP / low puck: chip above the puck instead
                    // of clipped by the bottom bar.
                    chipTop = uy - 21 * dp * us - chipH;
                }
                float chipW = tw + 2 * padX;
                float chipLeft = Math.max(6 * dp, Math.min(
                        ux - chipW / 2f,
                        getWidth() - chipW - 6 * dp));
                RectF chip = new RectF(chipLeft, chipTop,
                        chipLeft + chipW, chipTop + chipH);
                paint.setColor((0xE6 << 24) | (accentColor & 0x00FFFFFF));
                c.drawRoundRect(chip, chipH / 2f, chipH / 2f, paint);
                paint.setColor(Color.WHITE);
                c.drawText(road, chipLeft + padX,
                        chipTop + chipH * 0.68f, paint);
                paint.setFakeBoldText(false);
                c.restore();
            }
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

    private static Bitmap cacheGet(String key) {
        synchronized (cache) { return cache.get(key); }
    }

    private static void cachePut(String key, Bitmap bmp) {
        synchronized (cache) {
            Bitmap old = cache.put(key, bmp);
            if (old != null) cacheBytes -= old.getByteCount();
            cacheBytes += bmp.getByteCount();
            Iterator<Map.Entry<String, Bitmap>> it =
                    cache.entrySet().iterator();
            while (cacheBytes > TILE_CACHE_BUDGET && it.hasNext()) {
                Map.Entry<String, Bitmap> e = it.next();
                if (e.getKey().equals(key)) continue;
                cacheBytes -= e.getValue().getByteCount();
                tileLoadedAt.remove(e.getKey());
                it.remove();
            }
        }
    }

    /**
     * Draw a stand-in for a tile that has not loaded yet: the
     * matching quadrant of its parent (or grandparent) tile
     * stretched to fill, or its four child tiles shrunk when
     * zooming out. Keeps a real map picture on screen at all
     * times during zoom, like Google Maps.
     */
    private void drawPlaceholder(Canvas c, int z, int x, int y,
                                 RectF dst) {
        for (int up = 1; up <= 2 && z - up >= 0; up++) {
            int pz = z - up;
            int px = x >> up, py = y >> up;
            Bitmap parent = cacheGet(pz + "/" + px + "/" + py);
            if (parent == null) {
                if (up == 1) requestTile(pz, px, py);
                continue;
            }
            int div = 1 << up;
            int sub = TILE / div;
            int sx = (x & (div - 1)) * sub;
            int sy = (y & (div - 1)) * sub;
            c.drawBitmap(parent, new Rect(sx, sy, sx + sub, sy + sub),
                    dst, bmpPaint);
            return;
        }
        // Zooming out: children from the deeper level, if cached.
        if (z < 19) {
            boolean any = false;
            for (int qx = 0; qx < 2; qx++) {
                for (int qy = 0; qy < 2; qy++) {
                    Bitmap child = cacheGet((z + 1) + "/"
                            + (x * 2 + qx) + "/" + (y * 2 + qy));
                    if (child == null) continue;
                    any = true;
                    float hw = dst.width() / 2, hh = dst.height() / 2;
                    c.drawBitmap(child, null, new RectF(
                            dst.left + qx * hw, dst.top + qy * hh,
                            dst.left + (qx + 1) * hw,
                            dst.top + (qy + 1) * hh), bmpPaint);
                }
            }
            if (any) return;
        }
        // Truly nothing cached (first ever load): calm map-tone
        // fill, no grid, no black.
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0xFFDDD8CC);
        c.drawRect(dst, paint);
    }

    /** Load a tile async (disk cache first, then network). */
    private void requestTile(int z, int x, int y) {
        if (z < 0 || z > 19) return;
        int max = 1 << z;
        if (y < 0 || y >= max) return;
        x = ((x % max) + max) % max;
        String key = z + "/" + x + "/" + y;
        if (cacheGet(key) != null) return;
        synchronized (loading) {
            if (loading.contains(key)) return;
            Long retryAfter = tileRetryAfter.get(key);
            if (retryAfter != null
                    && System.currentTimeMillis() < retryAfter) {
                return; // offline backoff: no network spam
            }
            loading.add(key);
        }
        final int fz = z, fx = x, fy = y;
        io.execute(() -> {
            Bitmap loaded = loadTile(fz, fx, fy);
            mainHandler.post(() -> {
                synchronized (loading) { loading.remove(key); }
                if (loaded != null) {
                    synchronized (loading) {
                        tileRetryAfter.remove(key);
                    }
                    cachePut(key, loaded);
                    tileLoadedAt.put(key, System.currentTimeMillis());
                    invalidate();
                } else {
                    synchronized (loading) {
                        tileRetryAfter.put(key,
                                System.currentTimeMillis() + 60_000);
                    }
                }
            });
        });
    }

    /**
     * Prefetch the ring around the view and the adjacent zoom
     * levels near the center, so pinch zoom lands on tiles that
     * are already decoded. Throttled; disk/network via requestTile.
     */
    private void maybePrefetch(int zb, double cx, double cy) {
        long now = System.currentTimeMillis();
        if (zb == lastPrefetchZoom && now - lastPrefetchAt < 1500) return;
        lastPrefetchAt = now;
        lastPrefetchZoom = zb;
        int ccx = (int) Math.floor(cx), ccy = (int) Math.floor(cy);
        int rx = (int) (Math.hypot(getWidth(), getHeight())
                / TILE / 2) + 2;
        int ry = rx;
        for (int tx = ccx - rx; tx <= ccx + rx; tx++) {
            requestTile(zb, tx, ccy - ry);
            requestTile(zb, tx, ccy + ry);
        }
        for (int ty = ccy - ry; ty <= ccy + ry; ty++) {
            requestTile(zb, ccx - rx, ty);
            requestTile(zb, ccx + rx, ty);
        }
        // Adjacent levels around the center (where zoom heads).
        for (int dz = -1; dz <= 1; dz += 2) {
            int z2 = zb + dz;
            if (z2 < 3 || z2 > 19) continue;
            int px = (int) Math.floor(Geo.lonToTileX(centerLon, z2));
            int py = (int) Math.floor(Geo.latToTileY(centerLat, z2));
            for (int tx = px - 2; tx <= px + 2; tx++) {
                for (int ty = py - 2; ty <= py + 2; ty++) {
                    requestTile(z2, tx, ty);
                }
            }
        }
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
                animating = false;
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
                    // Screen drag -> map drag under heading-up
                    // rotation, so the map follows the finger.
                    double br = Math.toRadians(shownBearing);
                    double mdx = dx * Math.cos(br)
                            - dy * Math.sin(br);
                    double mdy = dx * Math.sin(br)
                            + dy * Math.cos(br);
                    double cx = Geo.lonToTileXF(centerLon, zoomF)
                            - mdx / TILE;
                    double cy = Geo.latToTileYF(centerLat, zoomF)
                            - mdy / TILE;
                    centerLon = Geo.tileXFToLon(cx, zoomF);
                    centerLat = Math.max(-85, Math.min(85,
                            Geo.tileYFToLat(cy, zoomF)));
                    lastX = e.getX(); lastY = e.getY();
                    invalidate();
                }
                return true;
            case MotionEvent.ACTION_UP:
                if (moved) notifyCenter();
                if (!moved
                        && System.currentTimeMillis() - downAt < 350) {
                    float ux = e.getX(), uy = e.getY();
                    if (!compact && tripMode
                            && compassRect().contains(ux, uy)) {
                        northUpOverride = !northUpOverride;
                        if (!northUpOverride) {
                            targetZoomF = -1;
                        }
                        if (autoCamera) applyCamera();
                        invalidate();
                    } else if (!compact
                            && zoomBtnRect(true).contains(ux, uy)) {
                        notifyPan();
                        animateZoomTo(Math.floor(zoomF) + 1,
                                getWidth() / 2f, getHeight() / 2f);
                    } else if (!compact
                            && zoomBtnRect(false).contains(ux, uy)) {
                        notifyPan();
                        animateZoomTo(Math.ceil(zoomF) - 1,
                                getWidth() / 2f, getHeight() / 2f);
                    } else {
                        long now = System.currentTimeMillis();
                        boolean doubleTap = now - lastTapUpAt < 300
                                && Math.hypot(ux - lastTapX,
                                        uy - lastTapY) < 48 * dp;
                        if (doubleTap) {
                            if (pendingTap != null) {
                                removeCallbacks(pendingTap);
                                pendingTap = null;
                            }
                            lastTapUpAt = 0;
                            notifyPan();
                            animateZoomTo(Math.floor(zoomF) + 1, ux, uy);
                        } else {
                            lastTapUpAt = now;
                            lastTapX = ux; lastTapY = uy;
                            if (tapListener != null) {
                                // Brief wait so a second tap can
                                // become a double-tap zoom instead.
                                pendingTap = () -> {
                                    pendingTap = null;
                                    tapListener.run();
                                };
                                postDelayed(pendingTap, 260);
                            }
                        }
                    }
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
