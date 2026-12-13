package com.cjd.ziijhaywake;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Wake's modern dialog (v0.28): a custom Dialog with a 24dp
 * rounded card, iOS-style stacked pill buttons and a dimmed
 * background — no stock AlertDialog look. Colors resolve
 * from the app theme attrs, so light/dark both work.
 * Reusable: pass a title, any content view, and buttons.
 */
public final class WakeDialog {

    public enum Style { PRIMARY, SOFT, DESTRUCTIVE }

    public static final class Button {
        public final String text;
        public final Style style;
        public final Runnable onClick;
        /** True (default): tapping dismisses the dialog. */
        public boolean dismiss = true;

        public Button(String text, Style style, Runnable onClick) {
            this.text = text;
            this.style = style;
            this.onClick = onClick;
        }

        public Button keepOpen() { dismiss = false; return this; }
    }

    private WakeDialog() {}

    public static Dialog show(Activity activity, String title,
                              View content, Button... buttons) {
        int ink = attr(activity, R.attr.appInk, Color.BLACK);
        int accentInk = attr(activity, R.attr.appAccentInk,
                Color.WHITE);
        int error = attr(activity, R.attr.appError, 0xFFE5484D);

        LinearLayout root = new LinearLayout(activity);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundResource(R.drawable.card_bg);
        root.setPadding(dp(activity, 22), dp(activity, 20),
                dp(activity, 22), dp(activity, 16));

        if (title != null && !title.isEmpty()) {
            TextView t = new TextView(activity);
            t.setText(title);
            t.setTextSize(19);
            t.setTypeface(Typeface.DEFAULT_BOLD);
            t.setTextColor(ink);
            root.addView(t, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        if (content != null) {
            LinearLayout.LayoutParams clp =
                    new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT);
            clp.topMargin = dp(activity, 10);
            root.addView(content, clp);
        }
        for (Button b : buttons) {
            TextView btn = new TextView(activity);
            btn.setText(b.text);
            btn.setTextSize(16);
            btn.setTypeface(Typeface.DEFAULT_BOLD);
            btn.setGravity(Gravity.CENTER);
            btn.setPadding(dp(activity, 14), dp(activity, 13),
                    dp(activity, 14), dp(activity, 13));
            switch (b.style) {
                case PRIMARY:
                    btn.setBackgroundResource(
                            R.drawable.btn_primary);
                    btn.setTextColor(accentInk);
                    break;
                case DESTRUCTIVE:
                    btn.setBackgroundResource(R.drawable.btn_soft);
                    btn.setTextColor(error);
                    break;
                default:
                    btn.setBackgroundResource(R.drawable.btn_soft);
                    btn.setTextColor(ink);
                    break;
            }
            LinearLayout.LayoutParams blp =
                    new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT);
            blp.topMargin = dp(activity, 10);
            root.addView(btn, blp);
            btn.setOnClickListener(v -> {
                if (b.onClick != null) b.onClick.run();
            });
        }

        Dialog dialog = new Dialog(activity);
        dialog.setContentView(root);
        dialog.setCancelable(true);
        dialog.setCanceledOnTouchOutside(true);
        Window w = dialog.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(
                    new ColorDrawable(Color.TRANSPARENT));
            w.setDimAmount(0.5f);
            w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            int screenW = activity.getResources()
                    .getDisplayMetrics().widthPixels;
            int width = Math.min(dp(activity, 420),
                    (int) (screenW * 0.9f));
            w.setLayout(width,
                    WindowManager.LayoutParams.WRAP_CONTENT);
            w.setGravity(Gravity.CENTER);
            w.setWindowAnimations(
                    android.R.style.Animation_Dialog);
        }
        // Wire dismiss-after-tap now that the dialog exists.
        for (int i = 0; i < buttons.length; i++) {
            final Button b = buttons[i];
            View btn = root.getChildAt(root.getChildCount()
                    - buttons.length + i);
            btn.setOnClickListener(v -> {
                if (b.dismiss) dialog.dismiss();
                if (b.onClick != null) b.onClick.run();
            });
        }
        dialog.show();
        return dialog;
    }

    private static int attr(Activity a, int attrId, int fallback) {
        TypedValue tv = new TypedValue();
        return a.getTheme().resolveAttribute(attrId, tv, true)
                ? tv.data : fallback;
    }

    private static int dp(Activity a, int v) {
        return Math.round(v * a.getResources()
                .getDisplayMetrics().density);
    }
}
