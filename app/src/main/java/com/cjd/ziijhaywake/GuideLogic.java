package com.cjd.ziijhaywake;

/** Plain-language guidance (v0.23): the one next step on the
 *  Places and Trip tabs, empty-state choices, and the simple
 *  guide / Help text. Pure logic so the choice is
 *  desktop-tested: every screen offers one clear next action,
 *  never a dead end. Pattern follows K-Task v0.12 / Gx v0.16. */
public final class GuideLogic {
    public static final int ADD_FIRST_PLACE = 0;
    public static final int START_LAST_PLACE = 1;
    public static final int VIEW_TRIP = 2;
    public static final int CHOOSE_PLACE = 3;

    private GuideLogic() {}

    /** Trip already running -> view it. No places -> add the
     *  first one. A last place exists -> one-tap start to it.
     *  Places but no last place -> choose one. */
    public static int nextAction(boolean tripActive, int placeCount,
                                 boolean hasLastPlace) {
        if (tripActive) return VIEW_TRIP;
        if (placeCount <= 0) return ADD_FIRST_PLACE;
        if (hasLastPlace) return START_LAST_PLACE;
        return CHOOSE_PLACE;
    }

    public static String nextLabel(int action, String placeName) {
        String name = placeName == null || placeName.isEmpty()
                ? "your stop" : placeName;
        switch (action) {
            case VIEW_TRIP: return "View trip to " + name;
            case START_LAST_PLACE: return "Start trip to " + name;
            case CHOOSE_PLACE: return "Choose a place";
            default: return "Add your first place";
        }
    }

    public static final String OFFLINE_LINE =
            "Works offline \u2014 online just makes it better.";

    public static final String GUIDE_TEXT =
            "1  Save your stop once \u2014 your school, home, or "
            + "office. Tap Add your first place.\n"
            + "2  Before you ride, tap Start trip to your stop. "
            + "That is the big button on the Places tab.\n"
            + "3  Sleep. Wake watches GPS quietly and wakes you "
            + "when you are close to your stop.\n\n"
            + OFFLINE_LINE + " Online only adds fresher maps, "
            + "weather, and updates. The alarm itself needs no "
            + "internet.\n\n"
            + "One phone setting to check\n"
            + "If vibration feels weak or you feel nothing, open "
            + "phone Settings \u2192 Sound & vibration \u2192 "
            + "Vibration intensity and turn Alarm vibration up "
            + "(not off), with Ring vibration on. Some phones "
            + "keep Alarm vibration off by default, and Wake "
            + "cannot change that setting for you. You can test "
            + "it any time in Settings \u2192 Test vibration.\n\n"
            + "You can read this guide again any time in "
            + "Settings \u2192 Help.";

    public static final String HELP_ALARM =
            "How the alarm works\n\n"
            + "Start a trip before you ride. Wake checks GPS "
            + "rarely when you are far from your stop and often "
            + "when you are near, to save battery. When you come "
            + "within your wake distance (for example 500 m), "
            + "the wake screen appears over your lock screen "
            + "with vibration, sound, or both \u2014 your choice "
            + "in Settings \u2192 Wake alert.\n\n"
            + "Tap I'm awake when you are up, or Snooze "
            + "2 minutes if your stop is still a little further. "
            + "A gentle Getting close heads-up can warn you "
            + "earlier. If you pass your stop and keep moving "
            + "away, a stronger You passed your stop alarm "
            + "tells you to get off at the next safe stop.\n\n"
            + "You can lock your phone or use other apps during "
            + "a trip. The trip keeps running in the background.";

    public static final String HELP_OFFLINE =
            OFFLINE_LINE + "\n\n"
            + "Offline, Wake still starts trips, follows GPS, "
            + "shows downloaded maps and saved routes, and "
            + "sounds the alarm at your stop. Nothing about "
            + "waking you needs the internet.\n\n"
            + "Online only adds extras, and only when you use "
            + "them: fresher map tiles, searching for a place by "
            + "name, the road route and turn steps, weather at "
            + "your stop (only when you tap Check weather), and "
            + "update checks. Download an offline map around "
            + "your stop before a ride with no signal, and the "
            + "map works there too.";

    public static final String HELP_PERMISSIONS =
            "Permissions, in plain words\n\n"
            + "Location \u2014 needed. This is how Wake knows "
            + "you reached your stop. Precise location wakes you "
            + "more accurately; approximate still works, just "
            + "less exactly. Your location stays on your phone.\n\n"
            + "Notifications \u2014 recommended. They show the "
            + "running trip and the Getting close heads-up. "
            + "Without them, the wake screen still appears.\n\n"
            + "Full-screen wake screen \u2014 recommended on "
            + "newer Android. It lets the alarm cover your lock "
            + "screen. Without it, the alarm may only show as a "
            + "notification.\n\n"
            + "Unrestricted battery \u2014 recommended. Some "
            + "phones put background apps to sleep to save "
            + "battery, which could delay your wake-up. Allowing "
            + "Wake to run unrestricted prevents that.\n\n"
            + "Settings \u2192 Wake readiness shows what is "
            + "already allowed and offers a fix button only for "
            + "what is missing.";

    public static final String HELP_VIBRATION =
            "Vibration or sound not working?\n\n"
            + "First tap Settings \u2192 Test vibration. If you "
            + "feel nothing, the phone itself is blocking "
            + "vibration \u2014 Wake already asks at full "
            + "strength. Check these phone settings:\n\n"
            + "1  Phone Settings \u2192 Sound & vibration \u2192 "
            + "Vibration intensity: turn Alarm vibration and "
            + "Ring vibration up, not off. Some phones keep "
            + "Alarm vibration off by default.\n"
            + "2  Ring vibration / Vibrate for calls switched "
            + "on.\n"
            + "3  Battery Saver off \u2014 it can silence "
            + "vibration.\n"
            + "4  Do Not Disturb off, or allow alarms through "
            + "it.\n\n"
            + "No sound? Check Settings \u2192 Wake alert is "
            + "Sound or Both (not Vibration only), raise the "
            + "alarm volume there, and tap Preview to hear it. "
            + "Also check the phone is not in silent mode and "
            + "Do Not Disturb is not blocking alarms.\n\n"
            + "Settings also shows a plain-words Vibration "
            + "check for this phone.";
}
