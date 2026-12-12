package com.cjd.ziijhaywake;

import java.util.Locale;

/** Small helpers for showing numbers and times the way people
 *  expect them. Pattern follows K-Task v0.12 / Gx v0.16. */
public final class Friendly {

    private Friendly() {
    }

    /** 1234567 -> "1.2 MB", 4600000000 -> "4.3 GB" */
    public static String formatBytes(long bytes) {
        if (bytes < 0) bytes = 0;
        final String[] units = {"B", "KB", "MB", "GB", "TB"};
        double value = bytes;
        int unit = 0;
        while (value >= 1024 && unit < units.length - 1) {
            value /= 1024;
            unit++;
        }
        if (unit == 0) return bytes + " B";
        String num = String.format(Locale.US, "%.1f", value);
        if (num.endsWith(".0")) num = num.substring(0, num.length() - 2);
        return num + " " + units[unit];
    }

    /** An epoch time as a clock: "3:40 PM". */
    public static String formatClock(long epochMs) {
        java.text.SimpleDateFormat f =
                new java.text.SimpleDateFormat("h:mm a", Locale.US);
        return f.format(new java.util.Date(epochMs));
    }

    /** An epoch time for lists: "Today \u00B7 3:40 PM",
     *  "Yesterday \u00B7 9:05 AM", or "Dec 4 \u00B7 3:40 PM". */
    public static String formatWhen(long epochMs) {
        java.util.Calendar then = java.util.Calendar.getInstance();
        then.setTimeInMillis(epochMs);
        java.util.Calendar now = java.util.Calendar.getInstance();
        String day;
        if (sameDay(then, now)) {
            day = "Today";
        } else {
            now.add(java.util.Calendar.DAY_OF_YEAR, -1);
            if (sameDay(then, now)) {
                day = "Yesterday";
            } else {
                day = new java.text.SimpleDateFormat("MMM d", Locale.US)
                        .format(new java.util.Date(epochMs));
            }
        }
        return day + " \u00B7 " + formatClock(epochMs);
    }

    private static boolean sameDay(java.util.Calendar a,
                                   java.util.Calendar b) {
        return a.get(java.util.Calendar.YEAR) == b.get(java.util.Calendar.YEAR)
                && a.get(java.util.Calendar.DAY_OF_YEAR)
                == b.get(java.util.Calendar.DAY_OF_YEAR);
    }
}
