package com.cjd.ziijhaywake;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.app.PictureInPictureParams;
import android.app.PendingIntent;
import android.app.RemoteAction;
import android.content.ComponentName;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.app.NotificationManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.res.ColorStateList;
import android.database.Cursor;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.Icon;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.OpenableColumns;
import android.provider.Settings;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.RelativeSizeSpan;
import android.speech.tts.TextToSpeech;
import android.util.Rational;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.WindowInsets;
import android.view.Window;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Collections;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Wake by CJVFX: "Wake up at your stop." Save your stop once, start
 * a trip, sleep — the phone watches GPS in the background and
 * wakes you inside your chosen radius. English, worldwide,
 * lightweight, no Google Play services needed.
 */
public class MainActivity extends Activity {

    private static final int REQ_LOCATION = 51;
    private static final int REQ_NOTIF = 52;
    private static final int REQ_PICK_SOUND = 53;

    private Store store;
    private final ExecutorService bg = Executors.newSingleThreadExecutor();
    private FrameLayout pageHost;
    private final TextView[] tabLabels = new TextView[4];
    private final ImageView[] tabIcons = new ImageView[4];
    private int currentTab = 0;
    private boolean dark;

    // theme colors resolved in applyTheme
    private int cBg, cSurface, cInk, cInkSoft, cAccent, cAccentSoft, cLine, cGood, cError;

