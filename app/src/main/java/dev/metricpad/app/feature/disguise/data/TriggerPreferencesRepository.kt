package dev.metricpad.app.feature.disguise.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dev.metricpad.app.feature.disguise.TriggerConfig
import dev.metricpad.app.feature.disguise.TriggerGesture
import dev.metricpad.app.feature.disguise.TriggerInputMode
import dev.metricpad.app.feature.disguise.domain.UnitCategory
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.triggerPrefsStore: DataStore<Preferences> by preferencesDataStore(
    name = "metricpad_utility_rules"
)

/**
 * Persists only the neutral gesture/unit-pair recipe in DataStore.
 * Never stores passphrases, PINs, or hashes.
 */
class TriggerPreferencesRepository(context: Context) {
    private val store = context.applicationContext.triggerPrefsStore

    val triggerConfig: Flow<TriggerConfig> = store.data.map { prefs ->
        val category = prefs[KEY_CATEGORY]?.let { runCatching { UnitCategory.valueOf(it) }.getOrNull() }
            ?: UnitCategory.TEMPERATURE
        val fromUnitId = prefs[KEY_FROM_UNIT] ?: "temp_c"
        val toUnitId = prefs[KEY_TO_UNIT] ?: "temp_f"
        val gesture = prefs[KEY_GESTURE]?.let { runCatching { TriggerGesture.valueOf(it) }.getOrNull() }
            ?: TriggerGesture.LONG_PRESS_RESULT
        val inputMode = prefs[KEY_INPUT_MODE]?.let { runCatching { TriggerInputMode.valueOf(it) }.getOrNull() }
            ?: TriggerInputMode.KEYPAD_PIN

        TriggerConfig(
            category = category,
            fromUnitId = fromUnitId,
            toUnitId = toUnitId,
            gesture = gesture,
            inputMode = inputMode
        )
    }

    suspend fun saveConfig(config: TriggerConfig) {
        store.edit { prefs ->
            prefs[KEY_CATEGORY] = config.category.name
            prefs[KEY_FROM_UNIT] = config.fromUnitId
            prefs[KEY_TO_UNIT] = config.toUnitId
            prefs[KEY_GESTURE] = config.gesture.name
            prefs[KEY_INPUT_MODE] = config.inputMode.name
        }
    }

    companion object {
        private val KEY_CATEGORY = stringPreferencesKey("rule_cat")
        private val KEY_FROM_UNIT = stringPreferencesKey("rule_u1")
        private val KEY_TO_UNIT = stringPreferencesKey("rule_u2")
        private val KEY_GESTURE = stringPreferencesKey("rule_g")
        private val KEY_INPUT_MODE = stringPreferencesKey("rule_m")
    }
}
