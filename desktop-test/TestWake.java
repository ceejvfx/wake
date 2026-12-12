import com.cjd.ziijhaywake.BackLogic;
import com.cjd.ziijhaywake.Friendly;
import com.cjd.ziijhaywake.Geo;
import com.cjd.ziijhaywake.GuideLogic;
import com.cjd.ziijhaywake.NavLogic;
import com.cjd.ziijhaywake.OfflineTiles;
import com.cjd.ziijhaywake.Regions;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import com.cjd.ziijhaywake.RouteLogic;
import com.cjd.ziijhaywake.TripLogic;
import com.cjd.ziijhaywake.WeatherLogic;

/** Desktop tests for Wake by CJVFX's pure location math. */
public class TestWake {
    static int passed = 0, failed = 0;

    static void check(String name, boolean ok) {
        if (ok) { passed++; System.out.println("PASS " + name); }
        else { failed++; System.out.println("FAIL " + name); }
    }

    static boolean near(double a, double b, double tol) {
        return Math.abs(a - b) <= tol;
    }

    public static void main(String[] args) {
        // Haversine: same point = 0
        check("same point zero",
                Geo.distanceMeters(14.676, 121.0437, 14.676, 121.0437) == 0);
        // 1 degree of latitude ~ 111.19 km
        check("one degree latitude",
                near(Geo.distanceMeters(14, 121, 15, 121), 111195, 500));
        // Quezon City to Manila ~ 10-11 km
        double qcMnl = Geo.distanceMeters(14.6760, 121.0437, 14.5995, 120.9842);
        check("QC to Manila ~10.7km", qcMnl > 10000 && qcMnl < 11500);
        // Short distance: 0.001 deg lat ~ 111 m
        check("short distance",
                near(Geo.distanceMeters(14.676, 121.0437, 14.677, 121.0437),
                        111.2, 2));
        // Symmetry
        check("symmetry", near(
                Geo.distanceMeters(14.6, 121.0, 14.7, 121.1),
                Geo.distanceMeters(14.7, 121.1, 14.6, 121.0), 0.001));

        // Adaptive polling: farther = slower or equal
        long far = Geo.pollIntervalMs(30000, 500, -1);
        long mid = Geo.pollIntervalMs(3000, 500, -1);
        long nearI = Geo.pollIntervalMs(700, 500, -1);
        check("poll far slowest", far > mid && mid > nearI);
        check("poll near fast", nearI <= 3000);
        // Fast vehicle near stop: interval capped by speed rule
        long fast = Geo.pollIntervalMs(1500, 500, 25); // 90 km/h
        check("poll speed cap", fast <= 20000 && fast >= 1500);
        // Inside radius: fastest
        check("poll inside radius",
                Geo.pollIntervalMs(300, 500, 10) == 1500);
        // min distance shrinks near stop
        check("minDist far", Geo.minDistanceM(20000, 500) == 100f);
        check("minDist near", Geo.minDistanceM(800, 500) == 0f);

        // ETA
        check("eta unknown speed", Geo.etaSeconds(5000, 500, 0) == -1);
        check("eta inside", Geo.etaSeconds(400, 500, 10) == 0);
        check("eta 4500m at 15mps = 300s",
                Geo.etaSeconds(5000, 500, 15) == 300);

        // Formatting
        check("format m", Geo.formatDistance(450).equals("450 m"));
        check("format km", Geo.formatDistance(1500).equals("1.5 km"));
        check("format eta min", Geo.formatEta(300).contains("5"));
        check("format eta unknown", Geo.formatEta(-1).isEmpty());

        // Radius clamp
        check("clamp low", Geo.clampRadius(10) == 100);
        check("clamp high", Geo.clampRadius(99999) == 5000);
        check("clamp mid", Geo.clampRadius(500) == 500);

        // Fractional zoom: base level + scale continuity
        check("baseZoom floor", Geo.baseZoom(15.9) == 15
                && Geo.baseZoom(16.0) == 16);
        check("tileScale range", near(Geo.tileScale(15.0), 1.0, 1e-9)
                && near(Geo.tileScale(15.5), Math.sqrt(2), 1e-9)
                && Geo.tileScale(15.99) < 2.0);
        check("zoom clamp", Geo.clampZoom(25) == 19
                && Geo.clampZoom(1) == 3);
        // Fractional tile coords match integer at whole levels
        check("frac tile x matches int",
                near(Geo.lonToTileXF(121.0437, 15.0),
                        Geo.lonToTileX(121.0437, 15), 1e-9));
        check("frac tile y roundtrip",
                near(Geo.tileYFToLat(Geo.latToTileYF(14.676, 15.4), 15.4),
                        14.676, 1e-9));
        // Continuity across a level boundary: world-pixel position
        // of a point barely changes from 15.99 to 16.01 relative
        // scale (ratio = 2^0.02, no jump).
        double pxA = Geo.lonToTileXF(121.05, 15.99);
        double pxB = Geo.lonToTileXF(121.05, 16.01);
        check("zoom continuity", near(pxB / pxA, Math.pow(2, 0.02), 1e-9));
        // Parent tile quadrants for placeholders
        int[] par = Geo.parentTile(7, 11);
        check("parent tile", par[0] == 3 && par[1] == 5
                && par[2] == 1 && par[3] == 1);
        int[] par2 = Geo.parentTile(8, 10);
        check("parent tile even", par2[0] == 4 && par2[1] == 5
                && par2[2] == 0 && par2[3] == 0);
        check("mpp frac halves per level", near(
                Geo.metersPerPixelF(14.676, 15.0)
                        / Geo.metersPerPixelF(14.676, 16.0), 2.0, 1e-9));

        // Tile math round-trip
        double tx = Geo.lonToTileX(121.0437, 15);
        check("tile x roundtrip",
                near(Geo.tileXToLon(tx, 15), 121.0437, 1e-9));
        double ty = Geo.latToTileY(14.6760, 15);
        check("tile y roundtrip",
                near(Geo.tileYToLat(ty, 15), 14.6760, 1e-9));
        check("meters per pixel z15 equator ~4.78",
                near(Geo.metersPerPixel(0, 15), 4.777, 0.01));

        // --- v0.5: progress / speed / ETA display ---
        check("progress start 0",
                TripLogic.progressFraction(5000, 5000, 500) == 0);
        check("progress halfway",
                near(TripLogic.progressFraction(5000, 2750, 500), 0.5, 1e-9));
        check("progress at radius 1",
                TripLogic.progressFraction(5000, 500, 500) == 1);
        check("progress inside radius 1",
                TripLogic.progressFraction(5000, 100, 500) == 1);
        check("progress moved away clamps 0",
                TripLogic.progressFraction(5000, 9000, 500) == 0);
        check("progress unknown -1",
                TripLogic.progressFraction(-1, 1000, 500) == -1
                && TripLogic.progressFraction(5000, -1, 500) == -1);
        check("progress started inside, left again 0",
                TripLogic.progressFraction(300, 900, 500) == 0);
        check("speed unknown dash",
                TripLogic.formatSpeed(-1).equals("--"));
        check("speed 10mps = 36 km/h",
                TripLogic.formatSpeed(10).equals("36 km/h"));
        check("eta dash when slow",
                TripLogic.formatEtaOrDash(5000, 500, 0).equals("--"));
        check("eta at stop",
                TripLogic.formatEtaOrDash(400, 500, 10)
                        .equals("at your stop"));

        // --- v0.5: history estimate ---
        check("saved woke 2x radius",
                TripLogic.estimatedSavedMeters("woke", 500, 450) == 1000);
        check("saved legacy uses wake dist",
                TripLogic.estimatedSavedMeters("woke", -1, 450) == 900);
        check("saved missed zero",
                TripLogic.estimatedSavedMeters("missed", 500, 900) == 0);
        check("saved cancelled zero",
                TripLogic.estimatedSavedMeters("cancelled", 500, 900) == 0);

        // --- v0.5: missed-stop rescue ---
        // Normal approach, alarm inside radius: never triggers.
        TripLogic.MissedStopDetector d1 =
                new TripLogic.MissedStopDetector(500);
        boolean t1 = false;
        for (double d : new double[]{3000, 2000, 1200, 700, 480, 300}) {
            t1 |= d1.onFix(d, 10);
        }
        check("missed: normal approach no trigger", !t1 && d1.wasNear());
        // Passed the stop: near, then beyond radius+200 increasing.
        TripLogic.MissedStopDetector d2 =
                new TripLogic.MissedStopDetector(500);
        boolean t2 = false;
        int triggerAt = -1;
        double[] seq2 = {3000, 1500, 740, 600, 720, 760, 820, 900, 1000};
        for (int i = 0; i < seq2.length; i++) {
            if (d2.onFix(seq2[i], 10)) { t2 = true; triggerAt = i; }
        }
        check("missed: pass-by triggers", t2);
        check("missed: needs 3 increasing beyond fixes",
                triggerAt == 6); // 720, 760, 820 counted; fires on 820
        check("missed: latched, fires once",
                !d2.onFix(1200, 10) && d2.triggered());
        // Never came near: moving away far from stop is not a miss.
        TripLogic.MissedStopDetector d3 =
                new TripLogic.MissedStopDetector(500);
        boolean t3 = false;
        for (double d : new double[]{5000, 4500, 4200, 4800, 5500, 6500}) {
            t3 |= d3.onFix(d, 10);
        }
        check("missed: never near no trigger", !t3 && !d3.wasNear());
        // GPS jitter beyond the stop must not trigger.
        TripLogic.MissedStopDetector d4 =
                new TripLogic.MissedStopDetector(500);
        boolean t4 = false;
        for (double d : new double[]{700, 500, 730, 715, 735, 720, 738, 725}) {
            t4 |= d4.onFix(d, 20);
        }
        check("missed: jitter no trigger", !t4);
        // Poor accuracy fixes are ignored entirely.
        TripLogic.MissedStopDetector d5 =
                new TripLogic.MissedStopDetector(500);
        boolean t5 = false;
        for (double d : new double[]{600, 800, 950, 1100, 1300}) {
            t5 |= d5.onFix(d, 200);
        }
        check("missed: poor accuracy ignored", !t5 && !d5.wasNear());
        check("missed: unknown accuracy ignored",
                !d5.onFix(600, -1) && !d5.wasNear());
        // Coming back toward the stop resets the streak.
        TripLogic.MissedStopDetector d6 =
                new TripLogic.MissedStopDetector(500);
        boolean t6 = false;
        for (double d : new double[]{600, 750, 830, 700, 620, 480}) {
            t6 |= d6.onFix(d, 10);
        }
        check("missed: returning no trigger", !t6);
        // Small radius, fast vehicle jumping over the stop.
        TripLogic.MissedStopDetector d7 =
                new TripLogic.MissedStopDetector(300);
        boolean t7 = false;
        for (double d : new double[]{2000, 440, 520, 610, 720}) {
            t7 |= d7.onFix(d, 15);
        }
        check("missed: jumped over small radius triggers", t7);
        // Beyond radius but not yet radius+200: no trigger.
        TripLogic.MissedStopDetector d8 =
                new TripLogic.MissedStopDetector(500);
        boolean t8 = false;
        for (double d : new double[]{650, 680, 695, 700}) {
            t8 |= d8.onFix(d, 10);
        }
        check("missed: not beyond radius+200 yet", !t8);

        // --- v0.5: auto-start sustained speed ---
        TripLogic.SustainedSpeedDetector sp1 =
                new TripLogic.SustainedSpeedDetector();
        check("auto: fast 0s no", !sp1.onFix(8, 0));
        check("auto: fast 30s no", !sp1.onFix(8, 30_000));
        check("auto: fast 60s triggers", sp1.onFix(8, 60_000));
        check("auto: latched while still fast", !sp1.onFix(8, 90_000));
        check("auto: slow unlatches", !sp1.onFix(0.5, 120_000)
                && !sp1.latched());
        TripLogic.SustainedSpeedDetector sp2 =
                new TripLogic.SustainedSpeedDetector();
        sp2.onFix(8, 0); sp2.onFix(8, 30_000);
        check("auto: stop resets", !sp2.onFix(0, 45_000)
                && !sp2.onFix(8, 75_000) && !sp2.onFix(8, 105_000));
        TripLogic.SustainedSpeedDetector sp3 =
                new TripLogic.SustainedSpeedDetector();
        sp3.onFix(8, 0);
        check("auto: long GPS gap resets", !sp3.onFix(8, 200_000)
                && !sp3.onFix(8, 230_000));
        TripLogic.SustainedSpeedDetector sp4 =
                new TripLogic.SustainedSpeedDetector();
        boolean crawl = false;
        for (int i = 0; i <= 10; i++) {
            crawl |= sp4.onFix(3.0, i * 30_000L); // ~11 km/h crawl
        }
        check("auto: traffic crawl never triggers", !crawl);
        TripLogic.SustainedSpeedDetector sp5 =
                new TripLogic.SustainedSpeedDetector();
        sp5.onFix(8, 0); sp5.onFix(8, 30_000);
        sp5.onFix(3.0, 60_000); // crawl keeps accumulated fast time
        check("auto: crawl pause then fast triggers",
                !sp5.onFix(8, 90_000) && sp5.onFix(8, 120_000));
        check("auto: exactly 15 km/h does not count",
                !new TripLogic.SustainedSpeedDetector()
                        .onFix(15.0 / 3.6, 0));

        // --- v0.6: OSRM road route parsing ---
        String osrm = "{\"code\":\"Ok\",\"routes\":[{\"geometry\":"
                + "{\"coordinates\":[[121.043700,14.676000],"
                + "[121.040000,14.670000],[120.984200,14.599500]],"
                + "\"type\":\"LineString\"},\"legs\":[{\"distance\":"
                + "12345.6,\"duration\":1500.0}],\"duration\":1500.0,"
                + "\"distance\":12345.6}],\"waypoints\":[]}";
        RouteLogic.Route r = RouteLogic.parseOsrm(osrm,
                14.676, 121.0437, 14.5995, 120.9842, 1000);
        check("osrm parses", r != null && r.points() == 3);
        check("osrm lon/lat order not swapped",
                r != null && near(r.lats[0], 14.676, 1e-9)
                && near(r.lons[0], 121.0437, 1e-9)
                && near(r.lats[2], 14.5995, 1e-9));
        check("osrm distance/duration",
                r != null && near(r.distanceM, 12345.6, 0.01)
                && near(r.durationS, 1500.0, 0.01));
        check("osrm NoRoute null", RouteLogic.parseOsrm(
                "{\"code\":\"NoRoute\",\"routes\":[]}",
                14.676, 121.0437, 14.5995, 120.9842, 0) == null);
        check("osrm garbage null",
                RouteLogic.parseOsrm("not json", 0, 0, 1, 1, 0) == null
                && RouteLogic.parseOsrm(null, 0, 0, 1, 1, 0) == null
                && RouteLogic.parseOsrm("", 0, 0, 1, 1, 0) == null);
        check("osrm one point null", RouteLogic.parseOsrm(
                "{\"code\":\"Ok\",\"routes\":[{\"geometry\":"
                + "{\"coordinates\":[[121.0,14.6]]}}]}",
                14.6, 121.0, 14.6, 121.0, 0) == null);
        String url = RouteLogic.urlFor(14.676, 121.0437,
                14.5995, 120.9842);
        check("osrm url lon,lat order",
                url.equals("https://router.project-osrm.org/route/v1/"
                + "driving/121.043700,14.676000;120.984200,14.599500"
                + "?overview=full&geometries=geojson&steps=true"));

        // --- v0.6: route refresh throttle ---
        long t0 = 1_000_000L;
        RouteLogic.Route base = new RouteLogic.Route(
                new double[]{14.676, 14.5995},
                new double[]{121.0437, 120.9842},
                12000, 1500, 14.676, 121.0437, 14.5995, 120.9842, t0);
        check("throttle: first fetch when none",
                RouteLogic.shouldRefresh(null, 0,
                        14.676, 121.0437, 14.5995, 120.9842, t0));
        check("throttle: offline retry waits 30s",
                !RouteLogic.shouldRefresh(null, t0,
                        14.676, 121.0437, 14.5995, 120.9842, t0 + 5000)
                && RouteLogic.shouldRefresh(null, t0,
                        14.676, 121.0437, 14.5995, 120.9842, t0 + 30000));
        check("throttle: stationary no refetch",
                !RouteLogic.shouldRefresh(base, t0,
                        14.676, 121.0437, 14.5995, 120.9842, t0 + 120000));
        // ~200 m north, 11 s after fetch: refresh
        check("throttle: moved 200m refreshes",
                RouteLogic.shouldRefresh(base, t0,
                        14.6778, 121.0437, 14.5995, 120.9842, t0 + 11000));
        // ~200 m but only 5 s since last attempt: wait
        check("throttle: moved but too soon waits",
                !RouteLogic.shouldRefresh(base, t0,
                        14.6778, 121.0437, 14.5995, 120.9842, t0 + 5000));
        // ~55 m after 31 s: slow-move refresh
        check("throttle: small move after 30s refreshes",
                RouteLogic.shouldRefresh(base, t0,
                        14.6765, 121.0437, 14.5995, 120.9842, t0 + 31000));
        check("throttle: small move before 30s waits",
                !RouteLogic.shouldRefresh(base, t0,
                        14.6765, 121.0437, 14.5995, 120.9842, t0 + 20000));
        check("throttle: new destination refreshes",
                RouteLogic.shouldRefresh(base, t0,
                        14.676, 121.0437, 14.6500, 121.0500, t0 + 3000));

        // --- v0.6: cached route usability + cache round-trip ---
        check("cache usable same stop nearby",
                RouteLogic.usableFor(base, 14.677, 121.044,
                        14.5995, 120.9842));
        check("cache not usable other stop",
                !RouteLogic.usableFor(base, 14.676, 121.0437,
                        14.6500, 121.0500));
        check("cache not usable rider far from start",
                !RouteLogic.usableFor(base, 14.700, 121.0437,
                        14.5995, 120.9842));
        RouteLogic.Route back = RouteLogic.decode(RouteLogic.encode(r));
        check("cache round-trip",
                back != null && back.points() == 3
                && near(back.lats[1], 14.67, 1e-6)
                && near(back.distanceM, 12346, 1)
                && near(back.durationS, 1500, 1)
                && back.fetchedAtMs == 1000);
        // --- v0.12: no solid straight line to a cached route ---
        // L-shaped road route; rider joins near the middle, far
        // from where the cached route started.
        RouteLogic.Route ell = new RouteLogic.Route(
                new double[]{14.670, 14.670, 14.680},
                new double[]{121.040, 121.050, 121.050},
                2100, 300, 14.670, 121.040, 14.680, 121.050, t0);
        check("cache usable joining mid-route",
                RouteLogic.usableFor(ell, 14.6702, 121.0450,
                        14.680, 121.050));
        RouteLogic.Route trimmed = RouteLogic.trimmedFor(
                ell, 14.6702, 121.0450);
        check("trimmed route starts at nearest road point",
                trimmed != null && trimmed.points() >= 2
                && Math.abs(trimmed.lats[0] - 14.670) < 0.001
                && Math.abs(trimmed.lons[0] - 121.0450) < 0.001
                && trimmed.distanceM < ell.distanceM);
        check("trimmed route never starts at rider",
                Math.abs(trimmed.lats[0] - 14.6702) > 0.0001);
        check("off-route rider triggers reroute after throttle",
                RouteLogic.shouldRefresh(ell, t0,
                        14.665, 121.045, 14.680, 121.050, t0 + 21000)
                && !RouteLogic.shouldRefresh(ell, t0,
                        14.665, 121.045, 14.680, 121.050, t0 + 5000));
        double[] np = NavLogic.nearestPointOnRoute(
                ell, 14.665, 121.045);
        check("nearest point lies on polyline",
                np[0] > 400 && Math.abs(np[2] - 14.670) < 0.001);
        check("cache decode garbage null",
                RouteLogic.decode("junk") == null
                && RouteLogic.decode("") == null
                && RouteLogic.decode(null) == null);

        // --- v0.7: OSRM steps parsing (real response shape) ---
        String osrmSteps = "{\"code\":\"Ok\",\"routes\":[{\"legs\":"
                + "[{\"steps\":[{\"intersections\":[{\"location\":"
                + "[121.0437,14.676]}],\"geometry\":{\"coordinates\":"
                + "[[121.0437,14.676],[121.0438,14.6761]]},\"maneuver\":"
                + "{\"location\":[121.0437,14.676],\"type\":\"depart\"},"
                + "\"name\":\"Visayas Avenue\",\"duration\":5,"
                + "\"distance\":10.7},{\"maneuver\":{\"location\":"
                + "[121.047,14.6536],\"modifier\":\"right\",\"type\":"
                + "\"turn\"},\"name\":\"Quezon Avenue\",\"duration\":"
                + "41.2,\"distance\":550},{\"maneuver\":{\"location\":"
                + "[120.9842,14.5995],\"type\":\"arrive\"},\"name\":"
                + "\"P. Paterno Street\",\"duration\":0,\"distance\":0}],"
                + "\"duration\":923.8,\"distance\":11987.6}],"
                + "\"weight_name\":\"routability\",\"geometry\":"
                + "{\"coordinates\":[[121.0437,14.676],[121.047,14.6536],"
                + "[120.9842,14.5995]]},\"weight\":923.8,\"duration\":"
                + "923.8,\"distance\":11987.6}],\"waypoints\":[]}";
        RouteLogic.Route rs = RouteLogic.parseOsrm(osrmSteps,
                14.676, 121.0437, 14.5995, 120.9842, 2000);
        check("steps: overview geometry not step geometry",
                rs != null && rs.points() == 3
                && near(rs.lats[1], 14.6536, 1e-9));
        check("steps: route totals not first step distance",
                rs != null && near(rs.distanceM, 11987.6, 0.01)
                && near(rs.durationS, 923.8, 0.01));
        check("steps: parsed 3 maneuvers",
                rs != null && rs.steps.size() == 3);
        check("steps: turn fields",
                rs != null && rs.steps.get(1).type.equals("turn")
                && rs.steps.get(1).modifier.equals("right")
                && rs.steps.get(1).name.equals("Quezon Avenue")
                && near(rs.steps.get(1).lat, 14.6536, 1e-9)
                && near(rs.steps.get(1).distanceM, 550, 0.01));
        check("steps: instruction wording",
                NavLogic.instruction(rs.steps.get(1))
                        .equals("Turn right onto Quezon Avenue")
                && NavLogic.instruction(rs.steps.get(2))
                        .equals("Arrive at your stop")
                && NavLogic.arrowFor(rs.steps.get(1))
                        == NavLogic.Arrow.RIGHT);
        RouteLogic.Route rsBack =
                RouteLogic.decode(RouteLogic.encode(rs));
        check("steps: survive cache round-trip",
                rsBack != null && rsBack.steps.size() == 3
                && rsBack.steps.get(1).name.equals("Quezon Avenue"));
        check("route cache key per destination",
                RouteLogic.cacheKeyFor(14.5995, 120.9842)
                        .equals("route_14600_120984")
                && !RouteLogic.cacheKeyFor(14.676, 121.0437)
                        .equals(RouteLogic.cacheKeyFor(14.5995, 120.9842)));

        // --- v0.7: navigation progression ---
        // Straight north route: 3 points, turn at middle, arrive end.
        RouteLogic.Route nav = new RouteLogic.Route(
                new double[]{14.600, 14.610, 14.620},
                new double[]{121.000, 121.000, 121.000},
                2224, 300, 14.600, 121.000, 14.620, 121.000, 0,
                java.util.Arrays.asList(
                        new RouteLogic.Step("depart", "", "Start St",
                                1112, 150, 14.600, 121.000, 0),
                        new RouteLogic.Step("turn", "left", "Middle St",
                                1112, 150, 14.610, 121.000, 0),
                        new RouteLogic.Step("arrive", "", "End St",
                                0, 0, 14.620, 121.000, 0)));
        NavLogic.NavState n1 = NavLogic.navigate(nav, 14.601, 121.000, -1);
        check("nav: next is the turn ahead",
                n1.stepIndex == 1 && n1.distanceToTurnM > 900
                && n1.distanceToTurnM < 1100 && n1.offRouteM < 5);
        NavLogic.NavState n2 = NavLogic.navigate(nav, 14.6095, 121.000, 1);
        check("nav: distance to turn shrinks",
                n2.stepIndex == 1 && n2.distanceToTurnM < 80);
        NavLogic.NavState n3 = NavLogic.navigate(nav, 14.611, 121.000, 1);
        check("nav: advances past turn to arrive",
                n3.stepIndex == 2 && !n3.arrived);
        NavLogic.NavState n3b =
                NavLogic.navigate(nav, 14.6105, 121.000, 2);
        check("nav: monotonic, no flip back on jitter",
                n3b.stepIndex == 2);
        NavLogic.NavState n4 = NavLogic.navigate(nav, 14.6199, 121.000, 2);
        check("nav: arrived at end", n4.arrived && n4.stepIndex == 2);
        NavLogic.NavState n5 = NavLogic.navigate(nav, 14.605, 121.002, 1);
        check("nav: off-route distance ~215m east",
                n5.offRouteM > 180 && n5.offRouteM < 250);

        // --- v0.7: off-route detector + announcer ---
        NavLogic.OffRouteDetector od = new NavLogic.OffRouteDetector();
        check("offroute: 2 fixes no reroute",
                !od.onFix(120) && !od.onFix(120));
        check("offroute: 3rd fix triggers once",
                od.onFix(120) && !od.onFix(120));
        check("offroute: back on route re-arms",
                !od.onFix(10) && !od.onFix(120) && !od.onFix(120)
                && od.onFix(120));
        NavLogic.Announcer an = new NavLogic.Announcer();
        check("voice: quiet far away", an.onNav(1, 800) == 0);
        check("voice: far announce at 300", an.onNav(1, 290) == 1);
        check("voice: far only once", an.onNav(1, 200) == 0);
        check("voice: near announce at 50", an.onNav(1, 45) == 2);
        check("voice: near only once", an.onNav(1, 20) == 0);
        check("voice: next step re-arms", an.onNav(2, 250) == 1);
        check("voice: first seen near skips far",
                new NavLogic.Announcer().onNav(3, 40) == 2);
        check("voice: spoken wording",
                NavLogic.spoken(rs.steps.get(1), 1, 300)
                        .contains("300 meters")
                && NavLogic.spoken(rs.steps.get(1), 1, 300)
                        .contains("turn right onto Quezon Avenue"));

        // --- v0.7: offline tile coverage ---
        List<int[]> qcTiles = OfflineTiles.tilesFor(14.676, 121.0437);
        check("offline: QC tile count sane (150-400)",
                qcTiles.size() > 150 && qcTiles.size() < 400);
        Set<String> qcKeys = new HashSet<>();
        boolean zoomsOk = true, rangeOk = true;
        boolean[] zoomSeen = new boolean[18];
        for (int[] t : qcTiles) {
            qcKeys.add(OfflineTiles.tileKey(t[0], t[1], t[2]));
            if (t[0] < 13 || t[0] > 17) zoomsOk = false;
            zoomSeen[t[0]] = true;
            int max = 1 << t[0];
            if (t[1] < 0 || t[1] >= max || t[2] < 0 || t[2] >= max) {
                rangeOk = false;
            }
        }
        check("offline: zooms 13-17 all present, in range",
                zoomsOk && rangeOk && zoomSeen[13] && zoomSeen[17]);
        check("offline: no duplicate tiles",
                qcKeys.size() == qcTiles.size());
        int cx17 = (int) Math.floor(Geo.lonToTileX(121.0437, 17));
        int cy17 = (int) Math.floor(Geo.latToTileY(14.676, 17));
        check("offline: center tile included at z17",
                qcKeys.contains(OfflineTiles.tileKey(17, cx17, cy17)));
        check("offline: high latitude capped",
                OfflineTiles.tilesFor(70, 20).size()
                        <= OfflineTiles.MAX_TILES);
        check("offline: estimate + format",
                OfflineTiles.estimateBytes(232) == 232 * 20000L
                && OfflineTiles.formatBytes(4_400_000).contains("MB")
                && OfflineTiles.formatBytes(500).equals("500 B"));
        Set<String> mine = new HashSet<>(
                java.util.Arrays.asList("a", "b", "c"));
        Set<String> other = new HashSet<>(
                java.util.Arrays.asList("b", "d"));
        check("offline: delete keeps shared tiles",
                OfflineTiles.deletableKeys(mine,
                        java.util.Collections.singletonList(other))
                        .equals(new HashSet<>(
                                java.util.Arrays.asList("a", "c"))));

        // --- v0.8: Philippine region packs ---
        check("regions: 17 regions incl NCR + BARMM",
                Regions.ALL.length == 17
                && Regions.byCode("NCR") != null
                && Regions.byCode("BARMM") != null
                && Regions.byCode("R4A") != null);
        boolean capsOk = true, bboxOk = true, dupOk = true;
        for (Regions.Region rg : Regions.ALL) {
            java.util.List<int[]> t = Regions.tilesFor(rg);
            if (t.size() > Regions.MAX_REGION_TILES || t.isEmpty())
                capsOk = false;
            if (!(rg.west < rg.east && rg.south < rg.north
                    && rg.west >= 116 && rg.east <= 127
                    && rg.south >= 4 && rg.north <= 19)) bboxOk = false;
            if (Regions.keysFor(rg).size() != t.size()) dupOk = false;
            System.out.println("region " + rg.code + ": " + t.size()
                    + " tiles, zooms " + Regions.MIN_ZOOM + "-"
                    + rg.maxZoom + ", est "
                    + OfflineTiles.formatBytes(
                            OfflineTiles.estimateBytes(t.size())));
        }
        check("regions: every pack under hard cap", capsOk);
        check("regions: bboxes sane PH bounds", bboxOk);
        check("regions: no duplicate tiles", dupOk);
        check("regions: NCR deepest zoom, widest shallowest",
                Regions.byCode("NCR").maxZoom == 17
                && Regions.byCode("R4B").maxZoom == 13
                && Regions.byCode("BARMM").maxZoom == 13);
        int qcX = (int) Math.floor(Geo.lonToTileX(121.0437, 14));
        int qcY = (int) Math.floor(Geo.latToTileY(14.676, 14));
        check("regions: QC inside NCR pack",
                Regions.keysFor(Regions.byCode("NCR")).contains(
                        OfflineTiles.tileKey(14, qcX, qcY)));


        // --- v0.8: user-chosen GPS interval ---
        check("gps interval: auto = adaptive",
                Geo.effectivePollMs(0, 5000, 500, -1)
                == Geo.pollIntervalMs(5000, 500, -1));
        check("gps interval: fixed 5s far away",
                Geo.effectivePollMs(5, 5000, 500, -1) == 5000);
        check("gps interval: fixed 30s far away",
                Geo.effectivePollMs(30, 20000, 500, -1) == 30000);
        check("gps interval: safety floor near stop",
                Geo.effectivePollMs(30, 600, 500, -1) <= 3000);
        check("gps interval: 1s stays 1s near stop",
                Geo.effectivePollMs(1, 600, 500, -1) == 1000);


        // --- v0.14: PiP fit + heading-up navigation ---
        // Carl's PiP screenshot: 1.1 km to School in a small
        // floating window must frame street level, not zoom 3.
        double[] pip = Geo.fitCamera(14.6760, 121.0437,
                14.6860, 121.0437, true, true, 500,
                480, 300, 14 * 2.75, 52 * 2.75, 16 * 2.75, true);
        check("pip fit: 1.1km in small window zooms street level",
                pip[0] >= 14 && pip[0] <= 17.5);
        check("pip fit: center between rider and stop",
                pip[1] > 14.676 && pip[1] < 14.686);
        // Even absurd padding can never force a region view.
        double[] pipPad = Geo.fitCamera(14.6760, 121.0437,
                14.6860, 121.0437, true, true, 500,
                480, 300, 44 * 2.75, 118 * 2.75, 44 * 2.75, true);
        check("pip fit: oversized pads capped, no zoom-3 fallback",
                pipPad[0] >= 12.5);
        // Far stop in PiP: center rider at street level.
        double[] pipFar = Geo.fitCamera(14.6760, 121.0437,
                14.7760, 121.0437, true, true, 500,
                480, 300, 40, 140, 44, true);
        check("pip fit: far stop centers rider z16",
                pipFar[0] == 16.0 && pipFar[1] == 14.6760);
        // Full-screen north-up still frames both points.
        double[] full = Geo.fitCamera(14.6760, 121.0437,
                14.7760, 121.0437, true, true, 500,
                1080, 2200, 120, 320, 120, false);
        check("full fit: 11km framed, zoom sane",
                full[0] > 10 && full[0] < 15);
        check("bearing: north/east/south/west",
                Math.abs(Geo.bearingDegrees(14.6, 121.0, 14.7, 121.0)) < 1
                && Math.abs(Geo.bearingDegrees(14.6, 121.0, 14.6, 121.1) - 90) < 1
                && Math.abs(Geo.bearingDegrees(14.7, 121.0, 14.6, 121.0) - 180) < 1
                && Math.abs(Geo.bearingDegrees(14.6, 121.1, 14.6, 121.0) - 270) < 1);
        check("angle lerp: wraps shortest way 350->10",
                Geo.lerpAngle(350, 10, 5) == 355
                && Geo.lerpAngle(355, 10, 20) == 10
                && Geo.lerpAngle(10, 350, 5) == 5);
        check("nav target: moving uses bearing, unknown is north",
                Geo.navTargetBearing(123, 8, 0) == 123
                && Geo.navTargetBearing(Double.NaN, 8, 0) == 0);
        check("nav target: stopped holds heading (no north fallback)",
                Geo.navTargetBearing(123, 0, 5_000) == 123
                && Geo.navTargetBearing(123, 0, 600_000) == 123);
        check("nav zoom: slow closer than fast, turn zooms in",
                Geo.navZoom(1, -1, 5000) > Geo.navZoom(20, -1, 5000)
                && Geo.navZoom(10, 80, 5000) > Geo.navZoom(10, 900, 5000)
                && Geo.navZoom(20, -1, 200) >= 16.8
                && Geo.navZoom(30, -1, 9000) >= 14.8);

        // --- v0.15: nav UI helpers ---
        check("eta label: minutes/hours/unknown",
                NavLogic.etaMinutesLabel(12 * 60).equals("12 min")
                && NavLogic.etaMinutesLabel(65 * 60).equals("1 h 5 min")
                && NavLogic.etaMinutesLabel(-1).equals("--")
                && NavLogic.etaMinutesLabel(20).equals("1 min"));
        java.util.List<RouteLogic.Step> navSteps = java.util.Arrays.asList(
                new RouteLogic.Step("depart", "", "Quezon Avenue", 500, 60, 14.6, 121.0, 0),
                new RouteLogic.Step("turn", "left", "Espana Boulevard", 800, 90, 14.61, 121.0, 0),
                new RouteLogic.Step("arrive", "", "", 0, 0, 14.62, 121.0, 0));
        check("current road: entered step, then index",
                NavLogic.currentRoad(navSteps, 1).equals("Quezon Avenue")
                && NavLogic.currentRoad(navSteps, 2).equals("Espana Boulevard")
                && NavLogic.thenIndex(navSteps, 1) == 2
                && NavLogic.thenIndex(navSteps, 2) == -1);

        // --- v0.16: tilt + banner ---
        double[] near = Geo.tiltProject(100, -100, 800, 1);
        double[] farT = Geo.tiltProject(100, -800, 800, 1);
        double[] flat = Geo.tiltProject(100, -800, 800, 0);
        check("tilt: far field compresses toward horizon",
                Math.abs(farT[1]) < 800 && Math.abs(farT[0]) < 100
                && Math.abs(near[1]) < 100
                && flat[0] == 100 && flat[1] == -800);
        check("tilt: ahead coverage grows, horizon above screen",
                Geo.tiltAheadPx(512, 800, 1) > 512
                && Geo.tiltAheadPx(512, 800, 0) == 512
                && Geo.tiltFocal(800) / Math.tan(
                        Math.toRadians(Geo.TILT_DEG)) > 512);
        NavLogic.NavState bs = new NavLogic.NavState();
        bs.stepIndex = 0; bs.distanceToTurnM = 0;
        check("banner: depart headlines next maneuver + distance",
                NavLogic.bannerStepIndex(navSteps, 0) == 1
                && NavLogic.bannerDistanceM(navSteps, bs) == 500
                && NavLogic.bannerDistanceLabel(500, false)
                        .equals("500 m")
                && NavLogic.bannerDistanceLabel(20, false)
                        .equals("20 m")
                && NavLogic.bannerDistanceLabel(5, false)
                        .equals("Now")
                && NavLogic.bannerDistanceLabel(5, true)
                        .equals("Arriving"));

        // --- v0.20 audit: GPS cannot jump over the stop ---
        check("audit: fixed 30s capped on fast approach",
                Geo.effectivePollMs(30, 900, 100, 25) < 30000
                && Geo.effectivePollMs(30, 900, 100, 25) >= 1500);
        check("audit: fixed 30s capped, speed unknown",
                Geo.effectivePollMs(30, 900, 100, -1, 22) < 30000);
        check("audit: fixed 30s still honored far away",
                Geo.effectivePollMs(30, 20000, 500, 10) == 30000);
        check("audit: min-distance capped by remaining",
                Geo.minDistanceM(1600, 500, 10) <= 550f
                && Geo.minDistanceM(20000, 500, 10) == 100f);
        // Segment arming: both endpoints 800 m out, path crosses stop
        double seg = TripLogic.segmentClosestM(
                14.6760, 121.0360, 14.6760, 121.0514,
                14.6760, 121.0437);
        check("audit: segment closest crosses stop", seg < 30);
        TripLogic.MissedStopDetector dJump =
                new TripLogic.MissedStopDetector(100);
        boolean tj = false;
        tj |= dJump.onFix(800, 10, 800);
        tj |= dJump.onFix(800, 10, seg);
        check("audit: jumped-over segment arms detector",
                dJump.wasNear() && !tj);
        tj |= dJump.onFix(400, 10, 400);
        tj |= dJump.onFix(500, 10, 500);
        tj |= dJump.onFix(650, 10, 650);
        check("audit: jumped-over then away triggers", tj);
        // Alarm trust gate
        check("audit: fresh accurate fix fires",
                TripLogic.alarmTrusted(300, 500, 20, 1000));
        check("audit: stale fix never fires",
                !TripLogic.alarmTrusted(300, 500, 20, 120000));
        check("audit: coarse fix at small radius held",
                !TripLogic.alarmTrusted(90, 100, 400, 1000));
        check("audit: certain-inside coarse fix fires",
                TripLogic.alarmTrusted(100, 500, 300, 1000));
        check("audit: outside radius never fires",
                !TripLogic.alarmTrusted(600, 500, 10, 1000));
        check("audit: early warning stale held",
                !TripLogic.earlyTrusted(800, 500, 20, 99999)
                && TripLogic.earlyTrusted(800, 500, 20, 1000));
        // Speed-based ETA
        TripLogic.SpeedEta se = new TripLogic.SpeedEta();
        se.onFix(5000, 10, 1000);
        double closing = se.onFix(4900, 10, 11000);
        check("eta: closing speed tracked",
                closing > 8 && closing < 12);
        TripLogic.SpeedEta seStop = new TripLogic.SpeedEta();
        seStop.onFix(5000, 0, 1000);
        double stopped = seStop.onFix(5000, 0, 31000);
        check("eta: stopped means no fake ETA",
                TripLogic.etaRangeLabel(5000, 500, stopped, 0)
                        .equals("--"));
        check("eta: jeep range honest",
                TripLogic.etaRangeLabel(6500, 500, 10,
                        TripLogic.RIDE_JEEPNEY)
                        .contains("stops not counted"));
        check("eta: general single number",
                !TripLogic.etaRangeLabel(6500, 500, 10,
                        TripLogic.RIDE_GENERAL).contains("to"));
        check("ride modes: bus slower cap than general, jeep slowest",
                TripLogic.rideModeMaxMps(1)
                        < TripLogic.rideModeMaxMps(2)
                && TripLogic.rideModeMaxMps(2)
                        < TripLogic.rideModeMaxMps(0));
        // Weather parse + labels
        WeatherLogic.Weather wx = WeatherLogic.parse(
                "{\"current\":{\"temperature_2m\":31.4,"
                + "\"weather_code\":61,\"wind_speed_10m\":12.0}}",
                1000);
        check("weather: open-meteo parse",
                wx != null && wx.code == 61
                && wx.label().contains("Light rain")
                && wx.label().contains("31"));
        check("weather: garbage null",
                WeatherLogic.parse("nope", 0) == null
                && WeatherLogic.parse("{}", 0) == null);
        check("weather: url coords",
                WeatherLogic.urlFor(14.676, 121.0437)
                        .contains("latitude=14.6760"));
        check("weather: age label",
                WeatherLogic.ageLabel(0, 5 * 60000).contains("5 min"));
        // Crash report
        check("crash report format",
                TripLogic.crashReport("0.20", "Phone", "now", "stack")
                        .contains("Version: 0.20"));

        // GuideLogic: one clear next action, never a dead end
        check("guide: no places -> add first",
                GuideLogic.nextAction(false, 0, false)
                        == GuideLogic.ADD_FIRST_PLACE);
        check("guide: last place -> one-tap start",
                GuideLogic.nextAction(false, 2, true)
                        == GuideLogic.START_LAST_PLACE);
        check("guide: running trip -> view it",
                GuideLogic.nextAction(true, 2, true)
                        == GuideLogic.VIEW_TRIP);
        check("guide: places, no last -> choose",
                GuideLogic.nextAction(false, 2, false)
                        == GuideLogic.CHOOSE_PLACE);
        check("guide: labels",
                GuideLogic.nextLabel(GuideLogic.ADD_FIRST_PLACE, null)
                        .equals("Add your first place")
                && GuideLogic.nextLabel(
                        GuideLogic.START_LAST_PLACE, "School")
                        .equals("Start trip to School")
                && GuideLogic.nextLabel(GuideLogic.VIEW_TRIP, "Home")
                        .equals("View trip to Home"));
        check("guide: offline line exact",
                GuideLogic.OFFLINE_LINE.contains(
                        "Works offline")
                && GuideLogic.GUIDE_TEXT.contains(
                        GuideLogic.OFFLINE_LINE)
                && GuideLogic.HELP_OFFLINE.contains(
                        GuideLogic.OFFLINE_LINE));
        check("guide: alarm vibration hint in guide + help",
                GuideLogic.GUIDE_TEXT.contains("Alarm vibration")
                && GuideLogic.HELP_VIBRATION.contains(
                        "Alarm vibration")
                && GuideLogic.HELP_VIBRATION.contains(
                        "Test vibration"));
        check("guide: help topics present",
                GuideLogic.HELP_ALARM.contains("wake screen")
                && GuideLogic.HELP_PERMISSIONS.contains("Location")
                && GuideLogic.HELP_PERMISSIONS.contains(
                        "Unrestricted battery"));
        // Friendly formatting
        check("friendly: bytes",
                Friendly.formatBytes(512).equals("512 B")
                && Friendly.formatBytes(1536).equals("1.5 KB")
                && Friendly.formatBytes(-5).equals("0 B"));
        check("friendly: when today",
                Friendly.formatWhen(System.currentTimeMillis())
                        .startsWith("Today"));

        // BackLogic (v0.25): Back stays inside Wake.
        check("back: full-screen map/dialog closes first",
                BackLogic.decide(true, 1, 1000, 0)
                        == BackLogic.Action.DISMISS_OVERLAY);
        check("back: Trip tab returns to Places",
                BackLogic.decide(false, 1, 1000, 0)
                        == BackLogic.Action.BACK_TO_HOME_TAB);
        check("back: History tab returns to Places",
                BackLogic.decide(false, 2, 1000, 0)
                        == BackLogic.Action.BACK_TO_HOME_TAB);
        check("back: Settings tab returns to Places",
                BackLogic.decide(false, 3, 1000, 0)
                        == BackLogic.Action.BACK_TO_HOME_TAB);
        check("back: first press on Places only asks",
                BackLogic.decide(false, 0, 1000, 0)
                        == BackLogic.Action.CONFIRM_EXIT);
        check("back: second press inside window exits",
                BackLogic.decide(false, 0, 2500, 1000)
                        == BackLogic.Action.EXIT);
        check("back: stale first press does not exit",
                BackLogic.decide(false, 0, 3001, 1000)
                        == BackLogic.Action.CONFIRM_EXIT);
        check("back: non-home tab wins over pending exit press",
                BackLogic.decide(false, 1, 1500, 1000)
                        == BackLogic.Action.BACK_TO_HOME_TAB);

        System.out.println("\n" + passed + " passed, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }
}
