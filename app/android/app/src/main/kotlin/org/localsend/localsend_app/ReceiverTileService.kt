package org.localsend.localsend_app

import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

/// Quick Settings tile that turns background receiving on and off.
class ReceiverTileService : TileService() {
    override fun onStartListening() {
        super.onStartListening()
        update()
    }

    override fun onClick() {
        super.onClick()
        val on = !ReceiverSettings.get(this, ReceiverSettings.BACKGROUND)
        ReceiverSettings.set(this, ReceiverSettings.BACKGROUND, on)
        if (on) ReceiverService.start(this) else ReceiverService.stop(this)
        update()
    }

    private fun update() {
        val tile = qsTile ?: return
        tile.state = if (ReceiverSettings.get(this, ReceiverSettings.BACKGROUND)) {
            Tile.STATE_ACTIVE
        } else {
            Tile.STATE_INACTIVE
        }
        tile.updateTile()
    }
}
