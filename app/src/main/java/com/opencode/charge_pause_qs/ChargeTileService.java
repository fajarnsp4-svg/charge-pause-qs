package com.opencode.charge_pause_qs;

import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

public class ChargeTileService extends TileService {

    @Override
    public void onTileAdded() {
        super.onTileAdded();
        refresh();
    }

    @Override
    public void onStartListening() {
        super.onStartListening();
        refresh();
    }

    @Override
    public void onClick() {
        super.onClick();
        Tile tile = getQsTile();
        if (tile == null) return;

        // Optimistic: ubah tampilan tile seketika di main thread, tanpa menunggu su.
        final boolean wantPause = tile.getState() != Tile.STATE_ACTIVE;
        apply(tile, wantPause, true);

        new Thread(() -> {
            Su.State s = Su.toggleAndRead(wantPause);
            Tile t = getQsTile();
            if (t != null) apply(t, s.paused(), s.available());
            BatteryOverlayService.sync(ChargeTileService.this, s.paused(), s.overlay());
        }).start();
    }

    private void refresh() {
        new Thread(() -> {
            Su.State s = Su.readState();
            Tile t = getQsTile();
            if (t != null) apply(t, s.paused(), s.available());
        }).start();
    }

    private static void apply(Tile tile, boolean paused, boolean available) {
        tile.setLabel("Bypass Charging");
        if (!available) {
            tile.setState(Tile.STATE_UNAVAILABLE);
            tile.setSubtitle("Node tidak ada");
        } else if (paused) {
            tile.setState(Tile.STATE_ACTIVE);
            tile.setSubtitle("Bypass aktif");
        } else {
            tile.setState(Tile.STATE_INACTIVE);
            tile.setSubtitle("Mengisi normal");
        }
        tile.updateTile();
    }
}
