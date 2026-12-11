package com.cjd.ziijhaywake;

import java.util.Locale;
import java.util.Map;

/**
 * Pure Open-Meteo weather parsing. Weather is online-only and
 * optional: the trip itself never needs it, the last result is
 * cached on the phone and labelled with its age, and nothing is
 * fetched until the user taps. No API key, no account.
 */
public final class WeatherLogic {

    private WeatherLogic() {}

    public static final class Weather {
        public double tempC = Double.NaN;
        public double windKmh = Double.NaN;
        public int code = -1;
        public long fetchedAtMs;
        public String placeName = "";

        public String label() {
            StringBuilder sb = new StringBuilder();
            sb.append(codeLabel(code));
            if (!Double.isNaN(tempC)) {
                sb.append(" · ").append(String.format(Locale.US,
                        "%.0f°C", tempC));
            }
            if (!Double.isNaN(windKmh)) {
                sb.append(" · wind ").append(String.format(Locale.US,
                        "%.0f km/h", windKmh));
            }
            return sb.toString();
        }
    }

    public static String urlFor(double lat, double lon) {
        return String.format(Locale.US,
                "https://api.open-meteo.com/v1/forecast"
                + "?latitude=%.4f&longitude=%.4f"
                + "&current=temperature_2m,weather_code,wind_speed_10m"
                + "&timezone=auto", lat, lon);
    }

    /** Parse an Open-Meteo current-weather response, or null. */
    public static Weather parse(String json, long fetchedAtMs) {
        try {
            Map<String, Object> root =
                    MiniJson.asObject(MiniJson.parse(json));
            if (root == null) return null;
            Map<String, Object> cur =
                    MiniJson.asObject(root.get("current"));
            if (cur == null) return null;
            Weather w = new Weather();
            w.tempC = asDouble(cur.get("temperature_2m"));
            w.windKmh = asDouble(cur.get("wind_speed_10m"));
            w.code = (int) MiniJson.asLong(cur.get("weather_code"), -1);
            w.fetchedAtMs = fetchedAtMs;
            if (Double.isNaN(w.tempC) && w.code < 0) return null;
            return w;
        } catch (Exception e) {
            return null;
        }
    }

    private static double asDouble(Object v) {
        return v instanceof Number
                ? ((Number) v).doubleValue() : Double.NaN;
    }

    /** WMO weather-code wording, plain English. */
    public static String codeLabel(int code) {
        switch (code) {
            case 0: return "Clear sky";
            case 1: return "Mostly clear";
            case 2: return "Partly cloudy";
            case 3: return "Overcast";
            case 45: case 48: return "Foggy";
            case 51: case 53: case 55: return "Drizzle";
            case 56: case 57: return "Freezing drizzle";
            case 61: return "Light rain";
            case 63: return "Rain";
            case 65: return "Heavy rain";
            case 66: case 67: return "Freezing rain";
            case 71: case 73: case 75: case 77: return "Snow";
            case 80: return "Light showers";
            case 81: return "Showers";
            case 82: return "Heavy showers";
            case 85: case 86: return "Snow showers";
            case 95: return "Thunderstorm";
            case 96: case 99: return "Thunderstorm with hail";
            default: return "Weather";
        }
    }

    /** Honest cache-age wording, e.g. "cached 2 h ago". */
    public static String ageLabel(long fetchedAtMs, long nowMs) {
        long ageMin = Math.max(0, (nowMs - fetchedAtMs) / 60000);
        if (ageMin < 2) return "just now";
        if (ageMin < 60) return ageMin + " min ago";
        long h = ageMin / 60;
        return h + (h == 1 ? " h ago" : " h ago");
    }
}
