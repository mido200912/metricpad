package dev.metricpad.app.feature.disguise

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import dev.metricpad.app.feature.disguise.data.ConverterPreferencesRepository
import dev.metricpad.app.feature.disguise.data.RecentConversion
import dev.metricpad.app.feature.disguise.domain.DecimalPrecision
import dev.metricpad.app.feature.disguise.domain.MeasurementUnit
import dev.metricpad.app.feature.disguise.domain.UnitCatalog
import dev.metricpad.app.feature.disguise.domain.UnitCategory
import dev.metricpad.app.feature.disguise.domain.UnitConversionEngine
import dev.metricpad.app.ui.theme.AppThemeMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ConverterUiState(
    val category: UnitCategory = UnitCategory.LENGTH,
    val fromUnit: MeasurementUnit = UnitCatalog.defaultPairFor(UnitCategory.LENGTH).first,
    val toUnit: MeasurementUnit = UnitCatalog.defaultPairFor(UnitCategory.LENGTH).second,
    val inputText: String = "1",
    val resultText: String = UnitConversionEngine.formatResult(
        UnitConversionEngine.convert(
            "1",
            UnitCatalog.defaultPairFor(UnitCategory.LENGTH).first,
            UnitCatalog.defaultPairFor(UnitCategory.LENGTH).second
        ),
        DecimalPrecision.AUTO
    ),
    val precision: DecimalPrecision = DecimalPrecision.AUTO,
    val themeMode: AppThemeMode = AppThemeMode.DARK,
    val recents: List<RecentConversion> = emptyList()
)