    private MiniMascotView mascot;
    private TextView tripStatus;
    private TextView tripDistVal, tripSpeedVal, tripEtaVal;
    private TextView tripProgressLabel;
    private ProgressBar tripProgress;
    private Boolean tripUiActive;
    private MediaPlayer previewPlayer;
    private MapView tripMap, fullMap, pipMap;
    private TextView pipOverlay;
    private ArrowView pipArrow;
    private TextView pipDist, pipStreet, pipBottomEta, pipBottomSub;
    private boolean inPip;
    private static final String ACTION_PIP_CANCEL =
            "com.cjd.ziijhaywake.PIP_CANCEL";
    private final BroadcastReceiver pipReceiver =
            new BroadcastReceiver() {
                @Override public void onReceive(Context c, Intent i) {
                    if (ACTION_PIP_CANCEL.equals(i.getAction())) {
                        TripService.send(MainActivity.this,
                                TripService.ACTION_STOP);
                        toast("Trip cancelled.");
                    }
                }
            };
    private boolean tripMapFollow = true, fullFollow = true;
    private TextView tripRecenter, fullFollowBtn, fullRecenter;
    private String lastRouteLabel;
    private TextView tripMapHint, fullRouteLabel;
    private final Runnable hideRouteLabel = () -> {
        if (fullRouteLabel != null) {
            fullRouteLabel.setVisibility(View.GONE);
        }
    };
    private boolean roadRoute, routeKnown, routeCached;
    private double roadDistanceM = -1, roadDurationS = -1;
    private RouteLogic.Route currentRoute;
    private long currentRouteFetchedAt = -1;
    private double navUserLat = Double.NaN, navUserLon = Double.NaN;
    private int navStepIndex = -1;
    private NavLogic.NavState navState;
    private final NavLogic.Announcer announcer = new NavLogic.Announcer();
    private LinearLayout tripNavBanner, fullNavBanner;
    private ArrowView tripNavArrow, fullNavArrow;
    private ArrowView tripThenArrow, fullThenArrow;
    private LinearLayout tripThenRow, fullThenRow;
    private TextView tripNavDist, tripNavText, tripNavSub, tripThenText;
    private TextView fullNavDist, fullNavText, fullNavSub, fullThenText;
    private TextView tripBarEta, tripBarSub, fullBarEta, fullBarSub;
    private TextView tripSpeedChip, fullSpeedChip;
    private TextView tripVoiceBtn, fullVoiceBtn;
    private OfflineMaps offlineMaps;
    // Map-download progress dialog (mirrors MapDownloadService;
    // hiding it never cancels the download).
    private android.app.Dialog mapDownloadDialog;
    private MapDownloadService.Listener mapDownloadListener;
    private TextToSpeech tts;
    private boolean ttsReady;
    private Dialog fullDialog;
    // Back navigation (BackLogic): when Back was last pressed
    // on the Places tab (double-back-to-exit), and the
    // framework predictive-back callback on Android 13+
    // (kept as Object so older phones never load that class).
    private long lastRootBackAtMs;
    private Object backCallback;
    private LinearLayout placesHost;
    private LinearLayout historyHost;
    private Runnable pendingAfterLocation;
    // Expandable sections left open across page rebuilds.
    private final java.util.Set<String> expandedSections =
            new java.util.HashSet<>();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        store = new Store(this);
        offlineMaps = new OfflineMaps(this);
        applyTheme();
        buildShell();
        registerBackCallback();
        IntentFilter pipFilter = new IntentFilter(ACTION_PIP_CANCEL);
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(pipReceiver, pipFilter,
                    Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(pipReceiver, pipFilter);
        }
        updatePipParams();
        TripState.get().setListener(() -> runOnUiThread(this::refreshTrip));
        // Resume UI state if a trip is already running.
        if (store.activeTripPlaceId() >= 0 && !TripState.get().active) {
            Store.Place p = store.placeById(store.activeTripPlaceId());
            if (p != null) {
                TripState st = TripState.get();
                st.active = true; st.placeId = p.id; st.placeName = p.name;
                st.radiusM = p.radiusM;
                st.destLat = p.lat; st.destLon = p.lon;
                st.startedAt = store.activeTripStartedAt();
                st.startDistanceM = store.tripStartDistance();
            }
        }
        showTab(TripState.get().active ? 1 : 0);
        if (!store.onboarded()) showGuide(true);
        else maybeShowWhatsNewOrCrash();
        handleAutostartExtra(getIntent());
        // Family update pattern: a quiet daily check, then the
        // one-popup-per-version offer.
        try {
            UpdateChecker.maybeCheck(this, () -> runOnUiThread(() -> {
                try {
                    if (isFinishing() || isDestroyed()) return;
                    Catalogue.Entry e = UpdateChecker.pendingUpdate(this);
                    if (e != null && !UpdateChecker.popupShown(this, e.versionCode)) {
                        UpdateChecker.markPopupShown(this, e.versionCode);
                        showUpdateDialog(e);
                    }
                } catch (Throwable ignored) {
                }
            }));
        } catch (Throwable ignored) {
        }
    }


    /** Dialog body scroll capped at 60% of the screen height,
     *  so a long Help / guide / what's-new text scrolls inside
     *  the dialog while the title and buttons stay pinned and
     *  visible on every phone size. */
    private ScrollView dialogScroll() {
        return new ScrollView(this) {
            @Override protected void onMeasure(int w, int h) {
                int max = (int) (getResources()
                        .getDisplayMetrics().heightPixels * 0.60f);
                super.onMeasure(w, View.MeasureSpec
                        .makeMeasureSpec(max,
                                View.MeasureSpec.AT_MOST));
            }
        };
    }

    /** Long dialog text in the capped scroll above. */
    private ScrollView dialogBody(String message) {
        ScrollView scroll = dialogScroll();
        TextView body = label(message, 15, false, cInk);
        body.setLineSpacing(0, 1.15f);
        body.setPadding(dp(22), dp(12), dp(22), dp(12));
        scroll.addView(body);
        return scroll;
    }

    /** A form box in the capped scroll, so its fields
     *  scroll on small screens and the buttons stay pinned. */
    private ScrollView wrapDialogBox(LinearLayout box) {
        ScrollView scroll = dialogScroll();
        scroll.addView(box);
        return scroll;
    }

    /** Every dialog: cancelable (Back dismisses) and tapping
     *  outside dismisses too, so nobody is ever trapped.
     *  touchOutside=false is only for the download-progress
     *  dialogs, where a stray tap must not cancel a download
     *  (Back still cancels it, via their OnCancelListener). */
    private AlertDialog showDialog(AlertDialog.Builder b) {
        return showDialog(b, true);
    }

    private AlertDialog showDialog(AlertDialog.Builder b,
                                   boolean touchOutside) {
        AlertDialog d = b.setCancelable(true).show();
        d.setCanceledOnTouchOutside(touchOutside);
        return d;
    }

    private void showUpdateDialog(final Catalogue.Entry entry) {
        showDialog(new AlertDialog.Builder(this)
                .setTitle("Update found \u2014 Wake by CJVFX "
                        + entry.versionName)
                .setView(dialogBody(entry.whatsNew == null
                        || entry.whatsNew.isEmpty()
                        ? "A newer Wake by CJVFX is ready."
                        : entry.whatsNew))
                .setPositiveButton("Update now", (d, w) -> {
                    toast("Downloading\u2026");
                    UpdateChecker.downloadAndInstall(this, entry,
                            msg -> toast(msg));
                })
                .setNegativeButton("Later", null)
                .setNeutralButton("Skip this version", (d, w) ->
                        UpdateChecker.skip(this, entry.versionCode))
                );
    }

    private void checkForUpdates() {
        toast("Checking\u2026");
        UpdateChecker.checkNow(this, (result, entry) ->
                runOnUiThread(() -> {
                    if (result == 0 && entry != null) {
                        showUpdateDialog(entry);
                    } else if (result == 1) {
                        toast("Wake by CJVFX is up to date.");
                    } else {
                        toast("The check could not finish \u2014 "
                                + "no connection, or the catalogue "
                                + "could not be read.");
                    }
                }));
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleAutostartExtra(intent);
    }

    /** Quick Settings tile tap: start a trip to the last place. */
    private void handleAutostartExtra(Intent intent) {
        if (intent == null || !intent.getBooleanExtra(
                WakeTileService.EXTRA_AUTOSTART_LAST, false)) return;
        intent.removeExtra(WakeTileService.EXTRA_AUTOSTART_LAST);
        if (TripState.get().active) {
            showTab(1);
            toast("Trip already running to "
                    + TripState.get().placeName + ".");
            return;
        }
        Store.Place last = store.lastPlace();
        if (last == null) {
            showTab(0);
            toast("Save a place first, then the tile can start "
                    + "a trip to it.");
            return;
        }
        startTrip(last);
    }

    @Override
    protected void onPause() {
        super.onPause();
        stopPreview();
    }

    @Override
    protected void onResume() {
        super.onResume();
        // A map download may have finished while the app was
        // away (its notification already told the user); pick
        // up the result once so lists and coverage refresh.
        if (!MapDownloadService.running
                && mapDownloadDialog == null) {
            OfflineMaps.Result r =
                    MapDownloadService.consumeFinished();
            if (r != null) {
                boolean region =
                        MapDownloadService.pendingIsRegion();
                toastMapDownloadResult(r,
                        MapDownloadService.pendingName(), region);
                showTab(region ? 3 : currentTab);
            }
        }
    }

    /**
     * Back moves one step inside Wake first (BackLogic): the
     * full-screen map or a dialog closes back to the screen
     * under it (a running trip is never cancelled by Back),
     * any non-home tab returns to Places, and only on Places
     * does Back leave — after a second press within two
     * seconds ("Press back again to exit"). Dialogs handle
     * their own Back on every Android version; the full-screen
     * map is tracked here too so it closes even if this runs
     * first. Search dialogs cancel the same way, after the
     * keyboard has had its own Back press.
     */
    private void handleBack() {
        if (inPip) return;
        boolean overlay = fullDialog != null && fullDialog.isShowing();
        long now = System.currentTimeMillis();
        BackLogic.Action action = BackLogic.decide(overlay,
                currentTab, now, lastRootBackAtMs);
        switch (action) {
            case DISMISS_OVERLAY:
                fullDialog.dismiss();
                break;
            case BACK_TO_HOME_TAB:
                lastRootBackAtMs = 0;
                showTab(BackLogic.HOME_TAB);
                break;
            case EXIT:
                finish();
                break;
            default:
                lastRootBackAtMs = now;
                toast("Press back again to exit");
                break;
        }
    }

    /** Android 13+: predictive back through the framework
     *  dispatcher (no library needed). The callback is
     *  registered once here; dialogs shown later register
     *  their own on top, so Back closes them first. Older
     *  phones use onBackPressed below. */
    private void registerBackCallback() {
        if (Build.VERSION.SDK_INT < 33) return;
        android.window.OnBackInvokedCallback cb = this::handleBack;
        backCallback = cb;
        getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT,
                cb);
    }

    @Override
    public void onBackPressed() {
        handleBack();
    }

    @Override
    protected void onDestroy() {
        if (backCallback != null && Build.VERSION.SDK_INT >= 33) {
            getOnBackInvokedDispatcher()
                    .unregisterOnBackInvokedCallback(
                            (android.window.OnBackInvokedCallback)
                                    backCallback);
            backCallback = null;
        }
        try { unregisterReceiver(pipReceiver); } catch (Exception ignored) {}
        if (mapDownloadListener != null) {
            MapDownloadService.clearListener(mapDownloadListener);
            mapDownloadListener = null;
        }
        stopVoice();
        if (tts != null) { tts.shutdown(); tts = null; }
        super.onDestroy();
    }

    private void applyTheme() {
        int mode = store.themeMode();
        boolean systemDark = (getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
        dark = mode == 2 || (mode == 0 && systemDark);
        setTheme(dark ? R.style.Theme_ZiiJHayWake_Dark
                : R.style.Theme_ZiiJHayWake_Light);
        cBg = dark ? 0xFF000000 : 0xFFF2F2F7;
        cSurface = dark ? 0xFF1C1C1E : 0xFFFFFFFF;
        cInk = dark ? 0xFFFFFFFF : 0xFF000000;
        cInkSoft = dark ? 0xFFAEAEB2 : 0xFF636366;
        int[][] accents = {
                {cAccent, 0xFFA78BFA, 0xFFF0EBFA},
                {0xFF007AFF, 0xFF0A84FF, 0xFFE9F2FF},
                {0xFF0E9594, 0xFF2DD4BF, 0xFFE0F5F4},
                {0xFFF97316, 0xFFFB923C, 0xFFFFF0E4},
                {0xFFEC4899, 0xFFF472B6, 0xFFFCE7F3}};
        int[] acc = accents[Math.max(0,
                Math.min(4, store.accentTheme()))];
        cAccent = dark ? acc[1] : acc[0];
        cAccentSoft = dark ? 0xFF2C2C2E : acc[2];
        cLine = dark ? 0xFF38383A : 0xFFDCDCE0;
        cGood = 0xFF34C759;
        cError = 0xFFFF3B30;
    }

    // ------------------------------------------------------------ shell

    private void buildShell() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(cBg);
        pageHost = new FrameLayout(this);
        root.addView(pageHost, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        LinearLayout tabBar = new LinearLayout(this);
        tabBar.setOrientation(LinearLayout.HORIZONTAL);
        tabBar.setBackgroundColor(cSurface);
        tabBar.setPadding(0, dp(4), 0, dp(6));
        String[] names = {"Places", "Trip", "History", "Settings"};
        int[] icons = {R.drawable.ic_tab_places, R.drawable.ic_tab_trip,
                R.drawable.ic_tab_history, R.drawable.ic_tab_settings};
        for (int i = 0; i < 4; i++) {
            final int idx = i;
            LinearLayout tab = new LinearLayout(this);
            tab.setOrientation(LinearLayout.VERTICAL);
            tab.setGravity(Gravity.CENTER);
            ImageView iv = new ImageView(this);
            iv.setImageResource(icons[i]);
            tab.addView(iv, new LinearLayout.LayoutParams(dp(23), dp(23)));
            TextView tv = label(names[i], 11, false, cInkSoft);
            tv.setGravity(Gravity.CENTER);
            tab.addView(tv);
            tab.setOnClickListener(v -> { haptic(v); showTab(idx); });
            tabIcons[i] = iv;
            tabLabels[i] = tv;
            tabBar.addView(tab, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }
        root.addView(tabBar);
        setContentView(root);
    }

    private void showTab(int idx) {
        if (idx != BackLogic.HOME_TAB) lastRootBackAtMs = 0;
        currentTab = idx;
        for (int i = 0; i < 4; i++) {
            int color = i == idx ? cAccent : cInkSoft;
            tabLabels[i].setTextColor(color);
            tabIcons[i].setColorFilter(color);
        }
        tripNavBanner = null;
        tripNavArrow = null;
        tripNavDist = tripNavText = tripNavSub = null;
        tripMapHint = null;
        pageHost.removeAllViews();
        ScrollView scroll = new ScrollView(this);
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(14), dp(12), dp(14), dp(20));
        scroll.addView(page);
        pageHost.addView(scroll);
        animateIn(page);
        switch (idx) {
            case 0: buildPlaces(page); break;
            case 1: buildTrip(page); break;
            case 2: buildHistory(page); break;
            default: buildSettings(page); break;
        }
    }

    // ------------------------------------------------------------ helpers

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private TextView label(String s, float sp, boolean bold, int color) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    private GradientDrawable rounded(int color, float radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp((int) radiusDp));
        return g;
    }

    private LinearLayout card(LinearLayout parent) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(rounded(cSurface, 18));
        c.setPadding(dp(14), dp(11), dp(14), dp(11));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(8);
        parent.addView(c, lp);
        return c;
    }

    private TextView primaryButton(LinearLayout parent, String text) {
        TextView b = label(text, 17, true, Color.WHITE);
        b.setGravity(Gravity.CENTER);
        b.setBackground(rounded(cAccent, 16));
        b.setPadding(dp(14), dp(12), dp(14), dp(12));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(10);
        parent.addView(b, lp);
        return b;
    }

    private TextView softButton(LinearLayout parent, String text) {
        TextView b = label(text, 16, true, cAccent);
        b.setGravity(Gravity.CENTER);
        b.setBackground(rounded(cAccentSoft, 16));
        b.setPadding(dp(14), dp(11), dp(14), dp(11));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(8);
        parent.addView(b, lp);
        return b;
    }

    private void header(LinearLayout page, String title, String sub) {
        page.addView(label(title, 26, true, cInk));
        if (sub != null) {
            TextView s = label(sub, 13, false, cInkSoft);
            s.setPadding(0, dp(2), 0, 0);
            page.addView(s);
        }
    }

    /** Title row with the one Help button. All instructions
     *  live inside Help, not spread across main screens. */
    private void headerWithHelp(LinearLayout page, String title) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.addView(label(title, 26, true, cInk),
                new LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView help = label("Help", 15, true, cAccent);
        help.setGravity(Gravity.CENTER);
        help.setBackground(rounded(cAccentSoft, 14));
        help.setPadding(dp(18), dp(8), dp(18), dp(8));
        help.setOnClickListener(v -> { haptic(v); showHelpMenu(); });
        row.addView(help);
        page.addView(row);
    }

    /** Expandable section: one tappable row, body closed until
     *  tapped. Returns the body to build into. */
    private LinearLayout expandable(LinearLayout page,
                                    final String title,
                                    boolean openByDefault) {
        final boolean[] open = {expandedSections.contains(title)
                || openByDefault};
        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setBackground(rounded(cSurface, 16));
        head.setPadding(dp(14), dp(11), dp(12), dp(11));
        head.addView(label(title, 16, true, cInk),
                new LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        final TextView chev = label(open[0] ? "\u25BE" : "\u25B8",
                16, true, cAccent);
        head.addView(chev);
        wrap.addView(head);
        final LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setVisibility(open[0] ? View.VISIBLE : View.GONE);
        wrap.addView(body);
        head.setOnClickListener(v -> {
            haptic(v);
            open[0] = !open[0];
            if (open[0]) expandedSections.add(title);
            else expandedSections.remove(title);
            body.setVisibility(open[0] ? View.VISIBLE : View.GONE);
            chev.setText(open[0] ? "\u25BE" : "\u25B8");
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(8);
        page.addView(wrap, lp);
        return body;
    }

    /** Clear section heading so each tab reads top to bottom:
     *  what this is, then the choices under it. */
    private void sectionTitle(LinearLayout page, String title,
                              String sub) {
        TextView t = label(title, 17, true, cInk);
        t.setPadding(dp(2), dp(14), 0, 0);
        page.addView(t);
        if (sub != null) {
            TextView s2 = label(sub, 13, false, cInkSoft);
            s2.setPadding(dp(2), dp(2), 0, 0);
            page.addView(s2);
        }
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_LONG).show();
    }

    private static int withAlpha(int color, int alpha) {
        return (alpha << 24) | (color & 0x00FFFFFF);
    }

    private String appVersionName() {
        try {
            return getPackageManager()
                    .getPackageInfo(getPackageName(), 0).versionName;
        } catch (Exception e) {
            return "";
        }
    }

    private long appVersionCode() {
        try {
            android.content.pm.PackageInfo pi = getPackageManager()
                    .getPackageInfo(getPackageName(), 0);
            return Build.VERSION.SDK_INT >= 28
                    ? pi.getLongVersionCode() : pi.versionCode;
        } catch (Exception e) {
            return 0;
        }
    }

    /** Gentle tap feedback; respects the Settings toggle and
     *  the system haptic setting (performHapticFeedback does). */
    private void haptic(View v) {
        if (v != null && store != null && store.haptics()) {
            v.performHapticFeedback(
                    HapticFeedbackConstants.KEYBOARD_TAP);
        }
    }

    private boolean animationsEnabled() {
        if (!store.animations()) return false;
        try {
            return Settings.Global.getFloat(getContentResolver(),
                    Settings.Global.ANIMATOR_DURATION_SCALE, 1f) != 0f;
        } catch (Exception e) {
            return true;
        }
    }

    private void animateIn(View v) {
        if (!animationsEnabled()) return;
        v.setAlpha(0f);
        v.setTranslationY(dp(14));
        v.animate().alpha(1f).translationY(0f)
                .setDuration(240).start();
    }

    private static final String WHATS_NEW =
            "Report a problem, right inside Wake: Settings "
            + "\u2192 About \u2192 Report a problem. Write "
            + "what happened, attach a screenshot if you like, "
            + "and your own email app opens with the app and "
            + "device details filled in \u2014 you review it "
            + "and only you press Send. No account, no server. "
            + "Offline is fine: drafts are saved on your "
            + "phone.\n\n"
            + "Works offline \u2014 online just makes it better.";

    private void showWhatsNew() {
        showDialog(new AlertDialog.Builder(this)
                .setTitle("What's new in Wake v" + appVersionName())
                .setView(dialogBody(WHATS_NEW))
                .setPositiveButton("Nice", null)
                );
    }

    private void copyCrashReport() {
        String report = store.lastCrashReport();
        if (report.isEmpty()) {
            toast("No crash report saved. Good news!");
            return;
        }
        ClipboardManager cm = (ClipboardManager)
                getSystemService(CLIPBOARD_SERVICE);
        cm.setPrimaryClip(ClipData.newPlainText(
                "Wake crash report", report));
        toast("Crash report copied. Paste it wherever you "
                + "report the problem.");
    }

    private void maybeShowWhatsNewOrCrash() {
        if (store.crashUnseen()
                && !store.lastCrashReport().isEmpty()) {
            store.markCrashSeen();
            showDialog(new AlertDialog.Builder(this)
                    .setTitle("Wake crashed last time")
                    .setView(dialogBody("Sorry about that. A crash report "
                            + "was saved on this phone only \u2014 "
                            + "nothing was sent anywhere. Copy it "
                            + "if you want to report the problem."))
                    .setPositiveButton("Copy crash report",
                            (d, w) -> copyCrashReport())
                    .setNegativeButton("Dismiss", null)
                    );
            store.setLastSeenVersionCode(appVersionCode());
            return;
        }
        long seen = store.lastSeenVersionCode();
        long current = appVersionCode();
        if (seen < current) {
            // Fresh install (never onboarded): no popup.
            // Existing user upgrading: show what's new once.
            boolean upgrading = store.onboarded();
            store.setLastSeenVersionCode(current);
            if (upgrading) showWhatsNew();
        }
    }

    // ------------------------------------------------------------ onboarding

    /** First-run guide: shown once, dismissible (Not now or
     *  tap outside), and re-openable any time from
     *  Settings -> Help. Re-opening never resets anything. */
    private void showGuide(boolean firstRun) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(22), dp(10), dp(22), dp(6));
        MiniMascotView m = new MiniMascotView(this);
        box.addView(m, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(120)));
        box.addView(label("Wake up at your stop", 22, true, cInk));
        TextView body = label(GuideLogic.GUIDE_TEXT,
                15, false, cInkSoft);
        body.setPadding(0, dp(10), 0, 0);
        box.addView(body);
        ScrollView scroll = dialogScroll();
        scroll.addView(box);
        AlertDialog.Builder b = new AlertDialog.Builder(this)
                .setView(scroll)
                .setCancelable(true);
        if (firstRun) {
            b.setPositiveButton("Get started", (d, w) -> {
                        store.setOnboarded();
                        ensurePermissions();
                    })
                    .setNegativeButton("Not now", (d, w) ->
                            store.setOnboarded())
                    .setOnCancelListener(d -> store.setOnboarded());
        } else {
            b.setPositiveButton("Close", null);
        }
        showDialog(b);
    }

    /** One Help topic in a scrollable dialog. */
    private void showHelpTopic(String title, String text) {
        ScrollView scroll = dialogScroll();
        TextView body = label(text, 15, false, cInk);
        body.setPadding(dp(22), dp(12), dp(22), dp(12));
        scroll.addView(body);
        showDialog(new AlertDialog.Builder(this)
                .setTitle(title)
                .setView(scroll)
                .setPositiveButton("Close", null)
                );
    }

    /** The one Help button: every instruction lives in here. */
    private void showHelpMenu() {
        final String[] topics = {
                "How Wake works (guide)",
                "How the alarm works",
                "Using Wake offline",
                "Permissions, in plain words",
                "Vibration or sound not working?",
                "Places, routes and weather",
                "Trip screen and settings, explained",
                "Test vibration",
                "Open Sound & vibration settings"};
        showDialog(new AlertDialog.Builder(this)
                .setTitle("Help")
                .setItems(topics, (d, which) -> {
                    switch (which) {
                        case 0: showGuide(false); break;
                        case 1: showHelpTopic(topics[1],
                                GuideLogic.HELP_ALARM); break;
                        case 2: showHelpTopic(topics[2],
                                GuideLogic.HELP_OFFLINE); break;
                        case 3: showHelpTopic(topics[3],
                                GuideLogic.HELP_PERMISSIONS); break;
                        case 4: showHelpTopic(topics[4],
                                GuideLogic.HELP_VIBRATION
                                        + "\n\n" + vibrationDiagnostics()); break;
                        case 5: showHelpTopic(topics[5],
                                "Your places\n"
                                + "Tap Start trip on a place before you "
                                + "ride. Edit changes its name or wake "
                                + "distance. You only save each stop "
                                + "once \u2014 from where you are now, "
                                + "a pin on the map, or search by name.\n\n"
                                + "Saved routes\n"
                                + "During a trip, tap Save this route on "
                                + "the Trip tab. The route is kept on "
                                + "this phone with its turn steps, so "
                                + "the same ride works offline next "
                                + "time.\n\n"
                                + "Weather at your stop\n"
                                + "Online-only and optional. Your trip "
                                + "works offline either way.\n\n"
                                + GuideLogic.OFFLINE_LINE
                                + " Online: fresher maps, weather, "
                                + "updates."); break;
                        case 6: showHelpTopic(topics[6],
                                "Trip screen\n"
                                + "You can lock your phone or use other "
                                + "apps. The trip keeps running and the "
                                + "wake screen appears over your lock "
                                + "screen. The floating window shrinks "
                                + "Wake into a small map over other apps "
                                + "(it also happens by itself when you "
                                + "leave the app during a trip; tap it to "
                                + "come back). Tap the map to enlarge; "
                                + "drag or pinch to explore, Recenter "
                                + "brings both of you back.\n\n"
                                + "History\n"
                                + "Estimated distance saved counts each "
                                + "wake-up as avoiding riding one "
                                + "wake-radius past your stop and coming "
                                + "back (2 \u00D7 radius).\n\n"
                                + "Settings\n"
                                + "Auto-start is off by default. When on, "
                                + "a visible watch checks your speed "
                                + "about every 30 seconds; riding over "
                                + "15 km/h for about a minute starts a "
                                + "trip to your last place and notifies "
                                + "you, with Cancel. It uses extra "
                                + "battery and can be fooled by GPS in "
                                + "tunnels or heavy traffic. The Quick "
                                + "Settings tile starts a trip in one "
                                + "tap without the watch.\n"
                                + "Voice guidance speaks turns at about "
                                + "300 m and 50 m (English), off by "
                                + "default, and stays silent with "
                                + "Vibration only. It is a driving-route "
                                + "guide \u2014 jeep/bus may take a "
                                + "slightly different road.\n"
                                + "Map view: Navigation is the tilted "
                                + "heading-up view; Flat is heading-up "
                                + "without tilt; North-up keeps north "
                                + "at the top.\n"
                                + "Offline maps: download tiles around "
                                + "a place before a ride with no signal "
                                + "and the trip map works fully offline "
                                + "there."); break;
                        case 7: {
                            boolean started = AlertVibration.test(this);
                            toast(started
                                    ? "Vibrating now \u2014 if you feel "
                                            + "nothing, check Alarm "
                                            + "vibration in phone Settings "
                                            + "\u2192 Sound & vibration."
                                    : "This phone reports no "
                                            + "vibration motor.");
                            break;
                        }
                        default: openSoundSettings(); break;
                    }
                })
                .setNegativeButton("Close", null)
                );
    }

    private boolean hasLocationPermission() {
        // Fine is best; coarse-only still works (degraded), so
        // it must not be treated as a dead end.
        return checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
                == PackageManager.PERMISSION_GRANTED
                || checkSelfPermission(
                        Manifest.permission.ACCESS_COARSE_LOCATION)
                == PackageManager.PERMISSION_GRANTED;
    }

    private boolean hasFineLocation() {
        return checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
                == PackageManager.PERMISSION_GRANTED;
    }

    private boolean hasNotificationPermission() {
        return Build.VERSION.SDK_INT < 33
                || checkSelfPermission(
                        Manifest.permission.POST_NOTIFICATIONS)
                == PackageManager.PERMISSION_GRANTED;
    }

    /** Full-screen wake screen readiness (Android 14+ can deny
     *  USE_FULL_SCREEN_INTENT per app). */
    private boolean canUseFullScreenIntent() {
        if (Build.VERSION.SDK_INT < 34) return true;
        NotificationManager nm =
                getSystemService(NotificationManager.class);
        return nm != null && nm.canUseFullScreenIntent();
    }

    private void openAppSettings() {
        Intent i = new Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
        i.setData(Uri.parse("package:" + getPackageName()));
        try { startActivity(i); } catch (Exception ignored) {}
    }

    private void ensurePermissions() {
        // One request at a time: asking for location and
        // notifications back-to-back silently dropped the first
        // request on many phones (permission dead-end, audit).
        if (!hasLocationPermission()) {
            requestPermissions(new String[]{
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION},
                    REQ_LOCATION);
        } else if (!hasNotificationPermission()) {
            requestPermissions(new String[]{
                    Manifest.permission.POST_NOTIFICATIONS}, REQ_NOTIF);
        }
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms,
                                           int[] results) {
        super.onRequestPermissionsResult(code, perms, results);
        if (code == REQ_LOCATION) {
            if (hasLocationPermission()) {
                Runnable r = pendingAfterLocation;
                pendingAfterLocation = null;
                if (r != null) r.run();
                if (!hasFineLocation()) {
                    toast("Approximate location only \u2014 Wake "
                            + "works, but precise location wakes "
                            + "you more accurately.");
                }
                ensurePermissions(); // notifications next, in turn
            } else {
                pendingAfterLocation = null;
                boolean permanent = !shouldShowRequestPermissionRationale(
                        Manifest.permission.ACCESS_FINE_LOCATION);
                if (permanent) {
                    // Denied for good: the system dialog will
                    // never show again, so offer the real route.
                    showDialog(new AlertDialog.Builder(this)
                            .setTitle("Location is off for Wake")
                            .setMessage("Wake needs location to "
                                    + "tell when you reach your "
                                    + "stop. Android will not ask "
                                    + "again, but you can allow it "
                                    + "in Settings \u2192 Permissions "
                                    + "\u2192 Location.")
                            .setPositiveButton("Open app settings",
                                    (d, w) -> openAppSettings())
                            .setNegativeButton("Not now", null)
                            );
                } else {
                    toast("Location permission is needed so the app "
                            + "can tell when you reach your stop.");
                }
            }
        } else if (code == REQ_NOTIF && !hasNotificationPermission()) {
            toast("Without notifications, the trip status and "
                    + "early warning stay hidden. The wake screen "
                    + "still appears.");
        }
    }

    private void withLocation(Runnable r) {
        if (hasLocationPermission()) r.run();
        else {
            pendingAfterLocation = r;
            ensurePermissions();
        }
    }

    /** Readiness card: location, notifications, full-screen
     *  wake screen, battery. Only shows fix buttons for what is
     *  actually missing; no nagging when all is ready. */
    private void readinessCard(LinearLayout page) {
        boolean loc = hasLocationPermission();
        boolean notif = hasNotificationPermission();
        boolean fsi = canUseFullScreenIntent();
        PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
        boolean batt = pm.isIgnoringBatteryOptimizations(getPackageName());
        boolean allReady = loc && notif && fsi && batt;
        if (allReady) {
            LinearLayout c = card(page);
            c.addView(label("\u2713 Ready to wake you", 15, true, cGood));
            return;
        }
        LinearLayout c = card(page);
        c.addView(label("Wake readiness", 16, true, cInk));
        StringBuilder sb = new StringBuilder();
        sb.append(loc ? "\u2713 Location" : "\u2717 Location off");
        if (loc && !hasFineLocation()) {
            sb.append(" (approximate only)");
        }
        sb.append("\n").append(notif ? "\u2713 Notifications"
                : "\u2717 Notifications off");
        sb.append("\n").append(fsi
                ? "\u2713 Full-screen wake screen"
                : "\u2717 Full-screen wake screen not allowed "
                        + "\u2014 the alarm may only show as a "
                        + "notification");
        sb.append("\n").append(batt ? "\u2713 Battery unrestricted"
                : "\u2717 Battery may put Wake to sleep");
        TextView body = label(sb.toString(), 14, false, cInkSoft);
        body.setPadding(0, dp(4), 0, 0);
        c.addView(body);
        if (!loc || !notif) {
            TextView b = softButton(c, "Allow permissions");
            b.setOnClickListener(v -> {
                haptic(v);
                if (!loc && !shouldShowRequestPermissionRationale(
                        Manifest.permission.ACCESS_FINE_LOCATION)
                        && store.onboarded()) {
                    openAppSettings();
                } else {
                    ensurePermissions();
                }
            });
        }
        if (!fsi) {
            TextView b = softButton(c,
                    "Allow full-screen wake screen");
            b.setOnClickListener(v -> {
                haptic(v);
                try {
                    Intent i = new Intent(Settings
                            .ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT);
                    i.setData(Uri.parse("package:" + getPackageName()));
                    startActivity(i);
                } catch (Exception e) {
                    openAppSettings();
                }
            });
        }
        if (!batt) {
            TextView b = softButton(c, "Allow unrestricted battery");
            b.setOnClickListener(v -> {
                haptic(v);
                Intent i = new Intent(Settings
                        .ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS);
                i.setData(Uri.parse("package:" + getPackageName()));
                try { startActivity(i); }
                catch (Exception e) {
                    try {
                        startActivity(new Intent(Settings
                                .ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
                    } catch (Exception ignored) {}
                }
            });
        }
    }

    // ------------------------------------------------------------ places

    private void buildPlaces(LinearLayout page) {
        headerWithHelp(page, "Wake by CJVFX");
        LinearLayout hero = card(page);
        mascot = new MiniMascotView(this);
        mascot.setMood(TripState.get().active
                ? MiniMascotView.Mood.TRIP : MiniMascotView.Mood.IDLE);
        hero.addView(mascot, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(64)));
        // Main action, one tap: view the running trip, start to
        // the last place, or add the first place.
        Store.Place last = store.lastPlace();
        int action = GuideLogic.nextAction(TripState.get().active,
                store.places().size(), last != null);
        String actionName = TripState.get().active
                ? TripState.get().placeName
                : last != null ? last.name : null;
        TextView main = primaryButton(hero,
                GuideLogic.nextLabel(action, actionName));
        main.setOnClickListener(v -> {
            haptic(v);
            if (action == GuideLogic.VIEW_TRIP) showTab(1);
            else if (action == GuideLogic.START_LAST_PLACE
                    && last != null) startTrip(last);
            else if (action == GuideLogic.ADD_FIRST_PLACE) {
                showAddPlace();
            } else {
                toast("Pick a place below to start your trip.");
            }
        });
        sectionTitle(page, "Your places", null);
        placesHost = new LinearLayout(this);
        placesHost.setOrientation(LinearLayout.VERTICAL);
        page.addView(placesHost);
        refreshPlaces();

        if (!store.places().isEmpty()) {
            TextView add = softButton(page, "Add another place");
            add.setOnClickListener(v -> {
                haptic(v);
                showAddPlace();
            });
        }
        savedRoutesSection(page);
        weatherCard(expandable(page, "Weather at your stop", false));
    }

    /** Weather at your stop: cache-first display, fetched only
     *  on tap (Open-Meteo, online-only). Trips never need it. */
    private void weatherCard(LinearLayout page) {
        LinearLayout c = card(page);
        TextView body = label("", 14, false, cInkSoft);
        body.setPadding(0, dp(4), 0, 0);
        c.addView(body);
        WeatherLogic.Weather cached = store.cachedWeather();
        if (cached != null) {
            body.setText(cached.label()
                    + (cached.placeName.isEmpty() ? ""
                            : " at " + cached.placeName)
                    + " \u00B7 cached "
                    + WeatherLogic.ageLabel(cached.fetchedAtMs,
                            System.currentTimeMillis()));
        } else {
            body.setText("Not checked yet.");
        }
        TextView btn = softButton(c, cached == null
                ? "Check weather" : "Refresh weather");
        btn.setOnClickListener(v -> {
            haptic(v);
            Store.Place target = TripState.get().active
                    ? store.placeById(TripState.get().placeId)
                    : store.lastPlace();
            if (target == null) {
                toast("Save a place first, then weather can "
                        + "check your stop.");
                return;
            }
            body.setText("Checking weather\u2026");
            bg.execute(() -> {
                WeatherLogic.Weather w = fetchWeather(target);
                runOnUiThread(() -> {
                    if (w != null) {
                        store.saveWeather(w);
                        body.setText(w.label() + " at "
                                + target.name + " \u00B7 just now");
                    } else {
                        WeatherLogic.Weather old =
                                store.cachedWeather();
                        body.setText(old != null
                                ? old.label() + " at "
                                        + old.placeName
                                        + " \u00B7 cached "
                                        + WeatherLogic.ageLabel(
                                                old.fetchedAtMs,
                                                System.currentTimeMillis())
                                        + " (no connection to refresh)"
                                : "No connection \u2014 weather "
                                        + "needs internet once. "
                                        + "Your trip still works "
                                        + "offline.");
                    }
                });
            });
        });
    }

    private WeatherLogic.Weather fetchWeather(Store.Place target) {
        try {
            HttpURLConnection conn = (HttpURLConnection) new URL(
                    WeatherLogic.urlFor(target.lat, target.lon))
                    .openConnection();
            conn.setRequestProperty("User-Agent",
                    OfflineMaps.USER_AGENT);
            conn.setConnectTimeout(8000);
            conn.setReadTimeout(8000);
            if (conn.getResponseCode() != 200) return null;
            StringBuilder sb = new StringBuilder();
            try (BufferedReader br = new BufferedReader(
                    new InputStreamReader(conn.getInputStream()))) {
                String line;
                while ((line = br.readLine()) != null) sb.append(line);
            }
            WeatherLogic.Weather w = WeatherLogic.parse(
                    sb.toString(), System.currentTimeMillis());
            if (w != null) w.placeName = target.name;
            return w;
        } catch (Exception e) {
            return null;
        }
    }

    /** Saved routes: road routes kept on the phone, offline. */
    private void savedRoutesSection(LinearLayout page) {
        List<Store.SavedRoute> routes = store.savedRoutes();
        LinearLayout body = expandable(page,
                "Saved routes" + (routes.isEmpty() ? ""
                        : " (" + routes.size() + ")"),
                !routes.isEmpty());
        if (routes.isEmpty()) {
            LinearLayout c = card(body);
            c.addView(label("No saved routes yet \u2014 save one "
                    + "from the Trip tab during a trip.", 14, false,
                    cInkSoft));
            return;
        }
        for (Store.SavedRoute r : routes) {
            LinearLayout c = card(body);
            c.addView(label(r.name, 16, true, cInk));
            TextView sub = label("To " + r.placeName
                    + (r.distanceM > 0 ? " \u00B7 "
                            + Geo.formatDistance(r.distanceM)
                            + " by road" : "")
                    + " \u00B7 saved "
                    + Friendly.formatWhen(r.savedAt),
                    13, false, cInkSoft);
            sub.setPadding(0, dp(2), 0, 0);
            c.addView(sub);
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            TextView start = smallButton(row, "Start trip");
            start.setBackground(rounded(cAccent, 14));
            start.setTextColor(android.graphics.Color.WHITE);
            start.setOnClickListener(v -> {
                haptic(v);
                Store.Place place = store.placeById(r.placeId);
                if (place == null) {
                    toast("That place was deleted. Save it again "
                            + "to use this route.");
                } else {
                    try {
                        getSharedPreferences("wake_route",
                                Context.MODE_PRIVATE).edit()
                                .putString(RouteLogic.cacheKeyFor(
                                        r.destLat, r.destLon),
                                        r.encodedRoute).apply();
                    } catch (Exception ignored) {}
                    startTrip(place);
                }
            });
            TextView steps = smallButton(row, "Steps");
            steps.setOnClickListener(v -> {
                haptic(v);
                showSavedRouteSteps(r);
            });
            TextView del = smallButton(row, "Delete");
            del.setTextColor(cError);
            del.setOnClickListener(v -> {
                haptic(v);
                store.deleteSavedRoute(r.id);
                showTab(0);
            });
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            rlp.topMargin = dp(8);
            c.addView(row, rlp);
        }
    }

    private void showSavedRouteSteps(Store.SavedRoute r) {
        RouteLogic.Route route = RouteLogic.decode(r.encodedRoute);
        if (route == null || route.steps.isEmpty()) {
            toast("No steps saved for this route.");
            return;
        }
        StringBuilder sb = new StringBuilder();
        sb.append(TripLogic.rideModeNote(store.rideMode()))
                .append("\n\n");
        for (RouteLogic.Step step : route.steps) {
            sb.append("\u2022 ").append(NavLogic.instruction(step));
            if (step.distanceM > 0
                    && !"arrive".equals(step.type)) {
                sb.append(" (").append(
                        Geo.formatDistance(step.distanceM))
                        .append(")");
            }
            sb.append("\n");
        }
        ScrollView scroll = dialogScroll();
        TextView body = label(sb.toString(), 15, false, cInk);
        body.setPadding(dp(22), dp(10), dp(22), dp(10));
        scroll.addView(body);
        showDialog(new AlertDialog.Builder(this)
                .setTitle(r.name)
                .setView(scroll)
                .setPositiveButton("Close", null)
                );
    }

    private void saveCurrentRoute() {
        TripState st = TripState.get();
        if (currentRoute == null) {
            toast("No road route yet \u2014 it can be saved "
                    + "once the violet road line appears. "
                    + "Offline, a cached route can be saved too.");
            return;
        }
        Store.Place place = store.placeById(st.placeId);
        String name = "Route to " + st.placeName;
        Store.SavedRoute r = new Store.SavedRoute();
        r.id = System.currentTimeMillis();
        r.name = name;
        r.placeId = st.placeId;
        r.placeName = st.placeName;
        r.destLat = currentRoute.destLat;
        r.destLon = currentRoute.destLon;
        r.distanceM = currentRoute.distanceM;
        r.savedAt = System.currentTimeMillis();
        r.encodedRoute = RouteLogic.encode(currentRoute);
        store.addSavedRoute(r);
        toast("Saved \u2014 find it under Places \u2192 "
                + "Saved routes. Works offline.");
    }

    private void refreshPlaces() {
        if (placesHost == null) return;
        placesHost.removeAllViews();
        List<Store.Place> places = store.places();
        if (places.isEmpty()) {
            LinearLayout c = card(placesHost);
            c.addView(label("No places yet", 16, true, cInk));
            TextView cta = primaryButton(c, "Add your first place");
            cta.setOnClickListener(v -> {
                haptic(v);
                showAddPlace();
            });
            return;
        }
        for (Store.Place p : places) {
            LinearLayout c = card(placesHost);
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout texts = new LinearLayout(this);
            texts.setOrientation(LinearLayout.VERTICAL);
            texts.addView(label(p.name, 17, true, cInk));
            texts.addView(label("Wake within "
                    + Geo.formatDistance(p.radiusM),
                    13, false, cInkSoft));
            row.addView(texts, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            TextView edit = label("Edit", 15, true, cAccent);
            edit.setPadding(dp(10), dp(8), dp(2), dp(8));
            edit.setOnClickListener(v -> showEditPlace(p));
            row.addView(edit);
            c.addView(row);
            boolean running = TripState.get().active
                    && TripState.get().placeId == p.id;
            LinearLayout actRow = new LinearLayout(this);
            actRow.setOrientation(LinearLayout.HORIZONTAL);
            TextView start = smallButton(actRow, running
                    ? "Trip running \u2014 view" : "Start trip");
            start.setBackground(rounded(running ? cGood : cAccent, 14));
            start.setTextColor(android.graphics.Color.WHITE);
            start.setOnClickListener(v -> {
                if (running) showTab(1);
                else startTrip(p);
            });
            TextView offline = smallButton(actRow, "Offline map");
            offline.setOnClickListener(v ->
                    confirmOfflineDownload(p.id, p.name, p.lat, p.lon));
            LinearLayout.LayoutParams arp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            arp.topMargin = dp(8);
            c.addView(actRow, arp);
            bg.execute(() -> {
                OfflineMaps.Coverage cov =
                        offlineMaps.coverage(p.id, p.lat, p.lon);
                runOnUiThread(() -> {
                    if (cov.complete()) {
                        offline.setText("Offline map \u2713");
                    } else if (cov.presentTiles > 0) {
                        offline.setText("Offline map "
                                + cov.presentTiles + "/"
                                + cov.totalTiles);
                    }
                });
            });
        }
    }

    private void startTrip(Store.Place p) {
        haptic(pageHost);
        withLocation(() -> {
            ensurePermissions();
            TripService.start(this, p.id);
            showTab(1);
            toast("Trip started. Sleep well \u2014 we will wake you near "
                    + p.name + ".");
        });
    }

    private void showAddPlace() {
        String[] options = {
                "Save my current location",
                "Pin on the map",
                "Search by place name"};
        showDialog(new AlertDialog.Builder(this)
                .setTitle("Add a place")
                .setItems(options, (d, which) -> {
                    if (which == 0) addFromCurrentLocation();
                    else if (which == 1) showMapPicker(null);
                    else showSearchPlace();
                })
                );
    }

    private void addFromCurrentLocation() {
        withLocation(() -> {
            toast("Getting your location\u2026");
            LocationManager lm = (LocationManager)
                    getSystemService(LOCATION_SERVICE);
            try {
                lm.requestSingleUpdate(LocationManager.GPS_PROVIDER,
                        loc -> runOnUiThread(() ->
                                showPlaceForm(null, loc.getLatitude(),
                                        loc.getLongitude())),
                        getMainLooper());
                // Fall back to last known if GPS is slow.
                Location last = lm.getLastKnownLocation(
                        LocationManager.GPS_PROVIDER);
                if (last == null) last = lm.getLastKnownLocation(
                        LocationManager.NETWORK_PROVIDER);
                if (last != null
                        && System.currentTimeMillis() - last.getTime() < 120000) {
                    showPlaceForm(null, last.getLatitude(), last.getLongitude());
                }
            } catch (SecurityException e) {
                toast("Location permission is needed for this.");
            } catch (IllegalArgumentException e) {
                toast("This phone has no GPS provider. Pin the "
                        + "place on the map instead.");
            }
        });
    }

    private void showSearchPlace() {
        EditText input = new EditText(this);
        input.setHint("e.g. Bestlink College, Quezon City");
        input.setSingleLine(true);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(22), dp(8), dp(22), 0);
        box.addView(input);
        box.addView(label("Search uses OpenStreetMap and needs "
                + "internet once, while saving.", 13, false, cInkSoft));
        showDialog(new AlertDialog.Builder(this)
                .setTitle("Search by place name")
                .setView(wrapDialogBox(box))
                .setPositiveButton("Search", (d, w) -> {
                    String q = input.getText().toString().trim();
                    if (!q.isEmpty()) searchPlace(q);
                })
                .setNegativeButton("Cancel", null)
                );
    }

    private void searchPlace(String query) {
        toast("Searching\u2026");
        bg.execute(() -> {
            try {
                String url = "https://nominatim.openstreetmap.org/search"
                        + "?format=json&limit=6&q="
                        + URLEncoder.encode(query, "UTF-8");
                HttpURLConnection conn = (HttpURLConnection)
                        new URL(url).openConnection();
                conn.setRequestProperty("User-Agent",
                        OfflineMaps.USER_AGENT);
                conn.setConnectTimeout(8000);
                conn.setReadTimeout(8000);
                StringBuilder sb = new StringBuilder();
                try (BufferedReader br = new BufferedReader(
                        new InputStreamReader(conn.getInputStream()))) {
                    String line;
                    while ((line = br.readLine()) != null) sb.append(line);
                }
                JSONArray arr = new JSONArray(sb.toString());
                runOnUiThread(() -> {
                    if (arr.length() == 0) {
                        toast("No place found. Try adding the city, "
                                + "or pin it on the map.");
                        return;
                    }
                    String[] names = new String[arr.length()];
                    double[] lats = new double[arr.length()];
                    double[] lons = new double[arr.length()];
                    for (int i = 0; i < arr.length(); i++) {
                        JSONObject o = arr.optJSONObject(i);
                        names[i] = o.optString("display_name");
                        lats[i] = o.optDouble("lat");
                        lons[i] = o.optDouble("lon");
                    }
                    showDialog(new AlertDialog.Builder(this)
                            .setTitle("Choose the place")
                            .setItems(names, (d, which) ->
                                    showPlaceForm(null, lats[which],
                                            lons[which]))
                            );
                });
            } catch (Exception e) {
                runOnUiThread(() -> toast("Search failed \u2014 check "
                        + "your internet, or pin the place on the map."));
            }
        });
    }

    private void showMapPicker(Store.Place existing) {
        FrameLayout overlay = new FrameLayout(this);
        overlay.setBackgroundColor(cBg);
        MapView map = new MapView(this, dark);
        map.setAccentColor(cAccent);
        map.setRadiusM(existing != null ? existing.radiusM
                : store.defaultRadius());
        if (existing != null) map.centerOn(existing.lat, existing.lon, 16);
        overlay.addView(map, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.VERTICAL);
        top.setBackground(rounded(cSurface, 18));
        top.setPadding(dp(16), dp(12), dp(16), dp(12));
        top.addView(label("Drag the map so the pin sits on your stop",
                16, true, cInk));
        TextView coords = label("", 13, false, cInkSoft);
        top.addView(coords);
        FrameLayout.LayoutParams topLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        topLp.setMargins(dp(14), dp(14), dp(14), 0);
        overlay.addView(top, topLp);
        map.setListener((lat, lon) -> coords.setText(String.format(
                Locale.US, "%.5f, %.5f", lat, lon)));
        coords.setText(String.format(Locale.US, "%.5f, %.5f",
                map.centerLat(), map.centerLon()));

        LinearLayout bottom = new LinearLayout(this);
        bottom.setOrientation(LinearLayout.HORIZONTAL);
        TextView cancel = label("Cancel", 16, true, cAccent);
        cancel.setGravity(Gravity.CENTER);
        cancel.setBackground(rounded(cSurface, 16));
        cancel.setPadding(dp(16), dp(14), dp(16), dp(14));
        TextView use = label("Use this spot", 16, true, Color.WHITE);
        use.setGravity(Gravity.CENTER);
        use.setBackground(rounded(cAccent, 16));
        use.setPadding(dp(16), dp(14), dp(16), dp(14));
        LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        bl.rightMargin = dp(10);
        bottom.addView(cancel, bl);
        bottom.addView(use, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        FrameLayout.LayoutParams botLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        botLp.gravity = Gravity.BOTTOM;
        botLp.setMargins(dp(14), 0, dp(14), dp(18));
        overlay.addView(bottom, botLp);

        pageHost.addView(overlay, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        cancel.setOnClickListener(v -> pageHost.removeView(overlay));
        use.setOnClickListener(v -> {
            double lat = map.centerLat(), lon = map.centerLon();
            pageHost.removeView(overlay);
            showPlaceForm(existing, lat, lon);
        });
    }

    private void showEditPlace(Store.Place p) {
        String[] options = {"Rename / change radius",
                "Move pin on the map", "Download offline map",
                "Delete place"};
        showDialog(new AlertDialog.Builder(this)
                .setTitle(p.name)
                .setItems(options, (d, which) -> {
                    if (which == 0) showPlaceForm(p, p.lat, p.lon);
                    else if (which == 1) showMapPicker(p);
                    else if (which == 2) {
                        confirmOfflineDownload(p.id, p.name, p.lat, p.lon);
                    }
                    else showDialog(new AlertDialog.Builder(this)
                            .setTitle("Delete " + p.name + "?")
                            .setMessage("Trips to this place will no "
                                    + "longer be available.")
                            .setPositiveButton("Delete", (dd, w) -> {
                                List<Store.Place> list = store.places();
                                list.removeIf(x -> x.id == p.id);
                                store.savePlaces(list);
                                showTab(0);
                            })
                            .setNegativeButton("Cancel", null)
                            );
                })
                );
    }

    /** Name + radius form; existing==null creates a new place. */
    private void showPlaceForm(Store.Place existing, double lat, double lon) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(22), dp(8), dp(22), 0);
        EditText name = new EditText(this);
        name.setHint("Place name (e.g. School)");
        name.setSingleLine(true);
        if (existing != null) name.setText(existing.name);
        box.addView(name);
        box.addView(label(String.format(Locale.US,
                "Coordinates: %.5f, %.5f", lat, lon), 13, false, cInkSoft));

        double[] radius = {existing != null ? existing.radiusM
                : store.defaultRadius()};
        TextView radiusLabel = label("", 15, true, cInk);
        radiusLabel.setPadding(0, dp(14), 0, 0);
        box.addView(radiusLabel);
        Runnable updateLabel = () -> radiusLabel.setText(
                "Wake me within " + Geo.formatDistance(radius[0]));
        updateLabel.run();

        LinearLayout presets = new LinearLayout(this);
        presets.setOrientation(LinearLayout.HORIZONTAL);
        presets.setPadding(0, dp(8), 0, 0);
        SeekBar slider = new SeekBar(this);
        slider.setMax(4900);
        slider.setProgress((int) radius[0] - 100);
        for (double preset : new double[]{300, 500, 1000}) {
            TextView chip = label(Geo.formatDistance(preset), 14, true,
                    cAccent);
            chip.setGravity(Gravity.CENTER);
            chip.setBackground(rounded(cAccentSoft, 20));
            chip.setPadding(dp(14), dp(8), dp(14), dp(8));
            LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            cl.rightMargin = dp(8);
            presets.addView(chip, cl);
            chip.setOnClickListener(v -> {
                radius[0] = preset;
                slider.setProgress((int) preset - 100);
                updateLabel.run();
            });
        }
        box.addView(presets);
        slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int p,
                                                    boolean user) {
                radius[0] = Geo.clampRadius(p + 100);
                updateLabel.run();
            }
            @Override public void onStartTrackingTouch(SeekBar s) {}
            @Override public void onStopTrackingTouch(SeekBar s) {}
        });
        box.addView(slider);
        box.addView(label("Bigger radius wakes you earlier \u2014 good "
                + "for fast rides. " + TripLogic.rideModeName(
                        store.rideMode()) + " mode suggests about "
                + Geo.formatDistance(TripLogic
                        .rideModeSuggestedRadiusM(store.rideMode()))
                + ". Your saved radius is never changed for you.",
                13, false, cInkSoft));

        showDialog(new AlertDialog.Builder(this)
                .setTitle(existing == null ? "Save place" : "Edit place")
                .setView(wrapDialogBox(box))
                .setPositiveButton("Save", (d, w) -> {
                    String n = name.getText().toString().trim();
                    if (n.isEmpty()) n = "My stop";
                    List<Store.Place> list = store.places();
                    if (existing == null) {
                        list.add(new Store.Place(
                                System.currentTimeMillis(), n, lat, lon,
                                radius[0]));
                    } else {
                        for (Store.Place p : list) {
                            if (p.id == existing.id) {
                                p.name = n; p.lat = lat; p.lon = lon;
                                p.radiusM = radius[0];
                            }
                        }
                    }
                    store.savePlaces(list);
                    toast("Saved " + n + ".");
                    showTab(0);
                })
                .setNegativeButton("Cancel", null)
                );
    }

    // ------------------------------------------------------- offline maps

    /**
     * Show tile count + size estimate BEFORE downloading, then
     * confirm. Already-downloaded state is stated honestly.
     */
    private void confirmOfflineDownload(long placeId, String name,
                                        double lat, double lon) {
        toast("Checking offline map\u2026");
        bg.execute(() -> {
            OfflineMaps.Coverage cov =
                    offlineMaps.coverage(placeId, lat, lon);
            runOnUiThread(() -> {
                String state;
                if (cov.complete()) {
                    state = "Already downloaded: " + cov.totalTiles
                            + " tiles, "
                            + OfflineTiles.formatBytes(cov.presentBytes)
                            + (cov.downloadedAtMs > 0
                                    ? " ("
                                    + new SimpleDateFormat("MMM d, yyyy",
                                            Locale.US).format(
                                                    new Date(cov
                                                            .downloadedAtMs))
                                    + ")"
                                    : "")
                            + ". Downloading again only fills gaps.";
                } else if (cov.presentTiles > 0) {
                    state = "Partially downloaded: " + cov.presentTiles
                            + " of " + cov.totalTiles + " tiles ("
                            + OfflineTiles.formatBytes(cov.presentBytes)
                            + "). This finishes the rest.";
                } else {
                    state = "Not downloaded yet.";
                }
                long est = OfflineTiles.estimateBytes(cov.missingTiles());
                showDialog(new AlertDialog.Builder(this)
                        .setTitle("Offline map: " + name)
                        .setView(dialogBody(state + "\n\n"
                                + OfflineTiles.coverageSummary()
                                + "\nTiles: " + cov.totalTiles
                                + " total, " + cov.missingTiles()
                                + " to download"
                                + "\nEstimated download: about "
                                + OfflineTiles.formatBytes(est)
                                + " (actual size varies)"
                                + "\n\nDownloads slowly, one tile at "
                                + "a time, to respect OpenStreetMap. "
                                + "Wi-Fi is best. Map data \u00A9 "
                                + "OpenStreetMap contributors."))
                        .setPositiveButton(cov.complete()
                                ? "Check for gaps" : "Download",
                                (d, w) -> startOfflineDownload(
                                        placeId, name, lat, lon))
                        .setNegativeButton("Cancel", null)
                        );
            });
        });
    }

    private void startOfflineDownload(long placeId, String name,
                                      double lat, double lon) {
        if (MapDownloadService.running) {
            showMapDownloadDialog();
            return;
        }
        MapDownloadService.startPlace(this, placeId, name, lat, lon);
        showMapDownloadDialog();
    }

    /** Progress dialog mirroring MapDownloadService. Hiding it
     *  (Hide button, Back, outside tap) never cancels: the
     *  download keeps running and stays visible in its
     *  notification. Only "Cancel download" stops it. */
    private void showMapDownloadDialog() {
        if (mapDownloadDialog != null
                && mapDownloadDialog.isShowing()) return;
        final boolean region = MapDownloadService.isRegion;
        final String name = MapDownloadService.displayName;
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(0, dp(2), 0, 0);
        TextView status = label("Starting\u2026", 15, false, cInk);
        box.addView(status);
        ProgressBar bar = new ProgressBar(this, null,
                android.R.attr.progressBarStyleHorizontal);
        bar.setMax(100);
        bar.setProgressTintList(ColorStateList.valueOf(cAccent));
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(12));
        blp.topMargin = dp(12);
        box.addView(bar, blp);
        TextView hint = label("You can hide this and keep using "
                + "your phone \u2014 progress stays in the "
                + "notification.", 13, false, cInkSoft);
        hint.setPadding(0, dp(10), 0, 0);
        box.addView(hint);
        mapDownloadListener = new MapDownloadService.Listener() {
            @Override public void onProgress(int done, int total,
                                             long bytes) {
                bar.setProgress(total == 0 ? 0
                        : done * 100 / total);
                status.setText(done + " / " + total + " tiles \u00B7 "
                        + OfflineTiles.formatBytes(bytes));
            }
            @Override public void onFinished(OfflineMaps.Result r,
                                             String n,
                                             boolean isRegion) {
                MapDownloadService.consumeFinished();
                if (mapDownloadDialog != null) {
                    mapDownloadDialog.dismiss();
                }
                toastMapDownloadResult(r, n, isRegion);
                showTab(isRegion ? 3 : currentTab);
            }
        };
        MapDownloadService.setListener(mapDownloadListener);
        mapDownloadDialog = WakeDialog.show(this,
                region ? "Downloading " + name
                        : "Downloading offline map",
                box,
                new WakeDialog.Button("Hide",
                        WakeDialog.Style.PRIMARY, null),
                new WakeDialog.Button("Cancel download",
                        WakeDialog.Style.DESTRUCTIVE,
                        () -> MapDownloadService.cancel(this)));
        mapDownloadDialog.setOnDismissListener(d -> {
            if (mapDownloadListener != null) {
                MapDownloadService.clearListener(
                        mapDownloadListener);
                mapDownloadListener = null;
            }
            mapDownloadDialog = null;
        });
        // Show the current numbers right away (reopen case).
        mapDownloadListener.onProgress(MapDownloadService.done,
                MapDownloadService.total, MapDownloadService.bytes);
    }

    private void toastMapDownloadResult(OfflineMaps.Result r,
                                        String name,
                                        boolean region) {
        if (r.cancelled) {
            toast(region
                    ? "Download cancelled. Tiles already saved "
                            + "stay; tap Download to resume."
                    : "Download cancelled. Tiles already saved "
                            + "stay on your phone.");
        } else if (r.failed > 0) {
            toast("Downloaded " + r.downloaded + " tiles; "
                    + r.failed + " failed (offline?). "
                    + "Tap again to finish.");
        } else if (region) {
            toast(name + " map ready: "
                    + OfflineTiles.formatBytes(r.bytes)
                    + ". It now works offline.");
        } else {
            toast("Offline map for " + name + " ready: "
                    + OfflineTiles.formatBytes(r.bytes)
                    + ". The trip map now works offline there.");
        }
    }

    private void confirmDeleteOffline(long placeId, String name,
                                      double lat, double lon) {
        showDialog(new AlertDialog.Builder(this)
                .setTitle("Delete offline map?")
                .setMessage("Remove downloaded tiles for " + name
                        + "? Tiles shared with other downloaded "
                        + "places are kept.")
                .setPositiveButton("Delete", (d, w) -> bg.execute(() -> {
                    long freed = offlineMaps.deletePlace(placeId, lat, lon,
                            offlineMaps.otherManifestCenters(placeId,
                                    store.places()));
                    runOnUiThread(() -> {
                        toast("Freed " + OfflineTiles.formatBytes(freed)
                                + ".");
                        showTab(currentTab);
                    });
                }))
                .setNegativeButton("Cancel", null)
                );
    }

    private void downloadAroundMe() {
        withLocation(() -> {
            double[] lk = lastKnownLatLon();
            if (lk != null) {
                confirmOfflineDownload(OfflineMaps.CURRENT_AREA_ID,
                        "Current area", lk[0], lk[1]);
                return;
            }
            toast("Getting your location\u2026");
            try {
                LocationManager lm = (LocationManager)
                        getSystemService(LOCATION_SERVICE);
                lm.requestSingleUpdate(LocationManager.GPS_PROVIDER,
                        loc -> runOnUiThread(() ->
                                confirmOfflineDownload(
                                        OfflineMaps.CURRENT_AREA_ID,
                                        "Current area",
                                        loc.getLatitude(),
                                        loc.getLongitude())),
                        getMainLooper());
            } catch (SecurityException e) {
                toast("Location permission is needed for this.");
            }
        });
    }


    /** Region pack rows: name, estimate/state, download/delete. */
    private void loadRegionRows(LinearLayout rows) {
        rows.removeAllViews();
        rows.addView(label("Checking regions\u2026", 14, false,
                cInkSoft));
        bg.execute(() -> {
            List<String> lines = new ArrayList<>();
            List<Regions.Region> regs = new ArrayList<>();
            List<Boolean> hasData = new ArrayList<>();
            for (Regions.Region r : Regions.ALL) {
                OfflineMaps.Coverage cov =
                        offlineMaps.regionCoverage(r);
                String state;
                if (cov.complete()) {
                    state = "downloaded \u00B7 "
                            + OfflineTiles.formatBytes(
                                    cov.presentBytes);
                } else if (cov.presentTiles > 0) {
                    state = cov.presentTiles + "/"
                            + cov.totalTiles + " tiles \u00B7 "
                            + OfflineTiles.formatBytes(
                                    cov.presentBytes);
                } else {
                    state = "about " + OfflineTiles.formatBytes(
                            OfflineTiles.estimateBytes(
                                    cov.totalTiles));
                }
                lines.add(r.name + "\n" + cov.totalTiles
                        + " tiles \u00B7 zooms "
                        + Regions.MIN_ZOOM + "\u2013" + r.maxZoom
                        + " \u00B7 " + state);
                regs.add(r);
                hasData.add(cov.presentTiles > 0);
            }
            runOnUiThread(() -> {
                rows.removeAllViews();
                TextView note = label("Region packs cover a whole "
                        + "region at overview-to-town detail. "
                        + "For street detail at your stop, also "
                        + "download that place's map above.",
                        13, false, cInkSoft);
                note.setPadding(0, dp(4), 0, dp(4));
                rows.addView(note);
                for (int i = 0; i < regs.size(); i++) {
                    final Regions.Region r = regs.get(i);
                    LinearLayout row = new LinearLayout(this);
                    row.setOrientation(LinearLayout.HORIZONTAL);
                    row.setGravity(Gravity.CENTER_VERTICAL);
                    row.setPadding(0, dp(6), 0, dp(6));
                    row.addView(label(lines.get(i), 14, false, cInk),
                            new LinearLayout.LayoutParams(0,
                                    ViewGroup.LayoutParams.WRAP_CONTENT,
                                    1f));
                    TextView dl = label("Download", 14, true,
                            0xFF2563EB);
                    dl.setPadding(dp(10), dp(6), dp(4), dp(6));
                    dl.setOnClickListener(v ->
                            confirmRegionDownload(r));
                    row.addView(dl);
                    if (hasData.get(i)) {
                        TextView del = label("Delete", 14, true,
                                cError);
                        del.setPadding(dp(6), dp(6), dp(2), dp(6));
                        del.setOnClickListener(v ->
                                confirmDeleteRegion(r));
                        row.addView(del);
                    }
                    rows.addView(row);
                }
            });
        });
    }

    private void confirmRegionDownload(Regions.Region r) {
        toast("Checking " + r.name + "\u2026");
        bg.execute(() -> {
            OfflineMaps.Coverage cov =
                    offlineMaps.regionCoverage(r);
            runOnUiThread(() -> {
                String state;
                if (cov.complete()) {
                    state = "Already downloaded: " + cov.totalTiles
                            + " tiles, "
                            + OfflineTiles.formatBytes(
                                    cov.presentBytes)
                            + ". Downloading again only fills gaps.";
                } else if (cov.presentTiles > 0) {
                    state = "Partially downloaded: "
                            + cov.presentTiles + " of "
                            + cov.totalTiles + " tiles. "
                            + "This resumes the rest.";
                } else {
                    state = "Not downloaded yet.";
                }
                long est = OfflineTiles.estimateBytes(
                        cov.missingTiles());
                String warn = cov.missingTiles()
                        > Regions.BIG_PACK_TILES
                        ? "\n\nThis is a big pack. It can take "
                                + "a long while and uses real "
                                + "storage \u2014 Wi-Fi and a "
                                + "charger are strongly "
                                + "recommended. You can cancel "
                                + "and resume anytime."
                        : "";
                showDialog(new AlertDialog.Builder(this)
                        .setTitle("Region map: " + r.name)
                        .setView(dialogBody(state + "\n\n"
                                + Regions.summary(r)
                                + "\nTiles: " + cov.totalTiles
                                + " total, " + cov.missingTiles()
                                + " to download"
                                + "\nEstimated download: about "
                                + OfflineTiles.formatBytes(est)
                                + " (actual size varies)"
                                + "\nEstimated time: about "
                                + Math.max(1, cov.missingTiles()
                                        * 35 / 6000)
                                + " min on Wi-Fi"
                                + warn
                                + "\n\nDownloads slowly, one "
                                + "tile at a time, to respect "
                                + "OpenStreetMap. Map data "
                                + "\u00A9 OpenStreetMap "
                                + "contributors."))
                        .setPositiveButton(cov.complete()
                                ? "Check for gaps" : "Download",
                                (d, w) -> startRegionDownload(r))
                        .setNegativeButton("Cancel", null)
                        );
            });
        });
    }

    private void startRegionDownload(Regions.Region r) {
        if (MapDownloadService.running) {
            showMapDownloadDialog();
            return;
        }
        MapDownloadService.startRegion(this, r.code, r.name);
        showMapDownloadDialog();
    }

    private void confirmDeleteRegion(Regions.Region r) {
        showDialog(new AlertDialog.Builder(this)
                .setTitle("Delete region map?")
                .setMessage("Remove downloaded tiles for "
                        + r.name + "? Tiles shared with other "
                        + "downloaded regions or places are kept.")
                .setPositiveButton("Delete", (d, w) ->
                        bg.execute(() -> {
                            long freed = offlineMaps.deleteRegion(
                                    r, store.places());
                            runOnUiThread(() -> {
                                toast("Freed "
                                        + OfflineTiles.formatBytes(
                                                freed) + ".");
                                showTab(3);
                            });
                        }))
                .setNegativeButton("Cancel", null)
                );
    }

    /** Settings card: storage total, per-place size + delete. */
    private void offlineCard(LinearLayout page) {
        LinearLayout c = card(page);
        TextView sub = label(OfflineTiles.coverageSummary(),
                13, false, cInkSoft);
        sub.setPadding(0, dp(3), 0, dp(6));
        c.addView(sub);
        TextView total = label("Checking storage\u2026", 15, true, cInk);
        c.addView(total);
        LinearLayout rows = new LinearLayout(this);
        rows.setOrientation(LinearLayout.VERTICAL);
        c.addView(rows);
        TextView around = softButton(c, "Download map around me");
        around.setOnClickListener(v -> downloadAroundMe());
        TextView byRegion = softButton(c,
                "Download maps by region (Philippines)");
        LinearLayout regionRows = new LinearLayout(this);
        regionRows.setOrientation(LinearLayout.VERTICAL);
        regionRows.setVisibility(View.GONE);
        c.addView(regionRows);
        boolean[] regionsOpen = {false};
        byRegion.setOnClickListener(v -> {
            regionsOpen[0] = !regionsOpen[0];
            regionRows.setVisibility(regionsOpen[0]
                    ? View.VISIBLE : View.GONE);
            if (regionsOpen[0]) loadRegionRows(regionRows);
        });
        TextView deleteAll = softButton(c, "Delete all offline maps");
        deleteAll.setTextColor(cError);
        deleteAll.setOnClickListener(v -> showDialog(new AlertDialog.Builder(this)
                .setTitle("Delete all offline maps?")
                .setMessage("Every downloaded and cached map tile "
                        + "will be removed. Places and trips stay.")
                .setPositiveButton("Delete all", (d, w) ->
                        bg.execute(() -> {
                            long freed = offlineMaps.deleteAll();
                            runOnUiThread(() -> {
                                toast("Freed "
                                        + OfflineTiles.formatBytes(freed)
                                        + ".");
                                showTab(3);
                            });
                        }))
                .setNegativeButton("Cancel", null)
                ));
        bg.execute(() -> {
            long totalBytes = offlineMaps.totalBytes();
            int files = offlineMaps.totalTileFiles();
            List<Store.Place> places = store.places();
            List<String> lines = new ArrayList<>();
            List<long[]> ids = new ArrayList<>();
            List<double[]> centers = new ArrayList<>();
            for (Store.Place p : places) {
                OfflineMaps.Coverage cov =
                        offlineMaps.coverage(p.id, p.lat, p.lon);
                lines.add(p.name + " \u00B7 "
                        + (cov.complete() ? "downloaded"
                                : cov.presentTiles > 0
                                        ? cov.presentTiles + "/"
                                                + cov.totalTiles + " tiles"
                                        : "not downloaded")
                        + " \u00B7 "
                        + OfflineTiles.formatBytes(cov.presentBytes));
                ids.add(new long[]{p.id});
                centers.add(new double[]{p.lat, p.lon});
            }
            double[] cur = offlineMaps.currentAreaCenter();
            if (cur != null) {
                OfflineMaps.Coverage cov = offlineMaps.coverage(
                        OfflineMaps.CURRENT_AREA_ID, cur[0], cur[1]);
                lines.add("Current area \u00B7 "
                        + (cov.complete() ? "downloaded"
                                : cov.presentTiles + "/"
                                        + cov.totalTiles + " tiles")
                        + " \u00B7 "
                        + OfflineTiles.formatBytes(cov.presentBytes));
                ids.add(new long[]{OfflineMaps.CURRENT_AREA_ID});
                centers.add(cur);
            }
            runOnUiThread(() -> {
                total.setText("Storage used: "
                        + OfflineTiles.formatBytes(totalBytes)
                        + " (" + files + " tiles)");
                for (int i = 0; i < lines.size(); i++) {
                    final long pid = ids.get(i)[0];
                    final double[] center = centers.get(i);
                    final String line = lines.get(i);
                    LinearLayout row = new LinearLayout(this);
                    row.setOrientation(LinearLayout.HORIZONTAL);
                    row.setGravity(Gravity.CENTER_VERTICAL);
                    row.setPadding(0, dp(6), 0, dp(6));
                    row.addView(label(line, 14, false, cInk),
                            new LinearLayout.LayoutParams(0,
                                    ViewGroup.LayoutParams.WRAP_CONTENT,
                                    1f));
                    TextView del = label("Delete", 14, true, cError);
                    del.setPadding(dp(10), dp(6), dp(2), dp(6));
                    String nm = line.split(" \u00B7 ")[0];
                    del.setOnClickListener(v -> confirmDeleteOffline(
                            pid, nm, center[0], center[1]));
                    row.addView(del);
                    rows.addView(row);
                }
                if (lines.isEmpty()) {
                    rows.addView(label("No saved places yet.",
                            14, false, cInkSoft));
                }
            });
        });
    }

    // ------------------------------------------------------------ trip

    private void buildTrip(LinearLayout page) {
        header(page, "Trip", TripState.get().active
                ? "Trip running \u2014 you can lock your phone."
                : null);
        LinearLayout c = card(page);
        mascot = new MiniMascotView(this);
        c.addView(mascot, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(56)));
        tripStatus = label("", 16, false, cInk);
        tripStatus.setGravity(Gravity.CENTER);
        tripStatus.setPadding(dp(8), dp(2), dp(8), dp(2));
        c.addView(tripStatus);
        // Live stats: distance / speed / ETA ("--" when unknown)
        LinearLayout stats = new LinearLayout(this);
        stats.setOrientation(LinearLayout.HORIZONTAL);
        stats.setPadding(0, dp(4), 0, 0);
        tripDistVal = statColumn(stats, "Distance");
        tripSpeedVal = statColumn(stats, "Speed");
        tripEtaVal = statColumn(stats, "ETA");
        c.addView(stats);
        // "Getting close" progress, start distance -> wake radius
        tripProgressLabel = label("Getting close", 13, true, cInkSoft);
        tripProgressLabel.setPadding(dp(2), dp(8), 0, dp(3));
        c.addView(tripProgressLabel);
        tripProgress = new ProgressBar(this, null,
                android.R.attr.progressBarStyleHorizontal);
        tripProgress.setMax(100);
        tripProgress.setProgress(0);
        tripProgress.setProgressTintList(
                ColorStateList.valueOf(cAccent));
        tripProgress.setProgressBackgroundTintList(ColorStateList
                .valueOf(dark ? 0xFF2C2C2E : 0xFFE5E0F5));
        c.addView(tripProgress, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(10)));
        tripUiActive = TripState.get().active;
        buildTripMap(page);
        refreshTrip();

        TripState st = TripState.get();
        if (st.active) {
            LinearLayout actRow = new LinearLayout(this);
            actRow.setOrientation(LinearLayout.HORIZONTAL);
            TextView floatBtn = smallButton(actRow, "Floating window");
            floatBtn.setOnClickListener(v -> enterPip(true));
            TextView saveRoute = smallButton(actRow, "Save this route");
            saveRoute.setOnClickListener(v -> {
                haptic(v);
                saveCurrentRoute();
            });
            LinearLayout.LayoutParams arp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            arp.topMargin = dp(8);
            page.addView(actRow, arp);
            TextView cancel = softButton(page, "Cancel trip");
            cancel.setTextColor(cError);
            cancel.setOnClickListener(v -> showDialog(new AlertDialog.Builder(this)
                    .setTitle("Cancel this trip?")
                    .setMessage("You will not be woken at "
                            + st.placeName + ".")
                    .setPositiveButton("Cancel trip", (d, w) -> {
                        TripService.send(this, TripService.ACTION_STOP);
                        showTab(0);
                    })
                    .setNegativeButton("Keep trip", null)
                    ));
        } else {
            Store.Place last = store.lastPlace();
            int act = GuideLogic.nextAction(false,
                    store.places().size(), last != null);
            TextView go = primaryButton(page, GuideLogic.nextLabel(
                    act, last != null ? last.name : null));
            go.setOnClickListener(v -> {
                haptic(v);
                if (act == GuideLogic.START_LAST_PLACE
                        && last != null) startTrip(last);
                else if (act == GuideLogic.ADD_FIRST_PLACE) {
                    showAddPlace();
                } else {
                    showTab(0);
                }
            });
            if (act == GuideLogic.START_LAST_PLACE) {
                TextView other = softButton(page,
                        "Choose a different place");
                other.setOnClickListener(v -> {
                    haptic(v);
                    showTab(0);
                });
            }
        }
        readinessCard(page);
    }

    private TextView statColumn(LinearLayout row, String name) {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER);
        TextView value = label("--", 19, true, cInk);
        value.setGravity(Gravity.CENTER);
        col.addView(value);
        TextView cap = label(name, 12, false, cInkSoft);
        cap.setGravity(Gravity.CENTER);
        col.addView(cap);
        row.addView(col, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        return value;
    }

    /** Destination for the Trip map: active trip, else first place. */
    private Store.Place tripMapPlace() {
        TripState st = TripState.get();
        if (st.active) {
            Store.Place p = store.placeById(st.placeId);
            if (p != null) return p;
        }
        List<Store.Place> all = store.places();
        return all.isEmpty() ? null : all.get(0);
    }

    private double[] lastKnownLatLon() {
        if (!hasLocationPermission()) return null;
        try {
            LocationManager lm = (LocationManager)
                    getSystemService(LOCATION_SERVICE);
            Location loc = lm.getLastKnownLocation(
                    LocationManager.GPS_PROVIDER);
            if (loc == null) loc = lm.getLastKnownLocation(
                    LocationManager.NETWORK_PROVIDER);
            if (loc != null) return new double[]{
                    loc.getLatitude(), loc.getLongitude()};
        } catch (Exception ignored) {}
        return null;
    }

    private void seedMap(MapView map) {
        map.setAccentColor(cAccent);
        map.setNavigation(store.navigationView());
        map.setTilt(store.tiltView());
        map.setRouteListener((road, distM, durS, cached, route) -> {
            routeKnown = true;
            roadRoute = road;
            roadDistanceM = distM;
            roadDurationS = durS;
            routeCached = cached;
            if (route != null
                    && route.fetchedAtMs != currentRouteFetchedAt) {
                // New (or rerouted) route: restart turn progression.
                currentRouteFetchedAt = route.fetchedAtMs;
                navStepIndex = -1;
                announcer.reset();
            }
            currentRoute = road ? route : null;
            paintRouteLabels();
            refreshTripEta();
            updateNav();
        });
        Store.Place p = tripMapPlace();
        if (p != null) map.setTripMarkers(p.lat, p.lon, p.radiusM);
        else map.setTripMarkers(Double.NaN, Double.NaN, 500);
        TripState st = TripState.get();
        if (!Double.isNaN(st.userLat)) {
            navUserLat = st.userLat; navUserLon = st.userLon;
            map.setUserLocation(st.userLat, st.userLon);
        } else {
            double[] lk = lastKnownLatLon();
            if (lk != null) {
                navUserLat = lk[0]; navUserLon = lk[1];
                map.setUserLocation(lk[0], lk[1]);
            } else if (p != null) map.centerOn(p.lat, p.lon, 15);
        }
        map.setBearing(st.bearingDeg, st.speedMps);
        map.setAccuracy(st.accuracyM);
        map.fitTrip();
    }

    private void buildTripMap(LinearLayout page) {
        tripNavBanner = buildNavBanner();
        fillNavBanner(tripNavBanner, false);
        LinearLayout.LayoutParams nbLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        nbLp.topMargin = dp(8);
        page.addView(tripNavBanner, nbLp);

        FrameLayout frame = new FrameLayout(this);
        frame.setBackground(rounded(cSurface, 18));
        frame.setClipToOutline(true);
        LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(215));
        flp.topMargin = dp(8);
        page.addView(frame, flp);

        tripMap = new MapView(this, dark);
        tripMapFollow = true;
        frame.addView(tripMap, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        seedMap(tripMap);
        tripMap.setOverlayInsets(0, 74);
        tripMap.setAutoCamera(true);
        updateNav();
        tripMap.setOnTap(this::showFullMap);
        tripMap.setOnUserPan(() -> {
            tripMapFollow = false;
            if (tripMap != null) tripMap.setAutoCamera(false);
            if (tripRecenter != null) {
                tripRecenter.setVisibility(View.VISIBLE);
            }
        });

        tripRecenter = label("Recenter", 14, true, Color.WHITE);
        tripRecenter.setGravity(Gravity.CENTER);
        tripRecenter.setBackground(rounded(withAlpha(cAccent, 0xE6), 20));
        tripRecenter.setPadding(dp(14), dp(8), dp(14), dp(8));
        tripRecenter.setVisibility(View.GONE);
        FrameLayout.LayoutParams rlp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp.gravity = Gravity.TOP | Gravity.START;
        rlp.setMargins(dp(10), dp(10), 0, 0);
        frame.addView(tripRecenter, rlp);
        tripRecenter.setOnClickListener(v -> {
            tripMapFollow = true;
            tripRecenter.setVisibility(View.GONE);
            if (tripMap != null) tripMap.setAutoCamera(true);
        });

        // Speed chip (bottom-left, above the bottom bar).
        tripSpeedChip = speedChip();
        FrameLayout.LayoutParams scLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        scLp.gravity = Gravity.BOTTOM | Gravity.START;
        scLp.setMargins(dp(62), 0, 0, dp(82));
        frame.addView(tripSpeedChip, scLp);

        // Voice guidance toggle (right side, under compass).
        tripVoiceBtn = roundNavButton("");
        paintVoiceBtn(tripVoiceBtn);
        FrameLayout.LayoutParams vbLp = new FrameLayout.LayoutParams(
                dp(44), dp(44));
        vbLp.gravity = Gravity.TOP | Gravity.END;
        vbLp.setMargins(0, dp(64), dp(12), 0);
        frame.addView(tripVoiceBtn, vbLp);
        tripVoiceBtn.setOnClickListener(v -> toggleVoice());

        // Bottom ETA bar inside the map, game-minimap style.
        LinearLayout tripBar = buildBottomBar(false);
        FrameLayout.LayoutParams tbLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        tbLp.gravity = Gravity.BOTTOM;
        frame.addView(tripBar, tbLp);
        paintNavBars();

        tripMapHint = label("Tap map to enlarge.",
                12, false, cInkSoft);
        tripMapHint.setPadding(dp(4), dp(5), dp(4), 0);
        page.addView(tripMapHint);
        paintRouteLabels();

        // Idle: one fresh fix so the blue dot is real, not stale.
        if (!TripState.get().active && hasLocationPermission()) {
            try {
                LocationManager lm = (LocationManager)
                        getSystemService(LOCATION_SERVICE);
                lm.requestSingleUpdate(LocationManager.GPS_PROVIDER,
                        new LocationListener() {
                            @Override public void onLocationChanged(
                                    Location loc) {
                                if (currentTab == 1 && tripMap != null) {
                                    navUserLat = loc.getLatitude();
                                    navUserLon = loc.getLongitude();
                                    tripMap.setUserLocation(
                                            loc.getLatitude(),
                                            loc.getLongitude());
                                    if (tripMapFollow) tripMap.fitTrip();
                                    updateNav();
                                }
                            }
                            @Override public void onStatusChanged(
                                    String p, int st, Bundle b) {}
                            @Override public void onProviderEnabled(
                                    String p) {}
                            @Override public void onProviderDisabled(
                                    String p) {}
                        }, null);
            } catch (Exception ignored) {}
        }
    }

    private void showFullMap() {
        fullDialog = new Dialog(this);
        // Back closes the full-screen map to the Trip tab;
        // it never cancels the trip or leaves the app.
        fullDialog.setCancelable(true);
        fullDialog.setCanceledOnTouchOutside(false);
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(cBg);
        // Safe insets: banner below the status bar, bottom bar
        // above the gesture/nav bar, on every phone.
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            if (Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets bars = insets.getInsets(
                        WindowInsets.Type.systemBars());
                v.setPadding(bars.left, bars.top, bars.right,
                        bars.bottom);
            } else {
                v.setPadding(insets.getSystemWindowInsetLeft(),
                        insets.getSystemWindowInsetTop(),
                        insets.getSystemWindowInsetRight(),
                        insets.getSystemWindowInsetBottom());
            }
            return insets;
        });
        fullMap = new MapView(this, dark);
        fullFollow = true;
        root.addView(fullMap, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        seedMap(fullMap);
        fullMap.setAutoCamera(true);
        fullMap.setOnUserPan(() -> {
            fullFollow = false;
            if (fullMap != null) fullMap.setAutoCamera(false);
            paintFollowBtn();
            if (fullRecenter != null) {
                fullRecenter.setVisibility(View.VISIBLE);
            }
        });

        fullMap.setOverlayInsets(196, 80);

        // Big violet navigation banner across the top.
        fullNavBanner = buildNavBanner();
        fillNavBanner(fullNavBanner, true);
        FrameLayout.LayoutParams nbLp2 = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        nbLp2.gravity = Gravity.TOP;
        nbLp2.setMargins(dp(10), dp(10), dp(10), 0);
        root.addView(fullNavBanner, nbLp2);

        // Right-side round buttons under the compass:
        // voice toggle, follow toggle, float to PiP.
        LinearLayout sideBtns = new LinearLayout(this);
        sideBtns.setOrientation(LinearLayout.VERTICAL);
        sideBtns.setGravity(Gravity.END);
        fullVoiceBtn = roundNavButton("");
        paintVoiceBtn(fullVoiceBtn);
        fullVoiceBtn.setOnClickListener(v -> toggleVoice());
        sideBtns.addView(fullVoiceBtn,
                new LinearLayout.LayoutParams(dp(44), dp(44)));
        fullFollowBtn = roundNavButton("");
        paintFollowBtn();
        LinearLayout.LayoutParams fbLp = new LinearLayout.LayoutParams(
                dp(44), dp(44));
        fbLp.topMargin = dp(10);
        sideBtns.addView(fullFollowBtn, fbLp);
        fullFollowBtn.setOnClickListener(v -> {
            fullFollow = !fullFollow;
            paintFollowBtn();
            if (fullFollow && fullRecenter != null) {
                fullRecenter.setVisibility(View.GONE);
            }
            if (fullMap != null) fullMap.setAutoCamera(fullFollow);
        });
        TextView floatBtn = roundNavButton("Float");
        floatBtn.setTextSize(11);
        LinearLayout.LayoutParams flbLp = new LinearLayout.LayoutParams(
                dp(44), dp(44));
        flbLp.topMargin = dp(10);
        sideBtns.addView(floatBtn, flbLp);
        floatBtn.setOnClickListener(v -> {
            if (fullDialog != null) fullDialog.dismiss();
            new Handler(Looper.getMainLooper()).postDelayed(
                    () -> enterPip(true), 250);
        });
        FrameLayout.LayoutParams sbLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        sbLp.gravity = Gravity.TOP | Gravity.END;
        sbLp.setMargins(0, dp(252), dp(12), 0);
        root.addView(sideBtns, sbLp);

        // Recenter pill appears when the rider pans away.
        fullRecenter = mapChip("Recenter");
        fullRecenter.setVisibility(View.GONE);
        FrameLayout.LayoutParams rcLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        rcLp.gravity = Gravity.TOP | Gravity.START;
        rcLp.setMargins(dp(12), dp(208), 0, 0);
        root.addView(fullRecenter, rcLp);
        fullRecenter.setOnClickListener(v -> {
            fullFollow = true;
            paintFollowBtn();
            fullRecenter.setVisibility(View.GONE);
            if (fullMap != null) fullMap.setAutoCamera(true);
        });

        fullSpeedChip = speedChip();
        FrameLayout.LayoutParams fscLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        fscLp.gravity = Gravity.BOTTOM | Gravity.START;
        fscLp.setMargins(dp(62), 0, 0, dp(88));
        root.addView(fullSpeedChip, fscLp);

        fullRouteLabel = label("Finding a road route\u2026",
                12, true, Color.WHITE);
        fullRouteLabel.setBackground(rounded(withAlpha(cAccent, 0xCC), 16));
        fullRouteLabel.setPadding(dp(11), dp(6), dp(11), dp(6));
        fullRouteLabel.setMaxLines(1);
        fullRouteLabel.setEllipsize(TextUtils.TruncateAt.END);
        fullRouteLabel.setGravity(Gravity.CENTER);
        FrameLayout.LayoutParams flp2 = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        flp2.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        flp2.setMargins(dp(64), 0, dp(64), dp(88));
        root.addView(fullRouteLabel, flp2);
        paintRouteLabels();

        // Bottom bar: Exit | ETA + distance + arrival | Cancel.
        LinearLayout fullBar = buildBottomBar(true);
        FrameLayout.LayoutParams fbbLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        fbbLp.gravity = Gravity.BOTTOM;
        root.addView(fullBar, fbbLp);
        paintNavBars();

        fullDialog.setContentView(root);
        Window win = fullDialog.getWindow();
        if (win != null) {
            win.setLayout(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT);
        }
        fullDialog.setOnDismissListener(d -> {
            fullMap = null;
            if (fullRouteLabel != null) {
                fullRouteLabel.removeCallbacks(hideRouteLabel);
            }
            fullRouteLabel = null;
            fullRecenter = null;
            lastRouteLabel = null;
            fullNavBanner = null;
            fullNavArrow = null;
            fullThenArrow = null;
            fullThenRow = null;
            fullNavDist = fullNavText = fullNavSub = null;
            fullThenText = null;
            fullBarEta = fullBarSub = null;
            fullSpeedChip = null;
            fullVoiceBtn = null;
            fullDialog = null;
        });
        fullDialog.show();
        updateNav();
        if (fullMap != null) fullMap.fitTrip();
    }

    private TextView mapChip(String text) {
        TextView b = label(text, 15, true, Color.WHITE);
        b.setGravity(Gravity.CENTER);
        b.setBackground(rounded(withAlpha(cAccent, 0xE6), 20));
        b.setPadding(dp(16), dp(9), dp(16), dp(9));
        return b;
    }

    private void paintFollowBtn() {
        if (fullFollowBtn != null) {
            fullFollowBtn.setText(fullFollow ? "Follow" : "Free");
            fullFollowBtn.setTextSize(10);
            fullFollowBtn.setTextColor(fullFollow
                    ? cAccent : cInkSoft);
        }
    }

    /** Round white map button (voice / follow / float). */
    private TextView roundNavButton(String text) {
        TextView b = label(text, 12, true, cInk);
        b.setGravity(Gravity.CENTER);
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(dark ? 0xE62C2C2E : 0xE6FFFFFF);
        g.setStroke(dp(1), dark ? 0xFF48484A : 0xFFD8D2E8);
        b.setBackground(g);
        return b;
    }

    private TextView speedChip() {
        TextView chip = label("-- km/h", 15, true, cInk);
        chip.setGravity(Gravity.CENTER);
        chip.setBackground(rounded(dark ? 0xE62C2C2E : 0xE6FFFFFF, 14));
        chip.setPadding(dp(11), dp(7), dp(11), dp(7));
        return chip;
    }

    private void paintVoiceBtn(TextView b) {
        if (b == null) return;
        boolean on = store.voiceGuidance();
        b.setText(on ? "Voice" : "Muted");
        b.setTextSize(10);
        b.setTextColor(on ? cAccent : cInkSoft);
    }

    private void toggleVoice() {
        boolean on = !store.voiceGuidance();
        store.setVoiceGuidance(on);
        paintVoiceBtn(tripVoiceBtn);
        paintVoiceBtn(fullVoiceBtn);
        if (!on) stopVoice();
        else speak("Voice guidance on.");
        toast(on ? "Voice guidance on" : "Voice guidance off");
    }

    /** Honest route wording: road route vs straight guide. */
    private void paintRouteLabels() {
        if (roadRoute && roadDistanceM > 0) {
            String road = Geo.formatDistance(roadDistanceM)
                    + " by road";
            if (tripMapHint != null) {
                tripMapHint.setText("Road route \u00B7 " + road
                        + (routeCached ? " (cached)" : "")
                        + " \u00B7 tap map to enlarge.");
            }
            showRouteLabel((routeCached
                    ? "Cached road route \u00B7 "
                    : "Road route \u00B7 ") + road + " (OSRM)");
        } else if (!routeKnown) {
            // Still looking; keep the finding wording. The map
            // reports again once it knows road vs offline.
        } else {
            if (tripMapHint != null) {
                tripMapHint.setText("Straight guide (offline) "
                        + "\u00B7 tap map to enlarge.");
            }
            showRouteLabel("Straight guide (offline)");
        }
    }

    /** Route pill: shows on change, auto-hides after 5 s so it
     *  never sits on the zoom buttons / speed chip. */
    private void showRouteLabel(String text) {
        if (fullRouteLabel == null) return;
        if (!text.equals(lastRouteLabel)) {
            lastRouteLabel = text;
            fullRouteLabel.setText(text);
            fullRouteLabel.setVisibility(View.VISIBLE);
            fullRouteLabel.removeCallbacks(hideRouteLabel);
            fullRouteLabel.postDelayed(hideRouteLabel, 5000);
        }
    }

    /**
     * ETA stat: from the smoothed closing speed toward the
     * stop. Honest by design \u2014 no traffic data, no OSRM
     * driving-time dressed up as your jeep/bus ETA.
     */
    private void refreshTripEta() {
        TripState st = TripState.get();
        if (tripEtaVal == null || currentTab != 1 || !st.active) return;
        if (st.distanceM < 0) {
            tripEtaVal.setText("--");
        } else if (st.distanceM <= st.radiusM) {
            tripEtaVal.setText("at your stop");
        } else {
            double closing = st.closingMps >= 0
                    ? st.closingMps : st.speedMps;
            tripEtaVal.setText(TripLogic.etaRangeLabel(
                    st.distanceM, st.radiusM, closing,
                    store.rideMode()));
        }
    }

    // ------------------------------------------------- turn-by-turn

    /**
     * Big violet navigation banner (original Wake design):
     * drawn turn arrow, distance large, street name, then-chip
     * for the maneuver after next. Tap opens the steps list.
     */
    private LinearLayout buildNavBanner() {
        LinearLayout banner = new LinearLayout(this);
        banner.setOrientation(LinearLayout.VERTICAL);
        banner.setBackground(rounded(cAccent, 20));
        banner.setPadding(dp(16), dp(12), dp(16), dp(12));
        banner.setVisibility(View.GONE);
        banner.setOnClickListener(v -> showStepsList());
        banner.setElevation(dp(6));
        return banner;
    }

    private void fillNavBanner(LinearLayout banner, boolean full) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        ArrowView arrow = new ArrowView(this);
        row.addView(arrow, new LinearLayout.LayoutParams(
                dp(64), dp(64)));
        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setPadding(dp(12), 0, 0, 0);
        TextView dist = label("", 30, true, Color.WHITE);
        TextView text = label("", 19, true, Color.WHITE);
        text.setMaxLines(1);
        text.setEllipsize(TextUtils.TruncateAt.END);
        TextView sub = label("", 12, false, 0xFFE9E4FF);
        sub.setMaxLines(1);
        sub.setEllipsize(TextUtils.TruncateAt.END);
        texts.addView(dist);
        texts.addView(text);
        texts.addView(sub);
        row.addView(texts, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView tap = label("Steps", 13, true, Color.WHITE);
        tap.setBackground(rounded(0x33FFFFFF, 14));
        tap.setPadding(dp(10), dp(6), dp(10), dp(6));
        row.addView(tap);
        banner.addView(row);

        // "Then" chip: the maneuver after the next one.
        LinearLayout thenRow = new LinearLayout(this);
        thenRow.setOrientation(LinearLayout.HORIZONTAL);
        thenRow.setGravity(Gravity.CENTER_VERTICAL);
        thenRow.setBackground(rounded(0xFF5B21B6, 14));
        thenRow.setPadding(dp(10), dp(4), dp(12), dp(4));
        LinearLayout.LayoutParams trLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        trLp.topMargin = dp(8);
        TextView thenLabel = label("Then", 13, true, 0xFFC4B5FD);
        thenRow.addView(thenLabel);
        ArrowView thenArrow = new ArrowView(this);
        LinearLayout.LayoutParams taLp = new LinearLayout.LayoutParams(
                dp(26), dp(26));
        taLp.leftMargin = dp(4);
        thenRow.addView(thenArrow, taLp);
        TextView thenText = label("", 13, true, Color.WHITE);
        thenText.setMaxLines(1);
        thenText.setEllipsize(TextUtils.TruncateAt.END);
        thenRow.addView(thenText, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        thenRow.setVisibility(View.GONE);
        banner.addView(thenRow, trLp);

        if (full) {
            fullNavArrow = arrow; fullNavDist = dist;
            fullNavText = text; fullNavSub = sub;
            fullThenArrow = thenArrow; fullThenRow = thenRow;
            fullThenText = thenText;
        } else {
            tripNavArrow = arrow; tripNavDist = dist;
            tripNavText = text; tripNavSub = sub;
            tripThenArrow = thenArrow; tripThenRow = thenRow;
            tripThenText = thenText;
        }
    }

    /**
     * Bottom navigation bar: ETA minutes large, distance and
     * arrival time under it, Exit (full-screen) / Cancel trip.
     */
    private LinearLayout buildBottomBar(boolean full) {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackgroundColor(dark ? 0xF21C1C1E : 0xF2FFFFFF);
        bar.setPadding(dp(14), dp(10), dp(14), dp(12));
        bar.setElevation(dp(8));
        if (full) {
            TextView exit = label("\u2715", 20, true, cInk);
            exit.setGravity(Gravity.CENTER);
            GradientDrawable g = new GradientDrawable();
            g.setShape(GradientDrawable.OVAL);
            g.setColor(dark ? 0xFF2C2C2E : 0xFFF0EBFA);
            exit.setBackground(g);
            bar.addView(exit, new LinearLayout.LayoutParams(
                    dp(48), dp(48)));
            exit.setOnClickListener(v -> {
                if (fullDialog != null) fullDialog.dismiss();
            });
        }
        LinearLayout center = new LinearLayout(this);
        center.setOrientation(LinearLayout.VERTICAL);
        center.setGravity(Gravity.CENTER);
        TextView eta = label("--", 26, true, cAccent);
        eta.setGravity(Gravity.CENTER);
        TextView sub = label("", 13, false, cInkSoft);
        sub.setGravity(Gravity.CENTER);
        sub.setMaxLines(1);
        sub.setEllipsize(TextUtils.TruncateAt.END);
        center.addView(eta);
        center.addView(sub);
        bar.addView(center, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        if (TripState.get().active) {
            TextView cancel = label("Cancel", 15, true, cError);
            cancel.setGravity(Gravity.CENTER);
            cancel.setBackground(rounded(
                    dark ? 0xFF3A2326 : 0xFFFDECEC, 16));
            cancel.setPadding(dp(14), dp(10), dp(14), dp(10));
            bar.addView(cancel);
            cancel.setOnClickListener(v -> confirmCancelTrip());
        } else if (full) {
            TextView spacer = label("", 15, true, cInk);
            spacer.setPadding(dp(14), dp(10), dp(14), dp(10));
            bar.addView(spacer);
        }
        if (full) { fullBarEta = eta; fullBarSub = sub; }
        else { tripBarEta = eta; tripBarSub = sub; }
        return bar;
    }

    private void confirmCancelTrip() {
        TripState st = TripState.get();
        showDialog(new AlertDialog.Builder(this)
                .setTitle("Cancel this trip?")
                .setMessage("You will not be woken at "
                        + st.placeName + ".")
                .setPositiveButton("Cancel trip", (d, w) -> {
                    TripService.send(this, TripService.ACTION_STOP);
                    if (fullDialog != null) fullDialog.dismiss();
                    showTab(0);
                })
                .setNegativeButton("Keep trip", null)
                );
    }

    /**
     * ETA seconds from the smoothed closing speed only.
     * OSRM driving duration is deliberately not shown as the
     * ETA: it knows nothing about jeep/bus stops or traffic,
     * and presenting it would be fake precision.
     */
    private double etaSecondsNow() {
        TripState st = TripState.get();
        if (st.active && st.distanceM >= 0) {
            double closing = st.closingMps >= 0
                    ? st.closingMps : st.speedMps;
            return Geo.etaSeconds(st.distanceM, st.radiusM, closing);
        }
        return -1;
    }

    private double remainingMetersNow() {
        TripState st = TripState.get();
        if (roadRoute && roadDistanceM > 0) return roadDistanceM;
        return st.distanceM;
    }

    /** Paint bottom bars, speed chips and PiP bottom bar. */
    private void paintNavBars() {
        TripState st = TripState.get();
        double etaS = etaSecondsNow();
        double remM = remainingMetersNow();
        String eta = NavLogic.etaMinutesLabel(etaS);
        StringBuilder sub = new StringBuilder();
        if (remM >= 0) sub.append(Geo.formatDistance(remM));
        if (etaS >= 0) {
            String arrival = new SimpleDateFormat("h:mm a",
                    Locale.US).format(new Date(
                    System.currentTimeMillis()
                            + Math.round(etaS * 1000)));
            if (sub.length() > 0) sub.append(" \u00B7 ");
            sub.append("about ").append(arrival)
                    .append(" at current speed");
        }
        if (st.active && sub.length() == 0) {
            sub.append("Waiting for GPS\u2026");
        }
        if (!st.active && sub.length() == 0) {
            sub.append(st.placeName.isEmpty()
                    ? "No trip running" : st.placeName);
        }
        if (tripBarEta != null) tripBarEta.setText(eta);
        if (tripBarSub != null) tripBarSub.setText(sub.toString());
        if (fullBarEta != null) fullBarEta.setText(eta);
        if (fullBarSub != null) fullBarSub.setText(sub.toString());
        if (pipBottomEta != null) pipBottomEta.setText(eta);
        if (pipBottomSub != null) pipBottomSub.setText(sub.toString());
        String speed = TripLogic.formatSpeed(st.speedMps);
        if (tripSpeedChip != null) tripSpeedChip.setText(speed);
        if (fullSpeedChip != null) fullSpeedChip.setText(speed);
    }

    /**
     * Recompute the next turn from the latest existing GPS fix
     * (no extra polling) and paint both banners + voice.
     * Without a road route the banner still guides to the stop
     * (straight guide, labelled honestly) so navigation never
     * goes blank offline.
     */
    private void updateNav() {
        boolean hasRoute = currentRoute != null
                && !currentRoute.steps.isEmpty()
                && !Double.isNaN(navUserLat);
        if (!hasRoute) {
            navState = null;
            TripState st = TripState.get();
            if (st.active) {
                String dist = st.distanceM < 0 ? "--"
                        : Geo.formatDistance(st.distanceM);
                String sub = routeKnown && !roadRoute
                        ? "Straight guide (offline) \u00B7 wake within "
                                + Geo.formatDistance(st.radiusM)
                        : "Finding a road route\u2026";
                paintNavBanner(tripNavBanner, tripNavArrow,
                        tripNavDist, tripNavText, tripNavSub,
                        tripThenRow, tripThenArrow, tripThenText,
                        NavLogic.Arrow.STRAIGHT, dist,
                        "Head to " + st.placeName, sub, null);
                paintNavBanner(fullNavBanner, fullNavArrow,
                        fullNavDist, fullNavText, fullNavSub,
                        fullThenRow, fullThenArrow, fullThenText,
                        NavLogic.Arrow.STRAIGHT, dist,
                        "Head to " + st.placeName, sub, null);
                setCurrentRoadOnMaps("");
            } else {
                if (tripNavBanner != null) {
                    tripNavBanner.setVisibility(View.GONE);
                }
                if (fullNavBanner != null) {
                    fullNavBanner.setVisibility(View.GONE);
                }
            }
            paintNavBars();
            paintPipOverlay();
            return;
        }
        navState = NavLogic.navigate(currentRoute, navUserLat,
                navUserLon, navStepIndex);
        if (navState.stepIndex >= 0) navStepIndex = navState.stepIndex;
        if (navState.stepIndex < 0
                || navState.stepIndex >= currentRoute.steps.size()) {
            if (tripNavBanner != null) {
                tripNavBanner.setVisibility(View.GONE);
            }
            if (fullNavBanner != null) {
                fullNavBanner.setVisibility(View.GONE);
            }
            return;
        }
        int bannerIdx = NavLogic.bannerStepIndex(
                currentRoute.steps, navState.stepIndex);
        RouteLogic.Step step = currentRoute.steps.get(bannerIdx);
        String dist = NavLogic.bannerDistanceLabel(
                NavLogic.bannerDistanceM(currentRoute.steps,
                        navState), navState.arrived);
        String street = step.name.isEmpty()
                ? NavLogic.instruction(step) : step.name;
        String sub = navState.offRouteM
                > NavLogic.OffRouteDetector.THRESHOLD_M
                ? "Off route \u00B7 rerouting when online"
                : (step.name.isEmpty()
                        ? "Driving-route guide"
                        : NavLogic.instruction(step));
        int thenIdx = NavLogic.thenIndex(currentRoute.steps,
                bannerIdx);
        RouteLogic.Step thenStep = thenIdx >= 0
                ? currentRoute.steps.get(thenIdx) : null;
        double hint = navState.arrived ? 0
                : NavLogic.bannerDistanceM(currentRoute.steps,
                        navState);
        if (tripMap != null) tripMap.setNavHints(hint);
        if (fullMap != null) fullMap.setNavHints(hint);
        if (pipMap != null) pipMap.setNavHints(hint);
        setCurrentRoadOnMaps(NavLogic.currentRoad(
                currentRoute.steps, navState.stepIndex));
        paintNavBanner(tripNavBanner, tripNavArrow, tripNavDist,
                tripNavText, tripNavSub, tripThenRow, tripThenArrow,
                tripThenText, NavLogic.arrowFor(step), dist, street,
                sub, thenStep);
        paintNavBanner(fullNavBanner, fullNavArrow, fullNavDist,
                fullNavText, fullNavSub, fullThenRow, fullThenArrow,
                fullThenText, NavLogic.arrowFor(step), dist, street,
                sub, thenStep);
        paintNavBars();
        maybeSpeakTurn(step);
    }

    private void setCurrentRoadOnMaps(String road) {
        if (tripMap != null) tripMap.setCurrentRoad(road);
        if (fullMap != null) fullMap.setCurrentRoad(road);
        if (pipMap != null) pipMap.setCurrentRoad(road);
    }

    private void paintNavBanner(LinearLayout banner, ArrowView arrow,
                                TextView distV, TextView textV,
                                TextView subV, LinearLayout thenRow,
                                ArrowView thenArrow, TextView thenText,
                                NavLogic.Arrow arrowKind, String dist,
                                String street, String sub,
                                RouteLogic.Step thenStep) {
        if (banner == null) return;
        banner.setVisibility(View.VISIBLE);
        if (arrow != null) arrow.setArrow(arrowKind, Color.WHITE);
        if (distV != null) distV.setText(dist);
        if (textV != null) textV.setText(street);
        if (subV != null) subV.setText(sub);
        if (thenRow != null) {
            if (thenStep == null) {
                thenRow.setVisibility(View.GONE);
            } else {
                thenRow.setVisibility(View.VISIBLE);
                if (thenArrow != null) {
                    thenArrow.setArrow(NavLogic.arrowFor(thenStep),
                            Color.WHITE);
                }
                if (thenText != null) {
                    thenText.setText(NavLogic.instruction(thenStep));
                }
            }
        }
    }

    private void showStepsList() {
        if (currentRoute == null || currentRoute.steps.isEmpty()) {
            toast("No road route yet \u2014 steps appear when a "
                    + "route is available.");
            return;
        }
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18), dp(8), dp(18), dp(8));
        box.addView(label("Driving-route guide (OSRM) \u2014 "
                + "jeep/bus may take a slightly different road."
                + (routeCached ? " Showing the cached route." : ""),
                13, false, cInkSoft));
        for (int i = 0; i < currentRoute.steps.size(); i++) {
            RouteLogic.Step step = currentRoute.steps.get(i);
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, dp(7), 0, dp(7));
            ArrowView arrow = new ArrowView(this);
            boolean next = navState != null && i == navState.stepIndex;
            arrow.setArrow(NavLogic.arrowFor(step),
                    next ? cAccent : cInkSoft);
            row.addView(arrow, new LinearLayout.LayoutParams(
                    dp(36), dp(36)));
            LinearLayout texts = new LinearLayout(this);
            texts.setOrientation(LinearLayout.VERTICAL);
            texts.setPadding(dp(10), 0, 0, 0);
            texts.addView(label(NavLogic.instruction(step), 15, next,
                    next ? cAccent : cInk));
            String detail = "arrive".equals(step.type)
                    ? "Your stop"
                    : "then " + Geo.formatDistance(step.distanceM);
            if (next && navState != null) {
                detail = Geo.formatDistance(navState.distanceToTurnM)
                        + " away \u00B7 " + detail;
            }
            texts.addView(label(detail, 13, false, cInkSoft));
            row.addView(texts, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            box.addView(row);
        }
        ScrollView scroll = dialogScroll();
        scroll.addView(box);
        showDialog(new AlertDialog.Builder(this)
                .setTitle("Turn by turn")
                .setView(scroll)
                .setPositiveButton("Close", null)
                );
    }

    // Voice guidance: opt-in, English TTS, follows wake alert
    // (Vibration-only stays silent), stops when the trip ends.
    private void maybeSpeakTurn(RouteLogic.Step step) {
        if (!store.voiceGuidance() || !TripState.get().active) return;
        if (!store.soundEnabled()) return;
        if (navState == null) return;
        int level = announcer.onNav(navState.stepIndex,
                navState.distanceToTurnM);
        if (level == 0) return;
        speak(NavLogic.spoken(step, level, navState.distanceToTurnM));
    }

    private void speak(String text) {
        if (tts == null) {
            tts = new TextToSpeech(this, status -> {
                ttsReady = status == TextToSpeech.SUCCESS;
                if (ttsReady) {
                    tts.setLanguage(Locale.US);
                    tts.speak(text, TextToSpeech.QUEUE_ADD, null,
                            "wake-nav");
                }
            });
        } else if (ttsReady) {
            tts.speak(text, TextToSpeech.QUEUE_ADD, null, "wake-nav");
        }
    }

    private void stopVoice() {
        if (tts != null) tts.stop();
    }

    private void refreshTrip() {
        TripState st = TripState.get();
        if (!Double.isNaN(st.userLat)) {
            navUserLat = st.userLat; navUserLon = st.userLon;
            if (tripMap != null && currentTab == 1) {
                tripMap.setAccuracy(st.accuracyM);
                tripMap.setBearing(st.bearingDeg, st.speedMps);
                tripMap.setUserLocation(st.userLat, st.userLon);
                if (tripMapFollow) tripMap.fitTrip();
            }
            if (fullMap != null) {
                fullMap.setAccuracy(st.accuracyM);
                fullMap.setBearing(st.bearingDeg, st.speedMps);
                fullMap.setUserLocation(st.userLat, st.userLon);
                if (fullFollow) fullMap.fitTrip();
            }
            if (pipMap != null) {
                pipMap.setAccuracy(st.accuracyM);
                pipMap.setBearing(st.bearingDeg, st.speedMps);
                pipMap.setUserLocation(st.userLat, st.userLon);
                pipMap.fitTrip();
            }
        }
        updateNav();
        paintPipOverlay();
        updatePipParams();
        if (!st.active) {
            stopVoice();
            announcer.reset();
        }
        if (tripStatus == null || currentTab != 1) return;
        // Trip started/ended while this tab is open (e.g. auto-start):
        // rebuild so the action buttons match reality.
        if (tripUiActive != null && tripUiActive != st.active) {
            showTab(1);
            return;
        }
        if (mascot != null) mascot.setMood(st.active
                ? MiniMascotView.Mood.TRIP : MiniMascotView.Mood.IDLE);
        if (!st.active) {
            tripStatus.setText("No trip running yet.\nTap the "
                    + "big button below before you ride, then "
                    + "sleep.");
            if (tripDistVal != null) tripDistVal.setText("--");
            if (tripSpeedVal != null) tripSpeedVal.setText("--");
            if (tripEtaVal != null) tripEtaVal.setText("--");
            if (tripProgress != null) tripProgress.setProgress(0);
            if (tripProgressLabel != null) {
                tripProgressLabel.setText("Getting close");
            }
            return;
        }
        if (tripDistVal != null) {
            tripDistVal.setText(st.distanceM < 0 ? "--"
                    : Geo.formatDistance(st.distanceM));
        }
        if (tripSpeedVal != null) {
            tripSpeedVal.setText(TripLogic.formatSpeed(st.speedMps));
        }
        refreshTripEta();
        double frac = TripLogic.progressFraction(st.startDistanceM,
                st.distanceM, st.radiusM);
        if (tripProgress != null) {
            int prog = frac < 0 ? 0
                    : (int) Math.round(frac * 100);
            if (animationsEnabled()) {
                tripProgress.setProgress(prog, true);
            } else {
                tripProgress.setProgress(prog);
            }
        }
        if (tripProgressLabel != null) {
            tripProgressLabel.setText(frac < 0
                    ? "Getting close \u2014 waiting for GPS"
                    : "Getting close \u00B7 "
                            + Math.round(frac * 100) + "%");
        }
        StringBuilder sb = new StringBuilder();
        sb.append(st.missed ? "You passed " : "On your way to ")
                .append(st.placeName).append("\n");
        if (st.distanceM < 0) {
            sb.append("Waiting for GPS\u2026");
        } else {
            sb.append("Wake within ")
                    .append(Geo.formatDistance(st.radiusM));
            if (st.accuracyM > 100) {
                sb.append("\nGPS is weak right now (accuracy about ")
                        .append(Geo.formatDistance(st.accuracyM))
                        .append("). It usually improves outdoors.");
            }
            if (st.snoozing) sb.append("\nSnoozed \u2014 alarm again soon.");
        }
        tripStatus.setText(sb.toString());
    }


    // ------------------------------------------------ picture-in-picture
    // Google-Maps-style floating window during a trip: leaving
    // the app shrinks Wake to a small live map (user dot, road
    // route, C2 at the stop, next-turn/distance overlay). Tap
    // the window to return; its action cancels the trip.

    private boolean pipSupported() {
        return getPackageManager().hasSystemFeature(
                PackageManager.FEATURE_PICTURE_IN_PICTURE);
    }

    private PictureInPictureParams pipParams() {
        PictureInPictureParams.Builder b =
                new PictureInPictureParams.Builder()
                        .setAspectRatio(new Rational(1, 1));
        View src = fullMap != null ? fullMap : tripMap;
        if (src != null && src.getWidth() > 0) {
            Rect r = new Rect();
            src.getGlobalVisibleRect(r);
            if (!r.isEmpty()) b.setSourceRectHint(r);
        }
        Intent cancel = new Intent(ACTION_PIP_CANCEL)
                .setPackage(getPackageName());
        PendingIntent pi = PendingIntent.getBroadcast(this, 7, cancel,
                PendingIntent.FLAG_UPDATE_CURRENT
                        | PendingIntent.FLAG_IMMUTABLE);
        b.setActions(Collections.singletonList(new RemoteAction(
                Icon.createWithResource(this,
                        android.R.drawable.ic_menu_close_clear_cancel),
                "Cancel trip", "Cancel trip", pi)));
        if (Build.VERSION.SDK_INT >= 31) {
            // Auto-shrink on Home / app switch while a trip runs.
            b.setAutoEnterEnabled(TripState.get().active);
            b.setSeamlessResizeEnabled(true);
        }
        return b.build();
    }

    private void updatePipParams() {
        if (!pipSupported() || inPip) return;
        try { setPictureInPictureParams(pipParams()); }
        catch (Exception ignored) {}
    }

    private void enterPip(boolean manual) {
        if (!TripState.get().active) {
            if (manual) toast("Start a trip first \u2014 the "
                    + "floating window follows your ride.");
            return;
        }
        if (!pipSupported()) {
            if (manual) toast("This phone does not support "
                    + "picture-in-picture.");
            return;
        }
        boolean ok = false;
        try {
            ok = enterPictureInPictureMode(pipParams());
        } catch (Exception ignored) {}
        if (!ok && manual) {
            showDialog(new AlertDialog.Builder(this)
                    .setTitle("Allow picture-in-picture")
                    .setMessage("Android blocked the floating "
                            + "window. In Settings, allow "
                            + "picture-in-picture for Wake, then "
                            + "try again.")
                    .setPositiveButton("Open app settings", (d, w) -> {
                        Intent i = new Intent(Settings
                                .ACTION_APPLICATION_DETAILS_SETTINGS);
                        i.setData(Uri.parse("package:"
                                + getPackageName()));
                        startActivity(i);
                    })
                    .setNegativeButton("Not now", null)
                    );
        }
    }

    @Override
    public void onUserLeaveHint() {
        super.onUserLeaveHint();
        // Pre-Android-12 has no auto-enter; shrink manually when
        // the rider leaves during a trip (Home / Recents).
        if (TripState.get().active && !inPip
                && Build.VERSION.SDK_INT < 31) {
            enterPip(false);
        }
    }

    @Override
    public void onPictureInPictureModeChanged(boolean isInPip,
                                              Configuration newConfig) {
        super.onPictureInPictureModeChanged(isInPip, newConfig);
        inPip = isInPip;
        if (isInPip) {
            if (fullDialog != null) fullDialog.dismiss();
            FrameLayout root = new FrameLayout(this);
            root.setBackgroundColor(cBg);
            pipMap = new MapView(this, dark);
            root.addView(pipMap, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT));
            pipMap.setCompact(true);
            seedMap(pipMap);
            pipMap.setOverlayInsets(56, 44);
            // Compact navigation banner: arrow + distance +
            // street, same violet language as full-screen.
            LinearLayout pipBanner = new LinearLayout(this);
            pipBanner.setOrientation(LinearLayout.HORIZONTAL);
            pipBanner.setGravity(Gravity.CENTER_VERTICAL);
            pipBanner.setBackground(rounded(withAlpha(cAccent, 0xF2), 14));
            pipBanner.setPadding(dp(9), dp(6), dp(10), dp(6));
            pipArrow = new ArrowView(this);
            pipBanner.addView(pipArrow, new LinearLayout.LayoutParams(
                    dp(34), dp(34)));
            LinearLayout pipTexts = new LinearLayout(this);
            pipTexts.setOrientation(LinearLayout.VERTICAL);
            pipTexts.setPadding(dp(7), 0, 0, 0);
            pipDist = label("", 17, true, Color.WHITE);
            pipDist.setMaxLines(1);
            pipStreet = label("", 12, true, 0xFFE9E4FF);
            pipStreet.setMaxLines(1);
            pipStreet.setEllipsize(TextUtils.TruncateAt.END);
            pipTexts.addView(pipDist);
            pipTexts.addView(pipStreet);
            pipBanner.addView(pipTexts, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            FrameLayout.LayoutParams olp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            olp.gravity = Gravity.TOP | Gravity.START;
            olp.setMargins(dp(6), dp(6), dp(6), 0);
            root.addView(pipBanner, olp);
            pipOverlay = pipDist; // legacy non-null marker
            // Compact bottom bar: ETA + distance/arrival.
            LinearLayout pipBar = new LinearLayout(this);
            pipBar.setOrientation(LinearLayout.HORIZONTAL);
            pipBar.setGravity(Gravity.CENTER_VERTICAL);
            pipBar.setBackgroundColor(dark ? 0xF21C1C1E : 0xF2FFFFFF);
            pipBar.setPadding(dp(10), dp(5), dp(10), dp(6));
            pipBottomEta = label("--", 17, true, cAccent);
            pipBar.addView(pipBottomEta);
            pipBottomSub = label("", 12, false, cInkSoft);
            pipBottomSub.setPadding(dp(8), 0, 0, 0);
            pipBottomSub.setMaxLines(1);
            pipBottomSub.setEllipsize(TextUtils.TruncateAt.END);
            pipBar.addView(pipBottomSub, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            FrameLayout.LayoutParams pbLp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            pbLp.gravity = Gravity.BOTTOM;
            root.addView(pipBar, pbLp);
            setContentView(root);
            paintPipOverlay();
            if (pipMap != null) pipMap.fitTrip();
        } else {
            pipMap = null;
            pipOverlay = null;
            pipArrow = null;
            pipDist = pipStreet = null;
            pipBottomEta = pipBottomSub = null;
            buildShell();
            showTab(TripState.get().active ? 1 : currentTab);
            updatePipParams();
        }
    }

    private void paintPipOverlay() {
        if (pipDist == null) return;
        TripState st = TripState.get();
        if (!st.active) {
            pipDist.setText("No trip");
            if (pipStreet != null) pipStreet.setText("");
            paintNavBars();
            return;
        }
        if (navState != null && currentRoute != null
                && navState.stepIndex >= 0
                && navState.stepIndex < currentRoute.steps.size()) {
            RouteLogic.Step step = currentRoute.steps.get(
                    NavLogic.bannerStepIndex(currentRoute.steps,
                            navState.stepIndex));
            if (pipArrow != null) {
                pipArrow.setArrow(NavLogic.arrowFor(step), Color.WHITE);
            }
            pipDist.setText(NavLogic.bannerDistanceLabel(
                    NavLogic.bannerDistanceM(currentRoute.steps,
                            navState), navState.arrived));
            if (pipStreet != null) {
                String street = step.name.isEmpty()
                        ? NavLogic.instruction(step) : step.name;
                if (navState.offRouteM
                        > NavLogic.OffRouteDetector.THRESHOLD_M) {
                    street += " \u00B7 Off route";
                }
                pipStreet.setText(street);
            }
        } else {
            if (pipArrow != null) {
                pipArrow.setArrow(NavLogic.Arrow.STRAIGHT,
                        Color.WHITE);
            }
            pipDist.setText(st.distanceM < 0 ? "--"
                    : Geo.formatDistance(st.distanceM));
            if (pipStreet != null) {
                pipStreet.setText("Head to " + st.placeName
                        + (routeKnown && !roadRoute
                                ? " \u00B7 offline guide" : ""));
            }
        }
        paintNavBars();
    }

    private void batteryCard(LinearLayout page) {
        PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
        boolean exempt = pm.isIgnoringBatteryOptimizations(getPackageName());
        LinearLayout c = card(page);
        c.addView(label(exempt ? "Battery: ready"
                : "Battery: one tap needed", 16, true,
                exempt ? cGood : cInk));
        TextView s = label(exempt
                ? "Android will not put Wake by CJVFX to sleep mid-trip."
                : "Some phones kill background apps to save battery. "
                + "Allow Wake by CJVFX to run unrestricted so your "
                + "wake-up is never missed.", 14, false, cInkSoft);
        s.setPadding(0, dp(4), 0, 0);
        c.addView(s);
        if (!exempt) {
            TextView b = softButton(c, "Allow unrestricted battery");
            b.setOnClickListener(v -> {
                Intent i = new Intent(
                        Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS);
                i.setData(Uri.parse("package:" + getPackageName()));
                try { startActivity(i); }
                catch (Exception e) {
                    startActivity(new Intent(
                            Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
                }
            });
        }
    }

    // ------------------------------------------------------------ history

    private void buildHistory(LinearLayout page) {
        header(page, "History", null);
        historyHost = new LinearLayout(this);
        historyHost.setOrientation(LinearLayout.VERTICAL);
        page.addView(historyHost);
        List<Store.TripRecord> list = store.history();
        if (list.isEmpty()) {
            LinearLayout c = card(historyHost);
            c.addView(label("No trips yet", 16, true, cInk));
            Store.Place last = store.lastPlace();
            int act = GuideLogic.nextAction(
                    TripState.get().active, store.places().size(),
                    last != null);
            TextView cta = primaryButton(c, GuideLogic.nextLabel(
                    act, last != null ? last.name
                            : TripState.get().placeName));
            cta.setOnClickListener(v -> {
                haptic(v);
                if (act == GuideLogic.VIEW_TRIP) showTab(1);
                else if (act == GuideLogic.START_LAST_PLACE
                        && last != null) startTrip(last);
                else if (act == GuideLogic.ADD_FIRST_PLACE) {
                    showAddPlace();
                } else {
                    showTab(0);
                }
            });
            return;
        }
        // Stats header
        int woke = 0, missed = 0;
        double savedM = 0;
        for (Store.TripRecord r : list) {
            if ("woke".equals(r.type)) woke++;
            if ("missed".equals(r.type)) missed++;
            savedM += TripLogic.estimatedSavedMeters(
                    r.type, r.radiusM, r.wokeDistanceM);
        }
        LinearLayout statsCard = card(historyHost);
        LinearLayout statsRow = new LinearLayout(this);
        statsRow.setOrientation(LinearLayout.HORIZONTAL);
        TextView wokeVal = statColumn(statsRow, "Times woken");
        wokeVal.setText(String.valueOf(woke));
        TextView totalVal = statColumn(statsRow, "Total trips");
        totalVal.setText(String.valueOf(list.size()));
        TextView missedVal = statColumn(statsRow, "Missed stops");
        missedVal.setText(String.valueOf(missed));
        if (missed > 0) missedVal.setTextColor(cError);
        statsCard.addView(statsRow);
        TextView saved = label("Estimated distance saved: "
                + Geo.formatDistance(savedM), 16, true, cInk);
        saved.setPadding(dp(2), dp(8), 0, 0);
        statsCard.addView(saved);
        SimpleDateFormat fmt = new SimpleDateFormat(
                "MMM d, yyyy \u00B7 h:mm a", Locale.US);
        for (Store.TripRecord r : list) {
            LinearLayout c = card(historyHost);
            c.addView(label(r.placeName, 16, true, cInk));
            boolean isMissed = "missed".equals(r.type);
            String detail = fmt.format(new Date(r.wokeAt)) + " \u00B7 "
                    + (isMissed
                    ? "Missed stop" + (r.wokeDistanceM >= 0
                            ? " \u2014 " + Geo.formatDistance(
                                    r.wokeDistanceM) + " past it"
                            : "")
                    : r.completed
                    ? "Woke " + (r.wokeDistanceM >= 0
                    ? Geo.formatDistance(r.wokeDistanceM) + " away"
                    : "at your stop")
                    : "Trip cancelled");
            TextView s = label(detail, 14, false,
                    isMissed ? cError
                            : r.completed ? cGood : cInkSoft);
            s.setPadding(0, dp(3), 0, 0);
            c.addView(s);
        }
        TextView clear = softButton(page, "Clear history");
        clear.setTextColor(cError);
        clear.setOnClickListener(v -> showDialog(new AlertDialog.Builder(this)
                .setTitle("Clear history?")
                .setPositiveButton("Clear", (d, w) -> {
                    store.clearHistory();
                    showTab(2);
                })
                .setNegativeButton("Cancel", null)
                ));
    }


    private void openSoundSettings() {
        try {
            startActivity(new Intent(Settings.ACTION_SOUND_SETTINGS));
        } catch (Exception e) {
            try {
                startActivity(new Intent(Settings.ACTION_SETTINGS));
            } catch (Exception ignored) {
                toast("Open phone Settings \u2192 Sound & vibration.");
            }
        }
    }

    /** Plain-words vibration diagnostics for the Settings screen. */
    private String vibrationDiagnostics() {
        StringBuilder sb = new StringBuilder("Vibration check:\n");
        sb.append("\u2022 Motor: ").append(AlertVibration.hasVibrator(this)
                ? "present" : "NOT reported by this phone").append("\n");
        sb.append("\u2022 Strength control: ")
                .append(AlertVibration.hasAmplitudeControl(this)
                        ? "yes (Wake uses full strength)"
                        : "no (phone uses its own strength)")
                .append("\n");
        try {
            AudioManager am = (AudioManager)
                    getSystemService(Context.AUDIO_SERVICE);
            String ringer = am == null ? "unknown"
                    : am.getRingerMode() == AudioManager.RINGER_MODE_NORMAL
                    ? "normal (ring)"
                    : am.getRingerMode() == AudioManager.RINGER_MODE_VIBRATE
                    ? "vibrate only" : "silent";
            sb.append("\u2022 Ringer mode: ").append(ringer).append("\n");
        } catch (Exception ignored) {}
        try {
            NotificationManager nm = (NotificationManager)
                    getSystemService(Context.NOTIFICATION_SERVICE);
            int f = nm == null ? NotificationManager.INTERRUPTION_FILTER_UNKNOWN
                    : nm.getCurrentInterruptionFilter();
            String dnd = f == NotificationManager.INTERRUPTION_FILTER_ALL
                    ? "off"
                    : f == NotificationManager.INTERRUPTION_FILTER_NONE
                    ? "ON \u2014 total silence"
                    : f == NotificationManager.INTERRUPTION_FILTER_PRIORITY
                    ? "ON \u2014 priority only"
                    : f == NotificationManager.INTERRUPTION_FILTER_ALARMS
                    ? "ON \u2014 alarms only"
                    : "unknown";
            sb.append("\u2022 Do Not Disturb: ").append(dnd).append("\n");
        } catch (Exception ignored) {}
        try {
            PowerManager pm = (PowerManager)
                    getSystemService(Context.POWER_SERVICE);
            sb.append("\u2022 Battery Saver: ")
                    .append(pm != null && pm.isPowerSaveMode()
                            ? "ON \u2014 can silence vibration"
                            : "off")
                    .append("\n");
        } catch (Exception ignored) {}
        try {
            int ring = Settings.System.getInt(getContentResolver(),
                    Settings.System.VIBRATE_WHEN_RINGING, -1);
            sb.append("\u2022 Ring vibration setting: ")
                    .append(ring == 1 ? "ON" : ring == 0
                            ? "OFF \u2014 turn it on in Sound & vibration"
                            : "not reported");
        } catch (Exception ignored) {}
        return sb.toString();
    }

    // ------------------------------------------------------------ settings

    private void buildSettings(LinearLayout page) {
        headerWithHelp(page, "Settings");
        LinearLayout alertBody = expandable(page, "Wake alert", true);

        // Wake alert type: Vibration / Sound / Both
        LinearLayout alertCard = card(alertBody);
        LinearLayout seg = new LinearLayout(this);
        seg.setOrientation(LinearLayout.HORIZONTAL);
        seg.setBackground(rounded(dark ? 0xFF2C2C2E : 0xFFEFEFF0, 12));
        seg.setPadding(dp(3), dp(3), dp(3), dp(3));
        String[] alertNames = {"Vibration", "Sound", "Both"};
        TextView[] segBtns = new TextView[3];
        for (int i = 0; i < 3; i++) {
            final int idx = i;
            TextView b = label(alertNames[i], 15, true, cInk);
            b.setGravity(Gravity.CENTER);
            b.setPadding(dp(8), dp(9), dp(8), dp(9));
            b.setOnClickListener(v -> {
                store.setAlertType(idx);
                paintSegment(segBtns, idx);
                toast(idx == Store.ALERT_VIBRATION
                        ? "Vibration only \u2014 silent wake-up."
                        : idx == Store.ALERT_SOUND
                        ? "Sound only."
                        : "Vibration and sound.");
            });
            segBtns[i] = b;
            seg.addView(b, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }
        paintSegment(segBtns, store.alertType());
        alertCard.addView(seg);
        TextView testVibration = softButton(alertCard, "Test vibration");
        testVibration.setOnClickListener(v -> {
            boolean started = AlertVibration.test(this);
            showDialog(new AlertDialog.Builder(this)
                    .setTitle(started ? "Vibrating now"
                            : "No vibration motor")
                    .setView(dialogBody(started
                            ? "This is the strongest wake-up vibration "
                            + "Wake can ask for \u2014 about 5 seconds, "
                            + "tried three ways (alarm, ringtone, plain).\n\n"
                            + "If you feel nothing at all, the phone "
                            + "itself is blocking vibration. Check:\n"
                            + "1. Phone Settings \u2192 Sound & vibration "
                            + "\u2192 Vibration intensity \u2014 turn Ring "
                            + "and Alarm vibration up (not off).\n"
                            + "2. Ring vibration / Vibrate for calls "
                            + "switched ON.\n"
                            + "3. Battery Saver off \u2014 it can silence "
                            + "vibration.\n"
                            + "4. Do Not Disturb off, or allow alarms "
                            + "through it."
                            : "This phone reports no vibration motor, "
                            + "so Wake can only wake you with sound."))
                    .setPositiveButton("Open Sound & vibration settings",
                            (d, w) -> openSoundSettings())
                    .setNegativeButton("OK", null)
                    );
        });
        // Tone + volume (used when sound is on)
        LinearLayout toneCard = card(alertBody);
        toneCard.addView(label("Alarm sound", 17, true, cInk));
        LinearLayout toneRow = new LinearLayout(this);
        toneRow.setOrientation(LinearLayout.HORIZONTAL);
        toneRow.setPadding(0, dp(10), 0, 0);
        String[] tones = {"Bright chime", "Soft chime"};
        TextView[] toneBtns = new TextView[2];
        for (int i = 0; i < 2; i++) {
            final int idx = i;
            TextView b = label(tones[i], 15, true, cAccent);
            b.setGravity(Gravity.CENTER);
            b.setPadding(dp(12), dp(9), dp(12), dp(9));
            b.setOnClickListener(v -> {
                store.setToneChoice(idx);
                paintChips(toneBtns, idx);
                if (!store.customSoundUri().isEmpty()) {
                    clearCustomSound();
                    toast("Using the " + tones[idx] + " again.");
                    showTab(3);
                }
            });
            toneBtns[i] = b;
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (i == 0) lp.rightMargin = dp(8);
            toneRow.addView(b, lp);
        }
        paintChips(toneBtns, store.customSoundUri().isEmpty()
                ? store.toneChoice() : -1);
        toneCard.addView(toneRow);
        TextView volLabel = label("Volume: " + store.volumePercent() + "%",
                15, false, cInk);
        volLabel.setPadding(0, dp(12), 0, 0);
        toneCard.addView(volLabel);
        SeekBar vol = new SeekBar(this);
        vol.setMax(90);
        vol.setProgress(store.volumePercent() - 10);
        vol.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int p,
                                                    boolean user) {
                store.setVolumePercent(p + 10);
                volLabel.setText("Volume: " + (p + 10) + "%");
            }
            @Override public void onStartTrackingTouch(SeekBar s) {}
            @Override public void onStopTrackingTouch(SeekBar s) {}
        });
        toneCard.addView(vol);

        // Custom wake sound from the phone (SAF, permission kept)
        TextView customTitle = label("Your own wake sound", 15, true, cInk);
        customTitle.setPadding(0, dp(10), 0, 0);
        toneCard.addView(customTitle);
        boolean hasCustom = !store.customSoundUri().isEmpty();
        TextView customName = label(hasCustom
                ? store.customSoundName()
                : "None chosen \u2014 the chime above is used.",
                14, false, hasCustom ? cGood : cInkSoft);
        customName.setPadding(0, dp(3), 0, dp(10));
        toneCard.addView(customName);
        LinearLayout customRow = new LinearLayout(this);
        customRow.setOrientation(LinearLayout.HORIZONTAL);
        TextView choose = smallButton(customRow,
                hasCustom ? "Choose a different sound" : "Choose a sound");
        choose.setOnClickListener(v -> pickCustomSound());
        TextView preview = smallButton(customRow, "Preview");
        preview.setOnClickListener(v -> previewSound());
        toneCard.addView(customRow);
        if (hasCustom) {
            TextView reset = softButton(toneCard,
                    "Reset to built-in chime");
            reset.setOnClickListener(v -> {
                clearCustomSound();
                toast("Back to the built-in chime.");
                showTab(3);
            });
        }

        LinearLayout tripBody = expandable(page, "Trip", false);
        // Early warning + default radius
        LinearLayout tripCard = card(tripBody);
        LinearLayout ewRow = new LinearLayout(this);
        ewRow.setOrientation(LinearLayout.HORIZONTAL);
        ewRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout ewTexts = new LinearLayout(this);
        ewTexts.setOrientation(LinearLayout.VERTICAL);
        ewTexts.addView(label("Early warning", 17, true, cInk));
        ewTexts.addView(label("A gentle heads-up at twice your radius: "
                + "\u201CGetting close.\u201D", 14, false, cInkSoft));
        ewRow.addView(ewTexts, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Switch ew = new Switch(this);
        ew.setChecked(store.earlyWarning());
        ew.setOnCheckedChangeListener((b, checked) ->
                store.setEarlyWarning(checked));
        ewRow.addView(ew);
        tripCard.addView(ewRow);

        TextView drLabel = label("Default wake radius for new places: "
                + Geo.formatDistance(store.defaultRadius()),
                15, false, cInk);
        drLabel.setPadding(0, dp(16), 0, 0);
        tripCard.addView(drLabel);
        SeekBar dr = new SeekBar(this);
        dr.setMax(4900);
        dr.setProgress((int) store.defaultRadius() - 100);
        dr.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int p,
                                                    boolean user) {
                store.setDefaultRadius(Geo.clampRadius(p + 100));
                drLabel.setText("Default wake radius for new places: "
                        + Geo.formatDistance(p + 100));
            }
            @Override public void onStartTrackingTouch(SeekBar s) {}
            @Override public void onStopTrackingTouch(SeekBar s) {}
        });
        tripCard.addView(dr);

        // Ride mode: General / Jeepney / Bus (honest approximation)
        LinearLayout rideCard = card(tripBody);
        rideCard.addView(label("Ride mode", 17, true, cInk));
        TextView rideNote = label("", 14, false, cInkSoft);
        rideNote.setPadding(0, dp(3), 0, dp(10));
        rideCard.addView(rideNote);
        LinearLayout rideSeg = new LinearLayout(this);
        rideSeg.setOrientation(LinearLayout.HORIZONTAL);
        rideSeg.setBackground(rounded(dark ? 0xFF2C2C2E : 0xFFEFEFF0, 12));
        rideSeg.setPadding(dp(3), dp(3), dp(3), dp(3));
        String[] rideNames = {"General", "Jeepney", "Bus"};
        TextView[] rideBtns = new TextView[3];
        Runnable paintRide = () -> {
            paintSegment(rideBtns, store.rideMode());
            rideNote.setText(TripLogic.rideModeNote(store.rideMode())
                    + " Suggested wake radius about "
                    + Geo.formatDistance(TripLogic
                            .rideModeSuggestedRadiusM(store.rideMode()))
                    + " \u2014 your saved places keep their own.");
        };
        for (int i = 0; i < 3; i++) {
            final int idx = i;
            TextView b = label(rideNames[i], 15, true, cInk);
            b.setGravity(Gravity.CENTER);
            b.setPadding(dp(8), dp(9), dp(8), dp(9));
            b.setOnClickListener(v -> {
                haptic(v);
                store.setRideMode(idx);
                paintRide.run();
            });
            rideBtns[i] = b;
            rideSeg.addView(b, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }
        rideCard.addView(rideSeg);
        paintRide.run();

        // Auto-start: opt-in watch + Quick Settings tile
        LinearLayout autoCard = card(tripBody);
        LinearLayout autoRow = new LinearLayout(this);
        autoRow.setOrientation(LinearLayout.HORIZONTAL);
        autoRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout autoTexts = new LinearLayout(this);
        autoTexts.setOrientation(LinearLayout.VERTICAL);
        autoTexts.addView(label("Auto-start trip", 17, true, cInk));
        autoTexts.addView(label("Off by default. Explained in Help.",
                13, false, cInkSoft));
        autoRow.addView(autoTexts, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Switch autoSwitch = new Switch(this);
        autoSwitch.setChecked(store.autoStartWatch());
        autoSwitch.setOnCheckedChangeListener((b, checked) -> {
            if (checked) enableWatch(autoSwitch);
            else {
                store.setAutoStartWatch(false);
                WatchService.stop(this);
            }
        });
        autoRow.addView(autoSwitch);
        autoCard.addView(autoRow);
        TextView tileBtn = softButton(autoCard,
                "Add Quick Settings tile");
        tileBtn.setOnClickListener(v -> requestTile());

        // Voice guidance toggle (default off)
        LinearLayout voiceCard = card(tripBody);
        LinearLayout voiceRow = new LinearLayout(this);
        voiceRow.setOrientation(LinearLayout.HORIZONTAL);
        voiceRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout voiceTexts = new LinearLayout(this);
        voiceTexts.setOrientation(LinearLayout.VERTICAL);
        voiceTexts.addView(label("Voice guidance", 17, true, cInk));
        voiceTexts.addView(label("Speak turns. Off by default.",
                13, false, cInkSoft));
        voiceRow.addView(voiceTexts, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Switch voiceSwitch = new Switch(this);
        voiceSwitch.setChecked(store.voiceGuidance());
        voiceSwitch.setOnCheckedChangeListener((b, checked) -> {
            store.setVoiceGuidance(checked);
            if (!checked) stopVoice();
            else speak("Voice guidance on.");
        });
        voiceRow.addView(voiceSwitch);
        voiceCard.addView(voiceRow);

        LinearLayout mapBody = expandable(page, "Map", false);
        // Map view: Navigation (tilt) / Flat / North-up
        LinearLayout mapCard = card(mapBody);
        mapCard.addView(label("Map view", 17, true, cInk));
        LinearLayout mapSeg = new LinearLayout(this);
        mapSeg.setOrientation(LinearLayout.HORIZONTAL);
        mapSeg.setBackground(rounded(dark ? 0xFF2C2C2E
                : 0xFFEFEFF0, 12));
        mapSeg.setPadding(dp(3), dp(3), dp(3), dp(3));
        String[] mapNames = {"Navigation", "Flat", "North-up"};
        TextView[] mapBtns = new TextView[3];
        for (int i = 0; i < 3; i++) {
            final int idx = i;
            TextView b = label(mapNames[i], 15, true, cInk);
            b.setGravity(Gravity.CENTER);
            b.setPadding(dp(8), dp(9), dp(8), dp(9));
            b.setOnClickListener(v -> {
                store.setNavigationView(idx != 2);
                store.setTiltView(idx == 0);
                paintSegment(mapBtns, idx);
                if (tripMap != null) {
                    tripMap.setNavigation(idx != 2);
                    tripMap.setTilt(idx == 0);
                }
                if (fullMap != null) {
                    fullMap.setNavigation(idx != 2);
                    fullMap.setTilt(idx == 0);
                }
                if (pipMap != null) {
                    pipMap.setNavigation(idx != 2);
                    pipMap.setTilt(idx == 0);
                }
                toast(idx == 0
                        ? "Navigation view \u2014 tilted, heading up."
                        : idx == 1
                        ? "Flat view \u2014 heading up."
                        : "North-up view.");
            });
            mapBtns[i] = b;
            mapSeg.addView(b, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }
        paintSegment(mapBtns, !store.navigationView() ? 2
                : store.tiltView() ? 0 : 1);
        mapCard.addView(mapSeg);

        // GPS update interval (Auto adaptive or fixed seconds)
        LinearLayout gpsCard = card(mapBody);
        gpsCard.addView(label("GPS update interval", 17, true, cInk));
        TextView gpsNote = label("", 14, false, cInkSoft);
        gpsNote.setPadding(0, dp(3), 0, dp(6));
        gpsCard.addView(gpsNote);
        LinearLayout gpsSeg = new LinearLayout(this);
        gpsSeg.setOrientation(LinearLayout.HORIZONTAL);
        gpsSeg.setBackground(rounded(dark ? 0xFF2C2C2E : 0xFFEFEFF0, 12));
        gpsSeg.setPadding(dp(3), dp(3), dp(3), dp(3));
        int[] gpsChoices = {0, 1, 3, 5, 10, 30};
        String[] gpsNames = {"Auto", "1s", "3s", "5s", "10s", "30s"};
        String[] gpsNotes = {
            "Auto checks rarely when far, often when near. "
                    + "Best battery. Recommended.",
            "Every 1 second: smoothest navigation, highest "
                    + "battery use.",
            "Every 3 seconds: smooth navigation, high "
                    + "battery use.",
            "Every 5 seconds: good balance for navigation "
                    + "and battery.",
            "Every 10 seconds: lighter on battery; turns "
                    + "update less often.",
            "Every 30 seconds: lightest on battery; "
                    + "navigation updates in steps."};
        TextView[] gpsBtns = new TextView[gpsChoices.length];
        Runnable paintGps = () -> {
            int sel = 0;
            for (int i = 0; i < gpsChoices.length; i++) {
                if (gpsChoices[i] == store.gpsIntervalSec()) sel = i;
            }
            paintSegment(gpsBtns, sel);
            gpsNote.setText(gpsNotes[sel]);
        };
        for (int i = 0; i < gpsChoices.length; i++) {
            final int sec = gpsChoices[i];
            TextView b = label(gpsNames[i], 15, true, cInk);
            b.setGravity(Gravity.CENTER);
            b.setPadding(dp(4), dp(9), dp(4), dp(9));
            b.setOnClickListener(v -> {
                store.setGpsIntervalSec(sec);
                paintGps.run();
            });
            gpsBtns[i] = b;
            gpsSeg.addView(b, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }
        gpsCard.addView(gpsSeg);
        paintGps.run();

        offlineCard(expandable(page, "Offline maps", false));

        LinearLayout lookBody = expandable(page, "Appearance", false);
        // Theme
        LinearLayout themeCard = card(lookBody);
        themeCard.addView(label("Appearance", 17, true, cInk));
        LinearLayout themeSeg = new LinearLayout(this);
        themeSeg.setOrientation(LinearLayout.HORIZONTAL);
        themeSeg.setBackground(rounded(dark ? 0xFF2C2C2E : 0xFFEFEFF0, 12));
        themeSeg.setPadding(dp(3), dp(3), dp(3), dp(3));
        LinearLayout.LayoutParams tsLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        tsLp.topMargin = dp(10);
        String[] themeNames = {"Automatic", "Light", "Dark"};
        TextView[] themeBtns = new TextView[3];
        for (int i = 0; i < 3; i++) {
            final int idx = i;
            TextView b = label(themeNames[i], 15, true, cInk);
            b.setGravity(Gravity.CENTER);
            b.setPadding(dp(8), dp(9), dp(8), dp(9));
            b.setOnClickListener(v -> {
                store.setThemeMode(idx);
                recreate();
            });
            themeBtns[i] = b;
            themeSeg.addView(b, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }
        paintSegment(themeBtns, store.themeMode());
        themeCard.addView(themeSeg, tsLp);

        TextView accentTitle = label("Accent color", 15, true, cInk);
        accentTitle.setPadding(0, dp(16), 0, dp(8));
        themeCard.addView(accentTitle);
        LinearLayout accentRow = new LinearLayout(this);
        accentRow.setOrientation(LinearLayout.HORIZONTAL);
        String[] accentNames = {"Violet", "Blue", "Teal",
                "Orange", "Pink"};
        int[] accentColors = {0xFF7C3AED, 0xFF007AFF, 0xFF0E9594,
                0xFFF97316, 0xFFEC4899};
        for (int i = 0; i < accentNames.length; i++) {
            final int idx = i;
            TextView sw = label(store.accentTheme() == i
                    ? "\u2713" : "", 16, true, Color.WHITE);
            sw.setGravity(Gravity.CENTER);
            sw.setContentDescription(accentNames[i]);
            android.graphics.drawable.GradientDrawable g =
                    new android.graphics.drawable.GradientDrawable();
            g.setShape(android.graphics.drawable.GradientDrawable.OVAL);
            g.setColor(accentColors[i]);
            sw.setBackground(g);
            LinearLayout.LayoutParams slp =
                    new LinearLayout.LayoutParams(dp(44), dp(44));
            if (i > 0) slp.leftMargin = dp(12);
            accentRow.addView(sw, slp);
            sw.setOnClickListener(v -> {
                haptic(v);
                store.setAccentTheme(idx);
                toast(accentNames[idx] + " accent.");
                recreate();
            });
        }
        themeCard.addView(accentRow);

        LinearLayout hapRow = new LinearLayout(this);
        hapRow.setOrientation(LinearLayout.HORIZONTAL);
        hapRow.setGravity(Gravity.CENTER_VERTICAL);
        hapRow.setPadding(0, dp(16), 0, 0);
        LinearLayout hapTexts = new LinearLayout(this);
        hapTexts.setOrientation(LinearLayout.VERTICAL);
        hapTexts.addView(label("Haptic taps", 15, true, cInk));
        hapTexts.addView(label("A gentle buzz when you tap "
                + "tabs and buttons.", 13, false, cInkSoft));
        hapRow.addView(hapTexts, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Switch hapSwitch = new Switch(this);
        hapSwitch.setChecked(store.haptics());
        hapSwitch.setOnCheckedChangeListener((b, checked) -> {
            store.setHaptics(checked);
            if (checked) haptic(b);
        });
        hapRow.addView(hapSwitch);
        themeCard.addView(hapRow);

        LinearLayout animRow = new LinearLayout(this);
        animRow.setOrientation(LinearLayout.HORIZONTAL);
        animRow.setGravity(Gravity.CENTER_VERTICAL);
        animRow.setPadding(0, dp(12), 0, 0);
        LinearLayout animTexts = new LinearLayout(this);
        animTexts.setOrientation(LinearLayout.VERTICAL);
        animTexts.addView(label("Animations", 15, true, cInk));
        animTexts.addView(label("Smooth page and progress "
                + "motion. Your phone's animator setting is "
                + "always respected.", 13, false, cInkSoft));
        animRow.addView(animTexts, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Switch animSwitch = new Switch(this);
        animSwitch.setChecked(store.animations());
        animSwitch.setOnCheckedChangeListener((b, checked) ->
                store.setAnimations(checked));
        animRow.addView(animSwitch);
        themeCard.addView(animRow);

        readinessCard(page);

        LinearLayout about = card(expandable(page, "About", false));
        TextView aboutText = label(
                "Wake by CJVFX v" + appVersionName()
                + "\nWake up at your stop.\n\n"
                + "Made by Carl Justine Dagohoy / CJVFX\n\n"
                + "Works offline \u2014 online just makes it "
                + "better. Online: fresher maps, weather, "
                + "updates.\n\n"
                + "Privacy: your places, trips, saved routes "
                + "and crash reports stay on your phone \u2014 "
                + "no account, no tracking. Only when you use "
                + "them, place search sends your search text to "
                + "OpenStreetMap, road routes send the start "
                + "and stop coordinates to OSRM, weather sends "
                + "your stop's coordinates to Open-Meteo, and "
                + "map tiles are fetched from OpenStreetMap. "
                + "Nothing is fetched in the background for "
                + "weather.\n\n"
                + "Map data \u00A9 OpenStreetMap contributors; "
                + "weather by Open-Meteo.",
                14, false, cInkSoft);
        aboutText.setPadding(0, dp(6), 0, 0);
        about.addView(aboutText);
        TextView guide = softButton(about, "Help");
        guide.setOnClickListener(v -> showHelpMenu());
        TextView checkUpdates = softButton(about, "Check for updates");
        checkUpdates.setOnClickListener(v -> checkForUpdates());
        TextView whatsNew = softButton(about, "What's new");
        whatsNew.setOnClickListener(v -> {
            haptic(v);
            showWhatsNew();
        });
        TextView crashBtn = softButton(about,
                store.lastCrashReport().isEmpty()
                        ? "Copy crash report (none saved)"
                        : "Copy crash report");
        crashBtn.setOnClickListener(v -> {
            haptic(v);
            copyCrashReport();
        });
        TextView reportBtn = softButton(about, "Report a problem");
        reportBtn.setOnClickListener(v -> {
            haptic(v);
            FeedbackReport.show(this, "Wake by CJVFX");
        });
    }

    private TextView smallButton(LinearLayout row, String text) {
        TextView b = label(text, 15, true, cAccent);
        b.setGravity(Gravity.CENTER);
        b.setBackground(rounded(cAccentSoft, 14));
        b.setPadding(dp(12), dp(10), dp(12), dp(10));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        if (row.getChildCount() > 0) lp.leftMargin = dp(8);
        row.addView(b, lp);
        return b;
    }

    private void pickCustomSound() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("audio/*");
        try {
            startActivityForResult(i, REQ_PICK_SOUND);
        } catch (Exception e) {
            toast("No file picker found on this phone.");
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode,
                                    Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (FeedbackReport.handleActivityResult(
                this, requestCode, resultCode, data)) return;
        if (requestCode != REQ_PICK_SOUND
                || resultCode != RESULT_OK || data == null) return;
        Uri uri = data.getData();
        if (uri == null) return;
        try {
            getContentResolver().takePersistableUriPermission(uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION);
        } catch (Exception ignored) {}
        String name = "Custom sound";
        try (Cursor cur = getContentResolver().query(uri,
                new String[]{OpenableColumns.DISPLAY_NAME},
                null, null, null)) {
            if (cur != null && cur.moveToFirst()) {
                String n = cur.getString(0);
                if (n != null && !n.isEmpty()) name = n;
            }
        } catch (Exception ignored) {}
        store.setCustomSound(uri.toString(), name);
        toast("Wake sound set to " + name + ".");
        showTab(3);
    }

    private void clearCustomSound() {
        String uri = store.customSoundUri();
        if (!uri.isEmpty()) {
            try {
                getContentResolver().releasePersistableUriPermission(
                        Uri.parse(uri),
                        Intent.FLAG_GRANT_READ_URI_PERMISSION);
            } catch (Exception ignored) {}
        }
        store.clearCustomSound();
    }

    private void previewSound() {
        stopPreview();
        try {
            previewPlayer = new MediaPlayer();
            previewPlayer.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(
                            AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build());
            String custom = store.customSoundUri();
            if (!custom.isEmpty()) {
                previewPlayer.setDataSource(this, Uri.parse(custom));
                previewPlayer.prepare();
            } else {
                android.content.res.AssetFileDescriptor afd =
                        getResources().openRawResourceFd(
                                store.toneChoice() == 1
                                        ? R.raw.wake_tone_soft
                                        : R.raw.wake_tone);
                previewPlayer.setDataSource(afd.getFileDescriptor(),
                        afd.getStartOffset(), afd.getLength());
                afd.close();
                previewPlayer.prepare();
            }
            previewPlayer.setVolume(0.8f, 0.8f);
            previewPlayer.start();
            toast("Playing preview\u2026");
            new Handler(Looper.getMainLooper())
                    .postDelayed(this::stopPreview, 6000);
        } catch (Exception e) {
            stopPreview();
            toast("Could not play that sound. The built-in chime "
                    + "will be used if it fails at wake time.");
        }
    }

    private void stopPreview() {
        if (previewPlayer != null) {
            try { previewPlayer.stop(); } catch (Exception ignored) {}
            previewPlayer.release();
            previewPlayer = null;
        }
    }

    private void enableWatch(Switch autoSwitch) {
        if (store.places().isEmpty()) {
            autoSwitch.setChecked(false);
            toast("Save a place first \u2014 auto-start needs a "
                    + "last place to wake you at.");
            return;
        }
        if (!hasLocationPermission()) {
            autoSwitch.setChecked(false);
            toast("Allow location first, then turn auto-start on.");
            ensurePermissions();
            return;
        }
        store.setAutoStartWatch(true);
        WatchService.start(this);
        Store.Place last = store.lastPlace();
        toast("Auto-start on. Watching for a ride"
                + (last != null ? " to " + last.name : "") + ".");
    }

    private void requestTile() {
        if (Build.VERSION.SDK_INT >= 33) {
            try {
                android.app.StatusBarManager sbm =
                        getSystemService(android.app.StatusBarManager.class);
                sbm.requestAddTileService(
                        new ComponentName(this, WakeTileService.class),
                        "Wake trip",
                        Icon.createWithResource(this,
                                R.drawable.ic_tab_trip),
                        Executors.newSingleThreadExecutor(),
                        result -> runOnUiThread(() -> toast(
                                result == android.app.StatusBarManager
                                        .TILE_ADD_REQUEST_RESULT_TILE_ADDED
                                ? "Tile added. Swipe down twice to use it."
                                : "If the tile is not there, edit your "
                                        + "Quick Settings tiles and add "
                                        + "\u201CWake trip\u201D.")));
                return;
            } catch (Exception ignored) {}
        }
        toast("Swipe down twice, tap Edit, and add the "
                + "\u201CWake trip\u201D tile.");
    }

    private void paintSegment(TextView[] btns, int selected) {
        for (int i = 0; i < btns.length; i++) {
            if (i == selected) {
                btns[i].setBackground(rounded(cSurface, 10));
                btns[i].setTextColor(cInk);
            } else {
                btns[i].setBackground(null);
                btns[i].setTextColor(cInkSoft);
            }
        }
    }

    private void paintChips(TextView[] btns, int selected) {
        for (int i = 0; i < btns.length; i++) {
            boolean sel = i == selected;
            btns[i].setBackground(rounded(sel ? cAccent
                    : (cAccentSoft), 20));
            btns[i].setTextColor(sel ? Color.WHITE : cAccent);
        }
    }

    // Guide re-opening lives in showGuide(false): it never
    // resets the first-run flag.
}
