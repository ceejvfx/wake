package com.cjd.ziijhaywake;

import java.util.List;
import java.util.Map;

/**
 * Reading the shared CJVFX catalogue (the JSON the CJ Hub
 * app also reads) for one app's entry. Pure Java on top of
 * {@link MiniJson}, so the desktop proof can check the three
 * shapes that matter:
 *
 *   - the catalogue carries this app  -> its entry,
 *   - the catalogue does not list it  -> no entry, but the
 *     catalogue itself is fine (this is Wake by CJVFX's normal state
 *     until Carl publishes it — the update check must treat it
 *     as "up to date", never as an error),
 *   - the body is not a catalogue at all -> broken.
 */
public final class Catalogue {

    private Catalogue() {
    }

    /** One app's entry, as the update card needs it. */
    public static final class Entry {
        public long versionCode;
        public String versionName = "";
        public String whatsNew = "";
        public String downloadUrl = "";
        /** Second download link, tried when downloadUrl
         *  cannot be read; empty when none is published. */
        public String downloadUrlFallback = "";
        public long apkSizeBytes;
        /** The update APK's SHA-256 fingerprint, when the
         *  catalogue carries one; empty when it does not. */
        public String sha256 = "";
    }

    /** Parses a body, swallowing the parser's complaints: a
     *  body that is not JSON at all simply reads as null here. */
    private static Object parseQuietly(String body) {
        if (body == null) return null;
        try {
            return MiniJson.parse(body);
        } catch (Exception e) {
            return null;
        }
    }

    /** True when the body parses as a catalogue (an object with
     *  an "apps" array), whether or not any one app is in it. */
    public static boolean isCatalogue(String body) {
        Map<String, Object> map = MiniJson.asObject(parseQuietly(body));
        if (map == null) return false;
        return MiniJson.asArray(map.get("apps")) != null;
    }

    /** One app's entry, or null when the app is not listed or
     *  the body is not a catalogue. Callers that must tell "not
     *  listed" from "broken" check {@link #isCatalogue} too. */
    public static Entry entryFor(String body, String packageName) {
        Map<String, Object> map = MiniJson.asObject(parseQuietly(body));
        if (map == null) return null;
        List<Object> apps = MiniJson.asArray(map.get("apps"));
        if (apps == null) return null;
        for (Object item : apps) {
            Map<String, Object> app = MiniJson.asObject(item);
            if (app == null) continue;
            if (!packageName.equals(MiniJson.asString(app.get("package"), ""))) continue;
            Entry e = new Entry();
            e.versionCode = MiniJson.asLong(app.get("versionCode"), 0);
            e.versionName = MiniJson.asString(app.get("versionName"), "");
            e.whatsNew = MiniJson.asString(app.get("whatsNew"), "");
            e.downloadUrl = MiniJson.asString(app.get("downloadUrl"), "");
            e.downloadUrlFallback = MiniJson.asString(app.get("downloadUrlFallback"), "");
            e.apkSizeBytes = MiniJson.asLong(app.get("apkSizeBytes"), 0);
            e.sha256 = MiniJson.asString(app.get("sha256"), "");
            return e;
        }
        return null;
    }
}
