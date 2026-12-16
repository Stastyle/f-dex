package com.stastyle.fdex;

import android.app.PendingIntent;
import android.content.Intent;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

/** The quick-settings tile: off → opens DeX on the phone's screen, on → ends it. */
public final class FdexTileService extends TileService implements DexController.Listener {

    @Override
    public void onTileAdded() {
        Tiles.setAdded(this, FdexTileService.class, true);
    }

    @Override
    public void onTileRemoved() {
        Tiles.setAdded(this, FdexTileService.class, false);
    }

    @Override
    public void onStartListening() {
        Tiles.setAdded(this, FdexTileService.class, true);  // shown, so it is there
        DexController.get(this).addListener(this);
        refresh();
    }

    @Override
    public void onStopListening() {
        DexController.get(this).removeListener(this);
    }

    @Override
    public void onDexStateChanged(DexController.State state) {
        refresh();
    }

    @Override
    public void onClick() {
        DexController dex = DexController.get(this);
        if (dex.isActive()) {
            dex.stop();
            return;
        }
        Runnable open = () -> startActivityAndCollapse(PendingIntent.getActivity(this, 0,
                new Intent(this, DexActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE));
        if (isLocked()) {
            unlockAndRun(open);
        } else {
            open.run();
        }
    }

    private void refresh() {
        Tile tile = getQsTile();
        if (tile == null) return;
        DexController.State state = DexController.get(this).state();
        tile.setState(state == DexController.State.OFF ? Tile.STATE_INACTIVE : Tile.STATE_ACTIVE);
        tile.setSubtitle(getString(state == DexController.State.ON ? R.string.tile_on
                : state == DexController.State.CONNECTING ? R.string.tile_connecting : R.string.tile_off));
        tile.updateTile();
    }
}
