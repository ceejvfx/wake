package com.cjd.ziijhaywake;

import android.content.Context;
import android.media.AudioAttributes;
import android.os.Build;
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

    /** Settings "Test vibration": two strong pulses, alarm path. */
    static boolean test(Context ctx) {
        return vibrateAlarm(ctx, new long[]{0, 450, 180, 450}, -1);
    }

    static void cancel(Context ctx) {
        Vibrator v = vibrator(ctx);
        if (v != null) {
            try { v.cancel(); } catch (Exception ignored) {}
        }
    }
}
