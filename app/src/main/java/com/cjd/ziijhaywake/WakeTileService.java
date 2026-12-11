package com.cjd.ziijhaywake;

import android.app.PendingIntent;
import android.content.Intent;
import android.graphics.drawable.Icon;
import android.os.Build;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

/**
 * Quick Settings tile: one tap starts a trip to your last place
 * (or opens the running trip). The tile opens the app with an
 * auto-start request, because starting a foreground location
 * service directly from a tile is blocked on newer Android;
 * the app then starts the trip in the foreground.
 */
public class WakeTileService extends TileService {

    public static final String EXTRA_AUTOSTART_LAST = "autostartLast";

    @Override
    public void onStartListening() {
        super.onStartListening();
        refreshTile();
    }

    private void refreshTile() {
        Tile tile = getQsTile();
        if (tile == null) return;
        Store store = new Store(this);
        Store.Place last = store.lastPlace();
        boolean active = TripState.get().active
                || store.activeTripPlaceId() >= 0;
        tile.setLabel("Wake trip");
        tile.setIcon(Icon.createWithResource(this,
                R.drawable.ic_tab_trip));
        if (Build.VERSION.SDK_INT >= 29) {
            tile.setSubtitle(active ? "Trip running"
                    : last != null ? "To " + last.name
                    : "Save a place first");
        }
        tile.setState(active ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
        tile.updateTile();
    }

    @Override
    public void onClick() {
        super.onClick();
        Intent i = new Intent(this, MainActivity.class);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        i.putExtra(EXTRA_AUTOSTART_LAST, true);
        if (Build.VERSION.SDK_INT >= 34) {
            PendingIntent pi = PendingIntent.getActivity(this, 30, i,
                    PendingIntent.FLAG_UPDATE_CURRENT
                            | PendingIntent.FLAG_IMMUTABLE);
            startActivityAndCollapse(pi);
        } else {
            //noinspection deprecation
            startActivityAndCollapse(i);
        }
    }
}
