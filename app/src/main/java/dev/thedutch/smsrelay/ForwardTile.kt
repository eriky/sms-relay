package dev.thedutch.smsrelay

import android.content.ComponentName
import android.content.Context
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

/** Quick Settings tile: swipe down from the top of the screen and tap to pause or resume. */
class ForwardTile : TileService() {

    override fun onStartListening() = show()

    override fun onClick() {
        val store = Store.get(this)
        store.enabled = !store.enabled
        // A choice made by hand: leaving the area must not undo it.
        store.areaAuto = false
        show()
    }

    private fun show() {
        val tile = qsTile ?: return
        val store = Store.get(this)
        tile.state = if (store.enabled) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = getString(R.string.tile_label)
        if (Build.VERSION.SDK_INT >= 29) {
            tile.subtitle =
                if (store.enabled) getString(R.string.tile_on, store.sentToday(), store.dailyLimit)
                else getString(R.string.tile_off)
        }
        tile.updateTile()
    }

    companion object {
        /** Asks Android to redraw the tile after the state changed somewhere else. */
        fun refresh(context: Context) {
            runCatching {
                requestListeningState(context, ComponentName(context, ForwardTile::class.java))
            }
        }
    }
}
