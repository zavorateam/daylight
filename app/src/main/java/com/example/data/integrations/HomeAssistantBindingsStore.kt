package com.example.data.integrations

import android.content.Context
import android.content.SharedPreferences

/**
 * Persists user-selected Home Assistant entity bindings locally in SharedPreferences.
 * Stores only entity IDs (never access tokens or credentials).
 */
interface HaBindingsStorage {
    fun load(): HomeAssistantBindings
    fun save(bindings: HomeAssistantBindings)
}

class InMemoryHaBindingsStore(
    initial: HomeAssistantBindings = HomeAssistantBindings()
) : HaBindingsStorage {
    private var current: HomeAssistantBindings = initial
    override fun load(): HomeAssistantBindings = current
    override fun save(bindings: HomeAssistantBindings) {
        current = bindings
    }
}

class HomeAssistantBindingsStore(context: Context) : HaBindingsStorage {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    override fun load(): HomeAssistantBindings = HomeAssistantBindings(
        lightSensorEntityId = prefs.getString(KEY_LIGHT_SENSOR, null)?.takeIf { it.isNotBlank() },
        sleepSensorEntityId = prefs.getString(KEY_SLEEP_SENSOR, null)?.takeIf { it.isNotBlank() },
        wakeLightEntityId = prefs.getString(KEY_WAKE_LIGHT, null)?.takeIf { it.isNotBlank() },
        routineSwitchEntityId = prefs.getString(KEY_ROUTINE_SWITCH, null)?.takeIf { it.isNotBlank() },
        sleepSignalEntityIds = HaSleepSignalKind.values().mapNotNull { kind ->
            prefs.getStringSet(sleepSignalKey(kind), null)
                ?.filter { it.isNotBlank() }?.toSet()?.takeIf { it.isNotEmpty() }?.let { kind to it }
        }.toMap()
    )

    override fun save(bindings: HomeAssistantBindings) {
        prefs.edit()
            .putString(KEY_LIGHT_SENSOR, bindings.lightSensorEntityId)
            .putString(KEY_SLEEP_SENSOR, bindings.sleepSensorEntityId)
            .putString(KEY_WAKE_LIGHT, bindings.wakeLightEntityId)
            .putString(KEY_ROUTINE_SWITCH, bindings.routineSwitchEntityId)
            .also { editor ->
                HaSleepSignalKind.values().forEach { kind ->
                    editor.putStringSet(sleepSignalKey(kind), bindings.sleepSignalEntityIds[kind]?.toMutableSet())
                }
            }
            .apply()
    }

    companion object {
        private const val PREFS_NAME = "daylight_ha_bindings"
        private const val KEY_LIGHT_SENSOR = "light_sensor_entity_id"
        private const val KEY_SLEEP_SENSOR = "sleep_sensor_entity_id"
        private const val KEY_WAKE_LIGHT = "wake_light_entity_id"
        private const val KEY_ROUTINE_SWITCH = "routine_switch_entity_id"
        private fun sleepSignalKey(kind: HaSleepSignalKind): String = "sleep_signal_${kind.name.lowercase(java.util.Locale.ROOT)}_entity_id"
    }
}
