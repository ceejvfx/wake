package com.cjd.ziijhaywake;

import android.content.Context;
import android.media.AudioAttributes;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.VibrationAttributes;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.os.VibratorManager;

/**
 * Wake-up vibration, done as an ALARM.
 *
 * The old code called vibrator.vibrate(effect) with no usage
 * attributes. Android treats that as an ordinary/media vibration:
 * it is suppressed by silent mode, Do Not Disturb, the phone's
 * vibration-intensity settings, and background-vibration limits —
 * while the alarm SOUND, which already used USAGE_ALARM, rang
 * through. Result on real phones: sound works, vibration does not.
 *
 * Fix: vibrate with USAGE_ALARM attributes (VibrationAttributes on
 * Android 13+, AudioAttributes on older versions), explicit full
 * amplitude, and a fresh Vibrator lookup on every call so a null
 * cached at service start can never silently disable it.
 */
final class AlertVibration {

    private AlertVibration() {}

    static Vibrator vibrator(Context ctx) {
        try {
            if (Build.VERSION.SDK_INT >= 31) {
                VibratorManager vm = (VibratorManager) ctx
                        .getSystemService(Context.VIBRATOR_MANAGER_SERVICE);
                if (vm != null) return vm.getDefaultVibrator();
            }
            return (Vibrator) ctx.getSystemService(Context.VIBRATOR_SERVICE);
        } catch (Exception e) {
            return null;
        }
    }

    static boolean hasVibrator(Context ctx) {
        Vibrator v = vibrator(ctx);
        return v != null && v.hasVibrator();
    }

    /**
     * Vibrates an on/off timing pattern (starts with a delay, then
     * alternates on/off) at full amplitude. repeatIndex 0 loops the
     * whole pattern until cancel(); -1 plays it once.
     * Returns false only when the phone reports no vibrator.
     */
    static boolean vibrateAlarm(Context ctx, long[] timings,
                                int repeatIndex) {
        Vibrator v = vibrator(ctx);
        if (v == null || !v.hasVibrator()) return false;
        int[] amplitudes = new int[timings.length];
        for (int i = 0; i < timings.length; i++) {
            // Even entries are the off/delay segments.
            amplitudes[i] = (i % 2 == 1) ? 255 : 0;
        }
        VibrationEffect effect = VibrationEffect.createWaveform(
                timings, amplitudes, repeatIndex);
        try {
            if (Build.VERSION.SDK_INT >= 33) {
                v.vibrate(effect, new VibrationAttributes.Builder()
                        .setUsage(VibrationAttributes.USAGE_ALARM)
                        .build());
            } else {
                v.vibrate(effect, new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(
                                AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build());
            }
        } catch (Exception e) {
            // Never let an attributes quirk on some OEM build kill
            // the vibration entirely: plain call as last resort.
            try { v.vibrate(effect); } catch (Exception ignored) {}
        }
        return true;
    }

    /** One short buzz (early warning). */
    static boolean buzz(Context ctx, long ms) {
        return vibrateAlarm(ctx, new long[]{0, ms}, -1);
    }

    static boolean hasAmplitudeControl(Context ctx) {
        Vibrator v = vibrator(ctx);
        return v != null && v.hasVibrator() && v.hasAmplitudeControl();
    }

    /** One waveform at full amplitude with a given usage. */
    private static boolean vibrateUsage(Context ctx, long[] timings,
                                        int usage) {
        Vibrator v = vibrator(ctx);
        if (v == null || !v.hasVibrator()) return false;
        int[] amplitudes = new int[timings.length];
        for (int i = 0; i < timings.length; i++) {
            amplitudes[i] = (i % 2 == 1) ? 255 : 0;
        }
        VibrationEffect effect = VibrationEffect.createWaveform(
                timings, amplitudes, -1);
        try {
            if (usage < 0) {
                v.vibrate(effect);
            } else if (Build.VERSION.SDK_INT >= 33) {
                v.vibrate(effect, new VibrationAttributes.Builder()
                        .setUsage(usage).build());
            } else {
                v.vibrate(effect, new AudioAttributes.Builder()
                        .setUsage(usage)
                        .setContentType(
                                AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build());
            }
        } catch (Exception e) {
            try { v.vibrate(effect); } catch (Exception ignored) {}
        }
        return true;
    }

    /**
     * Settings "Test vibration": the strongest pattern we can ask
     * for — long continuous max-amplitude buzzes, tried through
     * every usage route in turn (alarm, then ringtone, then plain),
     * because some phones silence one route (e.g. alarm vibration
     * intensity set to off) while another still works. Runs from
     * the foreground Settings screen. About 5 seconds total.
     */
    static boolean test(Context ctx) {
        if (!hasVibrator(ctx)) return false;
        final Context app = ctx.getApplicationContext();
        final long[] strong = {0, 1400};
        int alarm = Build.VERSION.SDK_INT >= 33
                ? VibrationAttributes.USAGE_ALARM
                : AudioAttributes.USAGE_ALARM;
        int ring = Build.VERSION.SDK_INT >= 33
                ? VibrationAttributes.USAGE_RINGTONE
                : AudioAttributes.USAGE_NOTIFICATION_RINGTONE;
        vibrateUsage(app, strong, alarm);
        Handler h = new Handler(Looper.getMainLooper());
        h.postDelayed(() -> vibrateUsage(app, strong, ring), 1700);
        h.postDelayed(() -> vibrateUsage(app, new long[]{0, 2000}, -1),
                3400);
        return true;
    }

    static void cancel(Context ctx) {
        Vibrator v = vibrator(ctx);
        if (v != null) {
            try { v.cancel(); } catch (Exception ignored) {}
        }
    }
}
