package com.cjd.ziijhaywake;

/**
 * Pure back-button decision for Wake by CJVFX (no Android
 * types, so the desktop tests can prove it). Back always moves
 * one step inside the app first: an open dialog or the
 * full-screen map closes back to the screen under it, then any
 * non-home tab returns to the Places tab (the home tab). Only
 * on Places itself does Back leave, and even there it takes two
 * presses inside EXIT_WINDOW_MS so one stray press never drops
 * the rider on the phone home screen mid-trip. Leaving the UI
 * never cancels a running trip; the trip service keeps going.
 */
public final class BackLogic {

    public enum Action {
        DISMISS_OVERLAY,
        BACK_TO_HOME_TAB,
        CONFIRM_EXIT,
        EXIT
    }

    public static final long EXIT_WINDOW_MS = 2000L;
    public static final int HOME_TAB = 0;

    private BackLogic() { }

    /**
     * @param overlayOpen a dialog or the full-screen map is open
     * @param currentTab the tab currently showing
     * @param nowMs current time
     * @param lastRootBackAtMs when Back was last pressed on the
     *        home tab (0 = never / already navigated away)
     */
    public static Action decide(boolean overlayOpen,
            int currentTab, long nowMs, long lastRootBackAtMs) {
        if (overlayOpen) return Action.DISMISS_OVERLAY;
        if (currentTab != HOME_TAB) return Action.BACK_TO_HOME_TAB;
        if (lastRootBackAtMs > 0
                && nowMs - lastRootBackAtMs <= EXIT_WINDOW_MS
                && nowMs >= lastRootBackAtMs) {
            return Action.EXIT;
        }
        return Action.CONFIRM_EXIT;
    }
}
