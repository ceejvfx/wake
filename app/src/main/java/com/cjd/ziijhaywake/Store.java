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
