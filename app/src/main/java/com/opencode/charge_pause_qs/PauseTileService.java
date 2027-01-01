package com.opencode.charge_pause_qs;

import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

public class PauseTileService extends TileService {

    @Override
    public void onStartListening() {
        super.onStartListening();
        refresh();
    }

    @Override
    public void onClick() {
        super.onClick();
        new Thread(() -> {
            Su.toggle();
            refresh();
            BatteryOverlayService.sync(this);
        }).start();
    }

    private void refresh() {
        Tile tile = getQsTile();
        if (tile == null) return;
        boolean paused = Su.isPaused();
        boolean available = Su.isAvailable();
        tile.setLabel("Jeda Isi Daya");
        if (!available) {
            tile.setState(Tile.STATE_UNAVAILABLE);
            tile.setSubtitle("Node tidak ada");
        } else if (paused) {
            tile.setState(Tile.STATE_ACTIVE);
            tile.setSubtitle("Pengisian dijeda");
        } else {
            tile.setState(Tile.STATE_INACTIVE);
            tile.setSubtitle("Mengisi normal");
        }
        tile.updateTile();
    }
}
