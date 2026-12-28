package dev.drift.launcher;

import android.app.PendingIntent;
import android.content.Intent;
import android.os.Build;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

/**
 * A tile for the quick-settings panel (add it with the pencil icon): one tap opens the assistant over whatever is
 * on the screen. It is another way to call the assistant without a button on the home screen.
 */
public final class AssistantTileService extends TileService {
    @Override public void onStartListening() {
        Tile tile = getQsTile();
        if (tile != null) {
            tile.setState(Tile.STATE_INACTIVE);
            tile.updateTile();
        }
    }

    @Override @SuppressWarnings("deprecation") public void onClick() {
        Intent i = new Intent(this, AssistantActivity.class);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                startActivityAndCollapse(PendingIntent.getActivity(this, 0, i,
                    PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT));
            } else {
                startActivityAndCollapse(i);
            }
        } catch (RuntimeException ignored) {
            // the panel could not hand over: nothing else to do
        }
    }
}
