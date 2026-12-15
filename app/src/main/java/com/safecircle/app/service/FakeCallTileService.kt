package com.safecircle.app.service

import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.util.Log
import com.safecircle.app.SafeCircleApp

/**
 * Quick Settings tile: swipe down, tap "Fake call", and the phone rings after the delay chosen
 * on the Safety screen. Tapping it while a fake call is waiting cancels it.
 */
class FakeCallTileService : TileService() {

    private val settings get() = (application as SafeCircleApp).container.fakeCalls

    override fun onStartListening() = refresh()

    override fun onClick() {
        if (FakeCallService.phase.value != FakeCallService.Phase.Idle) {
            FakeCallService.stop(this)
        } else {
            val ok = FakeCallService.start(this, settings.caller.value.id, settings.delaySeconds.value)
            if (!ok) Log.w("FakeCall", "Tile: Android didn't allow the fake call to start")
        }
        refresh()
    }

    private fun refresh() {
        val tile = qsTile ?: return
        val waiting = FakeCallService.phase.value != FakeCallService.Phase.Idle
        tile.state = if (waiting) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        if (Build.VERSION.SDK_INT >= 29) {
            tile.subtitle = if (waiting) "Tap to cancel" else settings.caller.value.name
        }
        tile.updateTile()
    }
}