class ConverterViewModel(
    private val prefsRepo: ConverterPreferencesRepository,
    private val triggerBridge: StealthTriggerBridge = NoOpStealthTriggerBridge
) : ViewModel() {

    private val _uiState = MutableStateFlow(ConverterUiState())
    val uiState: StateFlow<ConverterUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            val initial = prefsRepo.preferences.first()
            val defaults = UnitCatalog.defaultPairFor(initial.lastCategory)
            val from = initial.lastFromUnitId
                ?.let(UnitCatalog::unitById)
                ?.takeIf { it.category == initial.lastCategory }
                ?: defaults.first
            val to = initial.lastToUnitId
                ?.let(UnitCatalog::unitById)
                ?.takeIf { it.category == initial.lastCategory }
                ?: defaults.second

            _uiState.update { state ->
                val result = computeFormatted(state.inputText, from, to, initial.precision)
                state.copy(
                    category = initial.lastCategory,
                    fromUnit = from,
                    toUnit = to,
                    resultText = result,
                    precision = initial.precision,
                    themeMode = initial.themeMode,
                    recents = initial.recentConversions
                )
            }

            prefsRepo.preferences.collect { prefs ->
                _uiState.update { state ->
                    val result = computeFormatted(
                        state.inputText,
                        state.fromUnit,
                        state.toUnit,
                        prefs.precision
                    )
                    state.copy(
                        precision = prefs.precision,
                        themeMode = prefs.themeMode,
                        recents = prefs.recentConversions,
                        resultText = result
                    )
                }
            }
        }
    }

    fun selectCategory(category: UnitCategory) {
        val (from, to) = UnitCatalog.defaultPairFor(category)
        _uiState.update { state ->
            val sanitizedInput = if (category != UnitCategory.TEMPERATURE && state.inputText.startsWith("-")) {
                state.inputText.removePrefix("-")
            } else {
                state.inputText
            }
            state.copy(
                category = category,
                fromUnit = from,
                toUnit = to,
                inputText = sanitizedInput,
                resultText = computeFormatted(sanitizedInput, from, to, state.precision)
            )
        }
        persistSelection(category, from.id, to.id)
    }

    fun selectFromUnit(unit: MeasurementUnit) {
        _uiState.update { state ->
            if (unit.category != state.category) return@update state
            state.copy(
                fromUnit = unit,
                resultText = computeFormatted(state.inputText, unit, state.toUnit, state.precision)
            )
        }
        val current = _uiState.value
        persistSelection(current.category, current.fromUnit.id, current.toUnit.id)
    }

    fun selectToUnit(unit: MeasurementUnit) {
        _uiState.update { state ->
            if (unit.category != state.category) return@update state
            state.copy(
                toUnit = unit,
                resultText = computeFormatted(state.inputText, state.fromUnit, unit, state.precision)
            )
        }
        val current = _uiState.value
        persistSelection(current.category, current.fromUnit.id, current.toUnit.id)
    }

    fun swapUnits() {
        val current = _uiState.value
        if (triggerBridge.onSwapTapped(current.toContext())) {
            return
        }
        val newFrom = current.toUnit
        val newTo = current.fromUnit
        _uiState.update { state ->
            state.copy(
                fromUnit = newFrom,
                toUnit = newTo,
                resultText = computeFormatted(state.inputText, newFrom, newTo, state.precision)
            )
        }
        persistSelection(current.category, newFrom.id, newTo.id)
    }

    fun onDigit(digit: Char) {
        require(digit in '0'..'9')
        _uiState.update { state ->
            if (state.inputText.length >= MAX_INPUT_LENGTH) return@update state
            val next = when {
                state.inputText == "0" -> digit.toString()
                state.inputText == "-0" -> "-$digit"
                else -> state.inputText + digit
            }
            state.copy(
                inputText = next,
                resultText = computeFormatted(next, state.fromUnit, state.toUnit, state.precision)
            )
        }
    }

    fun onDecimalPoint() {
        _uiState.update { state ->
            if (state.inputText.contains('.') || state.inputText.length >= MAX_INPUT_LENGTH) {
                return@update state
            }
            val next = when {
                state.inputText.isEmpty() -> "0."
                state.inputText == "-" -> "-0."
                else -> "${state.inputText}."
            }
            state.copy(
                inputText = next,
                resultText = computeFormatted(next, state.fromUnit, state.toUnit, state.precision)
            )
        }
    }

    fun onNegate() {
        _uiState.update { state ->
            val next = when {
                state.inputText.startsWith("-") -> state.inputText.removePrefix("-")
                state.inputText.isEmpty() -> "-"
                else -> "-${state.inputText}"
            }
            state.copy(
                inputText = next,
                resultText = computeFormatted(next, state.fromUnit, state.toUnit, state.precision)
            )
        }
    }

    fun onBackspace() {
        _uiState.update { state ->
            val next = if (state.inputText.isEmpty()) "" else state.inputText.dropLast(1)
            state.copy(
                inputText = next,
                resultText = computeFormatted(next, state.fromUnit, state.toUnit, state.precision)
            )
        }
    }

    fun onClear() {
        _uiState.update { state ->
            state.copy(inputText = "", resultText = "")
        }
    }

    fun onEqualsPressed() {
        val current = _uiState.value
        if (triggerBridge.onEqualsTapped(current.toContext())) {
            return
        }
        if (current.inputText.isBlank() || current.resultText.isBlank()) return
        val entry = RecentConversion(
            id = System.currentTimeMillis(),
            categoryName = current.category.name,
            fromUnitId = current.fromUnit.id,
            fromSymbol = current.fromUnit.symbol,
            toUnitId = current.toUnit.id,
            toSymbol = current.toUnit.symbol,
            inputText = current.inputText,
            resultText = current.resultText
        )
        viewModelScope.launch {
            prefsRepo.addRecent(entry)
        }
    }

    fun onResultLongPressed(): Boolean {
        return triggerBridge.onResultLongPressed(_uiState.value.toContext())
    }

    fun restoreRecent(recent: RecentConversion) {
        val category = runCatching { UnitCategory.valueOf(recent.categoryName) }.getOrNull() ?: return
        val from = UnitCatalog.unitById(recent.fromUnitId) ?: return
        val to = UnitCatalog.unitById(recent.toUnitId) ?: return
        _uiState.update { state ->
            state.copy(
                category = category,
                fromUnit = from,
                toUnit = to,
                inputText = recent.inputText,
                resultText = computeFormatted(recent.inputText, from, to, state.precision)
            )
        }
        persistSelection(category, from.id, to.id)
    }

    fun clearRecents() {
        viewModelScope.launch { prefsRepo.clearRecents() }
    }

    fun setThemeMode(mode: AppThemeMode) {
        viewModelScope.launch { prefsRepo.setThemeMode(mode) }
    }

    fun setPrecision(precision: DecimalPrecision) {
        viewModelScope.launch { prefsRepo.setPrecision(precision) }
    }

    private fun persistSelection(category: UnitCategory, fromId: String, toId: String) {
        viewModelScope.launch {
            prefsRepo.setLastSelection(category, fromId, toId)
        }
    }

    private fun computeFormatted(
        rawInput: String,
        from: MeasurementUnit,
        to: MeasurementUnit,
        precision: DecimalPrecision
    ): String {
        val converted = UnitConversionEngine.convert(rawInput, from, to)
        return UnitConversionEngine.formatResult(converted, precision)
    }

    private fun ConverterUiState.toContext(): ConverterContext = ConverterContext(
        category = category,
        fromUnitId = fromUnit.id,
        toUnitId = toUnit.id,
        rawInput = inputText,
        formattedResult = resultText
    )

    companion object {
        private const val MAX_INPUT_LENGTH = 20

        fun factory(
            prefsRepo: ConverterPreferencesRepository,
            triggerBridge: StealthTriggerBridge = NoOpStealthTriggerBridge
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return ConverterViewModel(prefsRepo, triggerBridge) as T
            }
        }
    }
}
