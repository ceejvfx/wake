package com.cjd.ziijhaywake;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Full-screen wake screen, shown over the lock screen. */
public class WakeActivity extends Activity {

    // Predictive-back callback on Android 13+ (kept as Object
    // so older phones never load that class).
    private Object backCallback;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true);
            setTurnScreenOn(true);
        }
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
                | WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED
                | WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON);

        buildUi();
        registerBackCallback();
    }

    /**
     * Back deliberately does nothing on the wake screen: a
     * half-asleep press must not dismiss the alarm or drop
     * the rider back to the lock screen. Only "I'm awake"
     * and "Snooze 2 minutes" leave this screen.
     */
    private void handleBack() {
        // Stay on the wake screen.
    }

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
        super.onDestroy();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        buildUi(); // e.g. normal wake escalating to missed-stop
    }

    private void buildUi() {
        String place = getIntent().getStringExtra("placeName");
        double dist = getIntent().getDoubleExtra("distanceM", -1);
        boolean missed = getIntent().getBooleanExtra("missed", false)
                || TripState.get().missed;
        if (place == null) place = TripState.get().placeName;

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER);
        root.setBackgroundColor(missed ? 0xFF3B0A14 : 0xFF1B1035);
        int pad = dp(28);
        root.setPadding(pad, pad, pad, pad);

        MiniMascotView mascot = new MiniMascotView(this);
        mascot.setMood(MiniMascotView.Mood.ALARM);
        root.addView(mascot, new LinearLayout.LayoutParams(dp(190), dp(190)));

        TextView title = text(missed ? "You passed your stop!"
                : "Wake up!", missed ? 34 : 40, true, Color.WHITE);
        root.addView(title);
        TextView sub = text(missed
                ? "Get off at the next safe stop, then head back to "
                        + place + "."
                : "You are near " + place,
                22, false, missed ? 0xFFFFD6DC : 0xFFD8CCFF);
        sub.setPadding(0, dp(8), 0, 0);
        root.addView(sub);
        if (dist >= 0) {
            TextView d = text(missed
                    ? "You are now about " + Geo.formatDistance(dist)
                            + " from " + place + ", past your stop."
                    : Geo.formatDistance(dist) + " away",
                    17, false, missed ? 0xFFF2A9B8 : 0xFFB9A8E8);
            d.setPadding(0, dp(6), 0, 0);
            root.addView(d);
        }

        TextView awake = button("I'm awake", 0xFF34C759, Color.WHITE);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(60));
        lp.topMargin = dp(36);
        root.addView(awake, lp);
        awake.setOnClickListener(v -> {
            if (new Store(this).haptics()) {
                v.performHapticFeedback(
                        HapticFeedbackConstants.CONFIRM);
            }
            TripService.send(this, TripService.ACTION_AWAKE);
            finish();
        });

        TextView snooze = button("Snooze 2 minutes", 0x33FFFFFF, Color.WHITE);
        LinearLayout.LayoutParams lp2 = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(54));
        lp2.topMargin = dp(14);
        root.addView(snooze, lp2);
        snooze.setOnClickListener(v -> {
            if (new Store(this).haptics()) {
                v.performHapticFeedback(
                        HapticFeedbackConstants.KEYBOARD_TAP);
            }
            TripService.send(this, TripService.ACTION_SNOOZE);
            finish();
        });

        setContentView(root);
        Store store = new Store(this);
        if (store.animations()) {
            root.setAlpha(0f);
            root.animate().alpha(1f).setDuration(300).start();
            mascot.setScaleX(0.85f);
            mascot.setScaleY(0.85f);
            mascot.animate().scaleX(1f).scaleY(1f)
                    .setDuration(450).start();
        }
    }

    private TextView text(String s, float sp, boolean bold, int color) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setGravity(Gravity.CENTER);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    private TextView button(String s, int bg, int fg) {
        TextView t = text(s, 19, true, fg);
        android.graphics.drawable.GradientDrawable g =
                new android.graphics.drawable.GradientDrawable();
        g.setColor(bg);
        g.setCornerRadius(dp(16));
        t.setBackground(g);
        t.setGravity(Gravity.CENTER);
        return t;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
