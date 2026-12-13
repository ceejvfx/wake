package com.cjd.ziijhaywake;

import android.app.Activity;
import android.app.Dialog;
import android.content.DialogInterface;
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
import android.widget.ScrollView;
import android.widget.TextView;

/**
 * Wake's modern dialog: a custom Dialog with a 24dp rounded
 * card, iOS-style stacked pill buttons and a dimmed
 * background — no stock AlertDialog look anywhere. Colors
 * resolve from the app theme attrs, so light/dark both work.
 *
 * The content sits in a scroll capped at 55% of the screen
 * height, so a long Help / guide / form body scrolls inside
 * the card while the title and buttons stay pinned and
 * visible on every phone size. Back and tapping outside
 * dismiss; dismissing never cancels running work (a progress
 * dialog only hides, the work keeps going).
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

    /** A list row was tapped (the dialog is already gone). */
    public interface ItemListener {
        void onItem(int which);
    }

    private WakeDialog() {}

    public static Dialog show(Activity activity, String title,
                              View content, Button... buttons) {
        return show(activity, title, content, null, buttons);
    }

    public static Dialog show(Activity activity, String title,
                              View content,
                              DialogInterface.OnCancelListener onCancel,
                              Button... buttons) {
        int ink = attr(activity, R.attr.appInk, Color.BLACK);
        int accentInk = attr(activity, R.attr.appAccentInk,
                Color.WHITE);
        int error = attr(activity, R.attr.appError, 0xFFE5484D);

        LinearLayout root = new LinearLayout(activity);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundResource(R.drawable.card_bg);
        root.setPadding(dp(activity, 22), dp(activity, 22),
                dp(activity, 22), dp(activity, 22));

        boolean hasTitle = title != null && !title.isEmpty();
        if (hasTitle) {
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
            CappedScrollView scroll = new CappedScrollView(activity);
            scroll.addView(unwrap(content));
            LinearLayout.LayoutParams clp =
                    new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT);
            clp.topMargin = dp(activity, hasTitle ? 10 : 0);
            root.addView(scroll, clp);
        }
        TextView[] btnViews = new TextView[buttons.length];
        for (int i = 0; i < buttons.length; i++) {
            Button b = buttons[i];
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
            btnViews[i] = btn;
        }

        Dialog dialog = new Dialog(activity);
        dialog.setContentView(root);
        dialog.setCancelable(true);
        dialog.setCanceledOnTouchOutside(true);
        if (onCancel != null) dialog.setOnCancelListener(onCancel);
        Window w = dialog.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(
                    new ColorDrawable(Color.TRANSPARENT));
            w.setDimAmount(0.5f);
            w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            w.setSoftInputMode(WindowManager.LayoutParams
                    .SOFT_INPUT_ADJUST_RESIZE);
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
        // Dismiss first, then run the action, so an action
        // that opens another dialog never stacks on this one.
        for (int i = 0; i < buttons.length; i++) {
            final Button b = buttons[i];
            btnViews[i].setOnClickListener(v -> {
                if (b.dismiss) dialog.dismiss();
                if (b.onClick != null) b.onClick.run();
            });
        }
        dialog.show();
        return dialog;
    }

    /** Title + plain message body (15sp), stacked buttons. */
    public static Dialog showMessage(Activity activity,
                                     String title, String message,
                                     Button... buttons) {
        TextView body = null;
        if (message != null && !message.isEmpty()) {
            body = new TextView(activity);
            body.setText(message);
            body.setTextSize(15);
            body.setLineSpacing(0, 1.15f);
            body.setTextColor(attr(activity, R.attr.appInk,
                    Color.BLACK));
        }
        return show(activity, title, body, buttons);
    }

    /**
     * Title + tappable list rows in the card (the modern
     * replacement for the old stock item list). Rows scroll
     * inside the capped body; buttons stay pinned below.
     * Tapping a row dismisses, then reports the choice.
     */
    public static Dialog showList(Activity activity, String title,
                                  String[] items,
                                  ItemListener listener,
                                  Button... buttons) {
        int ink = attr(activity, R.attr.appInk, Color.BLACK);
        int line = attr(activity, R.attr.appLine, 0xFFDCDCE0);
        TypedValue tv = new TypedValue();
        int ripple = activity.getTheme().resolveAttribute(
                android.R.attr.selectableItemBackground, tv, true)
                ? tv.resourceId : 0;

        LinearLayout rows = new LinearLayout(activity);
        rows.setOrientation(LinearLayout.VERTICAL);
        final Dialog[] holder = new Dialog[1];
        for (int i = 0; i < items.length; i++) {
            final int which = i;
            TextView row = new TextView(activity);
            row.setText(items[i]);
            row.setTextSize(16);
            row.setTextColor(ink);
            row.setPadding(dp(activity, 2), dp(activity, 14),
                    dp(activity, 2), dp(activity, 14));
            if (ripple != 0) row.setBackgroundResource(ripple);
            row.setOnClickListener(v -> {
                if (holder[0] != null) holder[0].dismiss();
                if (listener != null) listener.onItem(which);
            });
            rows.addView(row, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT));
            if (i < items.length - 1) {
                View divider = new View(activity);
                divider.setBackgroundColor(line);
                rows.addView(divider,
                        new LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                Math.max(1, dp(activity, 1))));
            }
        }
        Dialog dialog = show(activity, title, rows, buttons);
        holder[0] = dialog;
        return dialog;
    }

    /** A caller-supplied ScrollView gives up its one child, so
     *  the card's own capped scroll is the only scroller. */
    private static View unwrap(View content) {
        if (content instanceof ScrollView) {
            ScrollView sv = (ScrollView) content;
            if (sv.getChildCount() == 1) {
                View child = sv.getChildAt(0);
                sv.removeView(child);
                return child;
            }
        }
        return content;
    }

    /** Body scroll capped at 55% of the screen height, so the
     *  title and pinned buttons are always reachable. */
    private static final class CappedScrollView
            extends ScrollView {
        CappedScrollView(Activity a) { super(a); }

        @Override protected void onMeasure(int w, int h) {
            int max = (int) (getResources()
                    .getDisplayMetrics().heightPixels * 0.55f);
            super.onMeasure(w, View.MeasureSpec.makeMeasureSpec(
                    max, View.MeasureSpec.AT_MOST));
        }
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
