package com.voxvoltera.rearpad.settings

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import com.voxvoltera.rearpad.model.SettingsJson
import com.voxvoltera.rearpad.model.TouchpadSettings

private val Context.dataStore by preferencesDataStore(name = "rearpad_settings")
private val SETTINGS_JSON = stringPreferencesKey("settings_json")

class SettingsStore(private val context: Context) {
    val flow: Flow<TouchpadSettings> = context.dataStore.data.map { prefs ->
        prefs[SETTINGS_JSON]?.let(SettingsJson::decode) ?: TouchpadSettings()
    }

    suspend fun update(transform: (TouchpadSettings) -> TouchpadSettings) {
        context.dataStore.edit { prefs ->
            val current = prefs[SETTINGS_JSON]?.let(SettingsJson::decode) ?: TouchpadSettings()
            prefs[SETTINGS_JSON] = SettingsJson.encode(transform(current))
        }
    }
}
