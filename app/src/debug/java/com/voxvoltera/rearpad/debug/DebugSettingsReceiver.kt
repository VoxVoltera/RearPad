package com.voxvoltera.rearpad.debug

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import com.voxvoltera.rearpad.model.SettingsJson
import com.voxvoltera.rearpad.settings.SettingsStore

// Debug builds only: seeds settings over adb, e.g. `am broadcast -n com.voxvoltera.rearpad/.debug.DebugSettingsReceiver --es json '{}'`.
class DebugSettingsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val json = intent.getStringExtra("json") ?: return
        val settings = try { SettingsJson.decode(json) } catch (e: Exception) { return }
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                SettingsStore(context.applicationContext).update { settings }
            } finally {
                pending.finish()
            }
        }
    }
}
