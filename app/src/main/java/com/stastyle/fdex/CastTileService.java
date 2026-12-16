package com.stastyle.fdex;

import android.app.PendingIntent;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

/** The cast tile: off → finds the Chromecast and casts the screen, on → stops casting. */
public final class CastTileService extends TileService implements CastController.Listener {

    @Override
    public void onTileAdded() {
        Tiles.setAdded(this, CastTileService.class, true);
    }

    @Override
    public void onTileRemoved() {
        Tiles.setAdded(this, CastTileService.class, false);
    }

    @Override
    public void onStartListening() {
        Tiles.setAdded(this, CastTileService.class, true);  // shown, so it is there
        CastController.get(this).addListener(this);
        refresh();
    }

    @Override
    public void onStopListening() {
        CastController.get(this).removeListener(this);
    }

    @Override
    public void onCastStateChanged(CastController.State state) {
        refresh();
    }

    @Override
    public void onClick() {
        CastController cast = CastController.get(this);
        if (cast.isActive()) {
            cast.stop();
            return;
        }
        Runnable open = () -> startActivityAndCollapse(PendingIntent.getActivity(this, 0,
                CastActivity.intent(this, false), PendingIntent.FLAG_IMMUTABLE));
        if (isLocked()) {
            unlockAndRun(open);
        } else {
            open.run();
        }
    }

    private void refresh() {
        Tile tile = getQsTile();
        if (tile == null) return;
        CastController cast = CastController.get(this);
        CastController.State state = cast.state();
        tile.setState(state == CastController.State.OFF ? Tile.STATE_INACTIVE : Tile.STATE_ACTIVE);
        String name = cast.deviceName();
        tile.setSubtitle(state == CastController.State.ON && name != null ? name
                : getString(state == CastController.State.CONNECTING ? R.string.tile_connecting : R.string.tile_off));
        tile.updateTile();
    }
}
