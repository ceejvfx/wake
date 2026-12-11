package com.cjd.ziijhaywake;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** Places, trip history and settings, persisted locally. */
public final class Store {

    public static final class Place {
        public long id;
        public String name;
        public double lat, lon, radiusM;
        public Place(long id, String name, double lat, double lon,
                     double radiusM) {
            this.id = id; this.name = name; this.lat = lat;
            this.lon = lon; this.radiusM = radiusM;
        }
    }

    public static final class TripRecord {
        public String placeName;
        public long startedAt, wokeAt;
        public double wokeDistanceM;
        public boolean completed;
        /** "woke", "cancelled" or "missed" (passed the stop). */
        public String type = "cancelled";
        public double startDistanceM = -1;
        public double radiusM = -1;
    }

    /** Wake alert type chosen in Settings. */
    public static final int ALERT_VIBRATION = 0;
    public static final int ALERT_SOUND = 1;
    public static final int ALERT_BOTH = 2;

    private final SharedPreferences prefs;

    public Store(Context ctx) {
        prefs = ctx.getSharedPreferences("wake", Context.MODE_PRIVATE);
    }

    public SharedPreferences prefs() { return prefs; }

    // --- places ---

    public List<Place> places() {
        List<Place> out = new ArrayList<>();
        try {
            JSONArray arr = new JSONArray(prefs.getString("places", "[]"));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                out.add(new Place(o.getLong("id"), o.getString("name"),
                        o.getDouble("lat"), o.getDouble("lon"),
                        o.getDouble("radius")));
            }
        } catch (Exception ignored) {}
        return out;
    }

    public void savePlaces(List<Place> places) {
        JSONArray arr = new JSONArray();
        try {
            for (Place p : places) {
                JSONObject o = new JSONObject();
                o.put("id", p.id); o.put("name", p.name);
                o.put("lat", p.lat); o.put("lon", p.lon);
                o.put("radius", p.radiusM);
                arr.put(o);
            }
        } catch (Exception ignored) {}
        prefs.edit().putString("places", arr.toString()).apply();
    }

    public Place placeById(long id) {
        for (Place p : places()) if (p.id == id) return p;
        return null;
    }

    // --- history ---

    public List<TripRecord> history() {
        List<TripRecord> out = new ArrayList<>();
        try {
            JSONArray arr = new JSONArray(prefs.getString("history", "[]"));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                TripRecord r = new TripRecord();
                r.placeName = o.optString("place");
                r.startedAt = o.optLong("started");
                r.wokeAt = o.optLong("woke");
                r.wokeDistanceM = o.optDouble("dist", -1);
                r.completed = o.optBoolean("done");
                r.type = o.optString("type",
                        r.completed ? "woke" : "cancelled");
                r.startDistanceM = o.optDouble("startDist", -1);
                r.radiusM = o.optDouble("radius", -1);
                out.add(r);
            }
        } catch (Exception ignored) {}
        return out;
    }

    public void addHistory(TripRecord r) {
        List<TripRecord> list = history();
        list.add(0, r);
        while (list.size() > 100) list.remove(list.size() - 1);
        JSONArray arr = new JSONArray();
        try {
            for (TripRecord t : list) {
                JSONObject o = new JSONObject();
                o.put("place", t.placeName);
                o.put("started", t.startedAt);
                o.put("woke", t.wokeAt);
                o.put("dist", t.wokeDistanceM);
                o.put("done", t.completed);
                o.put("type", t.type);
                o.put("startDist", t.startDistanceM);
                o.put("radius", t.radiusM);
                arr.put(o);
            }
        } catch (Exception ignored) {}
        prefs.edit().putString("history", arr.toString()).apply();
    }

    public void clearHistory() {
        prefs.edit().remove("history").apply();
    }

    // --- settings ---

    public int alertType() {
        return prefs.getInt("alertType", ALERT_BOTH);
    }
    public void setAlertType(int t) {
        prefs.edit().putInt("alertType", t).apply();
    }
    public boolean vibrateEnabled() { return alertType() != ALERT_SOUND; }
    public boolean soundEnabled() { return alertType() != ALERT_VIBRATION; }

    public double defaultRadius() {
        return prefs.getFloat("defaultRadius", 500f);
    }
    public void setDefaultRadius(double m) {
        prefs.edit().putFloat("defaultRadius", (float) m).apply();
    }

    public boolean earlyWarning() {
        return prefs.getBoolean("earlyWarning", true);
    }
    public void setEarlyWarning(boolean b) {
        prefs.edit().putBoolean("earlyWarning", b).apply();
    }

    /** 0 = Bright chime, 1 = Soft chime. */
    public int toneChoice() { return prefs.getInt("tone", 0); }
    public void setToneChoice(int t) {
        prefs.edit().putInt("tone", t).apply();
    }

    public int volumePercent() { return prefs.getInt("volume", 80); }
    public void setVolumePercent(int v) {
        prefs.edit().putInt("volume", Math.max(10, Math.min(100, v))).apply();
    }

    /** 0 = Automatic, 1 = Light, 2 = Dark. */
    public int themeMode() { return prefs.getInt("theme", 0); }
    public void setThemeMode(int m) {
        prefs.edit().putInt("theme", m).apply();
    }

    /** Custom wake sound picked via SAF; empty = built-in chime. */
    public String customSoundUri() {
        return prefs.getString("customSoundUri", "");
    }
    public String customSoundName() {
        return prefs.getString("customSoundName", "");
    }
    public void setCustomSound(String uri, String name) {
        prefs.edit().putString("customSoundUri", uri)
                .putString("customSoundName", name).apply();
    }
    public void clearCustomSound() {
        prefs.edit().remove("customSoundUri")
                .remove("customSoundName").apply();
    }

    /** Opt-in auto-start watch; default OFF (uses extra battery). */
    public boolean autoStartWatch() {
        return prefs.getBoolean("autoStartWatch", false);
    }
    public void setAutoStartWatch(boolean b) {
        prefs.edit().putBoolean("autoStartWatch", b).apply();
    }

    /** Last place a trip ran to; auto-start and the tile use it. */
    public long lastPlaceId() { return prefs.getLong("lastPlaceId", -1); }
    public void setLastPlaceId(long id) {
        prefs.edit().putLong("lastPlaceId", id).apply();
    }
    public Place lastPlace() {
        Place p = placeById(lastPlaceId());
        if (p != null) return p;
        List<Place> all = places();
        return all.isEmpty() ? null : all.get(0);
    }

    /** Turn-by-turn voice guidance; default OFF. */
    public boolean voiceGuidance() {
        return prefs.getBoolean("voiceGuidance", false);
    }
    public void setVoiceGuidance(boolean b) {
        prefs.edit().putBoolean("voiceGuidance", b).apply();
    }

    /** Navigation (heading-up) map view; default on. */
    public boolean navigationView() {
        return prefs.getBoolean("navigationView", true);
    }
    public void setNavigationView(boolean b) {
        prefs.edit().putBoolean("navigationView", b).apply();
    }

    /** Tilted pseudo-3D navigation view; default on. Off =
     *  flat heading-up map. */
    public boolean tiltView() {
        return prefs.getBoolean("tiltView", true);
    }
    public void setTiltView(boolean b) {
        prefs.edit().putBoolean("tiltView", b).apply();
    }

    /** GPS update interval seconds; 0 = Auto (adaptive). */
    public int gpsIntervalSec() {
        return prefs.getInt("gpsIntervalSec", 0);
    }
    public void setGpsIntervalSec(int sec) {
        prefs.edit().putInt("gpsIntervalSec", sec).apply();
    }

    public boolean onboarded() { return prefs.getBoolean("onboarded", false); }
    public void setOnboarded() {
        prefs.edit().putBoolean("onboarded", true).apply();
    }

    // --- appearance / feel ---

    /** Accent theme: 0 Violet, 1 Blue, 2 Teal, 3 Orange, 4 Pink. */
    public int accentTheme() { return prefs.getInt("accent", 0); }
    public void setAccentTheme(int a) {
        prefs.edit().putInt("accent", Math.max(0, Math.min(4, a))).apply();
    }

    /** Gentle haptic taps on buttons/tabs; default on. */
    public boolean haptics() { return prefs.getBoolean("haptics", true); }
    public void setHaptics(boolean b) {
        prefs.edit().putBoolean("haptics", b).apply();
    }

    /** Page/button animations; default on, system setting wins. */
    public boolean animations() {
        return prefs.getBoolean("animations", true);
    }
    public void setAnimations(boolean b) {
        prefs.edit().putBoolean("animations", b).apply();
    }

    /** Ride mode: 0 General, 1 Jeepney, 2 Bus (TripLogic). */
    public int rideMode() { return prefs.getInt("rideMode", 0); }
    public void setRideMode(int m) {
        prefs.edit().putInt("rideMode", Math.max(0, Math.min(2, m))).apply();
    }

    // --- what's new / crash report ---

    public long lastSeenVersionCode() {
        return prefs.getLong("lastSeenVersion", 0);
    }
    public void setLastSeenVersionCode(long c) {
        prefs.edit().putLong("lastSeenVersion", c).apply();
    }

    public void saveCrashReport(String report) {
        prefs.edit().putString("lastCrash", report)
                .putBoolean("crashUnseen", true).apply();
    }
    public String lastCrashReport() {
        return prefs.getString("lastCrash", "");
    }
    public boolean crashUnseen() {
        return prefs.getBoolean("crashUnseen", false);
    }
    public void markCrashSeen() {
        prefs.edit().putBoolean("crashUnseen", false).apply();
    }

    // --- weather cache (online-only, cache-first display) ---

    public void saveWeather(WeatherLogic.Weather w) {
        prefs.edit()
                .putFloat("wxTemp", (float) w.tempC)
                .putFloat("wxWind", (float) w.windKmh)
                .putInt("wxCode", w.code)
                .putLong("wxAt", w.fetchedAtMs)
                .putString("wxPlace", w.placeName)
                .apply();
    }
    public WeatherLogic.Weather cachedWeather() {
        long at = prefs.getLong("wxAt", 0);
        if (at <= 0) return null;
        WeatherLogic.Weather w = new WeatherLogic.Weather();
        w.tempC = prefs.getFloat("wxTemp", Float.NaN);
        w.windKmh = prefs.getFloat("wxWind", Float.NaN);
        w.code = prefs.getInt("wxCode", -1);
        w.fetchedAtMs = at;
        w.placeName = prefs.getString("wxPlace", "");
        return w;
    }

    // --- saved routes ---

    /** A road route the user saved, geometry included so it
     *  works fully offline. */
    public static final class SavedRoute {
        public long id;
        public String name = "";
        public long placeId = -1;
        public String placeName = "";
        public double destLat, destLon;
        public double distanceM;
        public long savedAt;
        public String encodedRoute = "";
    }

    public List<SavedRoute> savedRoutes() {
        List<SavedRoute> out = new ArrayList<>();
        try {
            JSONArray arr = new JSONArray(
                    prefs.getString("savedRoutes", "[]"));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                SavedRoute r = new SavedRoute();
                r.id = o.optLong("id");
                r.name = o.optString("name");
                r.placeId = o.optLong("placeId", -1);
                r.placeName = o.optString("placeName");
                r.destLat = o.optDouble("destLat");
                r.destLon = o.optDouble("destLon");
                r.distanceM = o.optDouble("distanceM", -1);
                r.savedAt = o.optLong("savedAt");
                r.encodedRoute = o.optString("route");
                out.add(r);
            }
        } catch (Exception ignored) {}
        return out;
    }

    public void addSavedRoute(SavedRoute r) {
        List<SavedRoute> list = savedRoutes();
        list.removeIf(x -> x.placeId == r.placeId
                && x.name.equals(r.name));
        list.add(0, r);
        while (list.size() > 20) list.remove(list.size() - 1);
        writeSavedRoutes(list);
    }

    public void deleteSavedRoute(long id) {
        List<SavedRoute> list = savedRoutes();
        list.removeIf(x -> x.id == id);
        writeSavedRoutes(list);
    }

    private void writeSavedRoutes(List<SavedRoute> list) {
        JSONArray arr = new JSONArray();
        try {
            for (SavedRoute r : list) {
                JSONObject o = new JSONObject();
                o.put("id", r.id); o.put("name", r.name);
                o.put("placeId", r.placeId);
                o.put("placeName", r.placeName);
                o.put("destLat", r.destLat); o.put("destLon", r.destLon);
                o.put("distanceM", r.distanceM);
                o.put("savedAt", r.savedAt);
                o.put("route", r.encodedRoute);
                arr.put(o);
            }
        } catch (Exception ignored) {}
        prefs.edit().putString("savedRoutes", arr.toString()).apply();
    }

    // --- active trip (survives process death / reboot) ---

    public void saveActiveTrip(long placeId, long startedAt) {
        prefs.edit().putLong("tripPlaceId", placeId)
                .putLong("tripStartedAt", startedAt).apply();
    }
    public long activeTripPlaceId() {
        return prefs.getLong("tripPlaceId", -1);
    }
    public long activeTripStartedAt() {
        return prefs.getLong("tripStartedAt", 0);
    }
    public void clearActiveTrip() {
        prefs.edit().remove("tripPlaceId").remove("tripStartedAt")
                .remove("tripStartDist").apply();
    }
    public void saveTripStartDistance(double m) {
        prefs.edit().putFloat("tripStartDist", (float) m).apply();
    }
    public double tripStartDistance() {
        return prefs.getFloat("tripStartDist", -1f);
    }
}
