package com.cjd.ziijhaywake;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Resumes an active trip (and the opt-in watch) after restart. */
public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (!Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction())) return;
        Store store = new Store(context);
        long placeId = store.activeTripPlaceId();
        if (placeId >= 0 && store.placeById(placeId) != null) {
            TripService.start(context, placeId);
        }
        if (store.autoStartWatch()) {
            WatchService.start(context);
        }
    }
}
