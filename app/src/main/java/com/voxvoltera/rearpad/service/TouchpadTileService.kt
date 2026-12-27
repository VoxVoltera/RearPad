package com.voxvoltera.rearpad.service

import android.app.PendingIntent
import android.content.Intent
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import com.voxvoltera.rearpad.MainActivity
import com.voxvoltera.rearpad.R

class TouchpadTileService : TileService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var listening: Job? = null

    override fun onStartListening() {
        // A NO_* left over from an earlier click is stale once the service is up again.
        if (TouchpadController.state.value != TouchpadState.ON && TouchpadController.state.value != TouchpadState.OFF &&
            TouchpadService.instance != null
        ) TouchpadController.set(TouchpadState.OFF)
        listening = scope.launch { TouchpadController.state.collect { render(it) } }
    }

    override fun onStopListening() {
        listening?.cancel()
    }

    override fun onClick() {
        TouchpadController.toggle(this)
        val state = TouchpadController.state.value
        if (state == TouchpadState.NO_ACCESSIBILITY || state == TouchpadState.NO_SHIZUKU || state == TouchpadState.NO_COVER) {
            val intent = Intent(this, MainActivity::class.java)
                .putExtra(MainActivity.EXTRA_REASON, state.name)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val pending = PendingIntent.getActivity(
                this, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            startActivityAndCollapse(pending)
        }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun render(state: TouchpadState) {
        val tile = qsTile ?: return
        // Never UNAVAILABLE: SystemUI drops clicks on it, so a NO_* tile could not recover.
        tile.state = if (state == TouchpadState.ON) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.subtitle = when (state) {
            TouchpadState.NO_ACCESSIBILITY -> "Accessibility off"
            TouchpadState.NO_SHIZUKU -> "Shizuku not ready"
            TouchpadState.NO_COVER -> "No cover display"
            else -> null
        }
        tile.label = getString(R.string.tile_label)
        tile.updateTile()
    }
}
