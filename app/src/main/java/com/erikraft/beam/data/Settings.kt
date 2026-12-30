package com.erikraft.beam.data
import android.content.Context
import androidx.datastore.preferences.core.*
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore by preferencesDataStore("beam_settings")
data class BeamSettings(
    val autoMode: Boolean = true, val sounds: Boolean = true, val animations: Boolean = true,
    val confirmBeforeReceive: Boolean = true, val keepHistory: Boolean = true,
    val deviceName: String = ""
)
class SettingsRepository(private val context: Context) {
    private object Keys {
        val auto = booleanPreferencesKey("auto_mode"); val sounds = booleanPreferencesKey("sounds")
        val anim = booleanPreferencesKey("animations"); val confirm = booleanPreferencesKey("confirm")
        val history = booleanPreferencesKey("history"); val name = stringPreferencesKey("device_name")
    }
    val settings: Flow<BeamSettings> = context.dataStore.data.map { p ->
        BeamSettings(p[Keys.auto] ?: true, p[Keys.sounds] ?: true, p[Keys.anim] ?: true,
            p[Keys.confirm] ?: true, p[Keys.history] ?: true, p[Keys.name] ?: "")
    }
    suspend fun update(transform: (BeamSettings) -> BeamSettings, current: BeamSettings) {
        val s = transform(current)
        context.dataStore.edit { p ->
            p[Keys.auto] = s.autoMode; p[Keys.sounds] = s.sounds; p[Keys.anim] = s.animations
            p[Keys.confirm] = s.confirmBeforeReceive; p[Keys.history] = s.keepHistory; p[Keys.name] = s.deviceName
        }
    }
}
