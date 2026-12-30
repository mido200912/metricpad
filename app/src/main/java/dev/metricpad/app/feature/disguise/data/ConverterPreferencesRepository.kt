package dev.metricpad.app.feature.disguise.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dev.metricpad.app.feature.disguise.domain.DecimalPrecision
import dev.metricpad.app.feature.disguise.domain.UnitCategory
import dev.metricpad.app.ui.theme.AppThemeMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

private val Context.converterPrefsStore: DataStore<Preferences> by preferencesDataStore(
    name = "metricpad_converter_prefs"
)

@Serializable
data class RecentConversion(
    val id: Long,
    val categoryName: String,
    val fromUnitId: String,
    val fromSymbol: String,
    val toUnitId: String,
    val toSymbol: String,
    val inputText: String,
    val resultText: String
)

data class ConverterPreferences(
    val themeMode: AppThemeMode = AppThemeMode.DARK,
    val precision: DecimalPrecision = DecimalPrecision.AUTO,
    val lastCategory: UnitCategory = UnitCategory.LENGTH,
    val lastFromUnitId: String? = null,
    val lastToUnitId: String? = null,
    val recentConversions: List<RecentConversion> = emptyList()
)

/**
 * Stores strictly non-sensitive cover utility settings (theme, precision, recent unit conversions).
 * Never stores cryptographic material or sensitive user data.
 */
class ConverterPreferencesRepository(context: Context) {
    private val store = context.applicationContext.converterPrefsStore
    private val json = Json { ignoreUnknownKeys = true }

    val preferences: Flow<ConverterPreferences> = store.data.map { prefs ->
        val theme = prefs[KEY_THEME]?.let { runCatching { AppThemeMode.valueOf(it) }.getOrNull() }
            ?: AppThemeMode.DARK
        val precision = prefs[KEY_PRECISION]?.let { runCatching { DecimalPrecision.valueOf(it) }.getOrNull() }
            ?: DecimalPrecision.AUTO
        val category = prefs[KEY_CATEGORY]?.let { runCatching { UnitCategory.valueOf(it) }.getOrNull() }
            ?: UnitCategory.LENGTH
        val recents = prefs[KEY_RECENTS]?.let { raw ->
            runCatching { json.decodeFromString<List<RecentConversion>>(raw) }.getOrDefault(emptyList())
        } ?: emptyList()

        ConverterPreferences(
            themeMode = theme,
            precision = precision,
            lastCategory = category,
            lastFromUnitId = prefs[KEY_FROM_UNIT],
            lastToUnitId = prefs[KEY_TO_UNIT],
            recentConversions = recents
        )
    }

    suspend fun setThemeMode(mode: AppThemeMode) {
        store.edit { it[KEY_THEME] = mode.name }
    }

    suspend fun setPrecision(precision: DecimalPrecision) {
        store.edit { it[KEY_PRECISION] = precision.name }
    }

    suspend fun setLastSelection(category: UnitCategory, fromUnitId: String, toUnitId: String) {
        store.edit {
            it[KEY_CATEGORY] = category.name
            it[KEY_FROM_UNIT] = fromUnitId
            it[KEY_TO_UNIT] = toUnitId
        }
    }

    suspend fun addRecent(entry: RecentConversion) {
        store.edit { prefs ->
            val current = prefs[KEY_RECENTS]?.let { raw ->
                runCatching { json.decodeFromString<List<RecentConversion>>(raw) }.getOrDefault(emptyList())
            } ?: emptyList()

            val deduplicated = current.filterNot {
                it.fromUnitId == entry.fromUnitId &&
                    it.toUnitId == entry.toUnitId &&
                    it.inputText == entry.inputText
            }
            val updated = (listOf(entry) + deduplicated).take(MAX_RECENTS)
            prefs[KEY_RECENTS] = json.encodeToString(updated)
        }
    }

    suspend fun clearRecents() {
        store.edit { it.remove(KEY_RECENTS) }
    }

    companion object {
        private const val MAX_RECENTS = 15
        private val KEY_THEME = stringPreferencesKey("theme_mode")
        private val KEY_PRECISION = stringPreferencesKey("decimal_precision")
        private val KEY_CATEGORY = stringPreferencesKey("last_category")
        private val KEY_FROM_UNIT = stringPreferencesKey("last_from_unit")
        private val KEY_TO_UNIT = stringPreferencesKey("last_to_unit")
        private val KEY_RECENTS = stringPreferencesKey("recent_conversions")
    }
}
