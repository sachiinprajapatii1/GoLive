package com.sachin.golive

import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

/**
 * Quick Settings tile (swipe down) -> nothing is drawn on the game screen.
 * Live  : tap = stop stream
 * Idle  : tap = open GoLive to start (Android needs a screen-capture consent each session)
 */
class StreamTile : TileService() {

    override fun onStartListening() = refresh()

    override fun onClick() {
        val st = StreamService.state.value
        if (st == StreamState.LIVE || st == StreamState.CONNECTING) {
            startService(Intent(this, StreamService::class.java).setAction(StreamService.ACTION_STOP))
            qsTile?.apply { state = Tile.STATE_INACTIVE; label = "GoLive"; updateTile() }
        } else {
            val i = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (Build.VERSION.SDK_INT >= 34) {
                startActivityAndCollapse(
                    PendingIntent.getActivity(this, 0, i, PendingIntent.FLAG_IMMUTABLE)
                )
            } else {
                @Suppress("DEPRECATION") startActivityAndCollapse(i)
            }
        }
    }

    private fun refresh() {
        val live = StreamService.state.value == StreamState.LIVE ||
                StreamService.state.value == StreamState.CONNECTING
        qsTile?.apply {
            state = if (live) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
            label = if (live) "Stop GoLive" else "GoLive"
            updateTile()
        }
    }
}
