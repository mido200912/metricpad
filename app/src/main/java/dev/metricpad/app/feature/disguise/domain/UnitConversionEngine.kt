package dev.metricpad.app.feature.disguise.domain

import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.util.Locale

enum class DecimalPrecision(val fixedScale: Int?) {
    AUTO(null),
    TWO(2),
    FOUR(4),
    SIX(6)
}

/**
 * Pure BigDecimal unit conversion engine supporting exact linear ratios and affine temperature scales.
 */
object UnitConversionEngine {
    private val CALC_MC = MathContext(18, RoundingMode.HALF_UP)
    private val NINE = BigDecimal("9")
    private val FIVE = BigDecimal("5")
    private val THIRTY_TWO = BigDecimal("32")
    private val KELVIN_OFFSET = BigDecimal("273.15")

    private val SCIENTIFIC_HIGH = BigDecimal("1E12")
    private val SCIENTIFIC_LOW = BigDecimal("1E-7")
    private const val AUTO_MAX_FRACTION_DIGITS = 8

    fun parseInput(rawInput: String): BigDecimal? {
        val cleaned = rawInput.trim()
        if (cleaned.isEmpty() || cleaned == "-" || cleaned == "." || cleaned == "-.") {
            return null
        }
        return cleaned.toBigDecimalOrNull()
    }

    fun convert(
        rawInput: String,
        from: MeasurementUnit,
        to: MeasurementUnit
    ): BigDecimal? {
        val input = parseInput(rawInput) ?: return null
        return convert(input, from, to)
    }

    fun convert(
        value: BigDecimal,
        from: MeasurementUnit,
        to: MeasurementUnit
    ): BigDecimal {
        require(from.category == to.category) {
            "Cannot convert across categories: ${from.category} -> ${to.category}"
        }
        if (from.id == to.id) {
            return normalizeZero(value)
        }
        val result = if (from.category == UnitCategory.TEMPERATURE) {
            convertTemperature(value, from.id, to.id)
        } else {
            val fromFactor = requireNotNull(from.toBaseFactor)
            val toFactor = requireNotNull(to.toBaseFactor)
            value.multiply(fromFactor, CALC_MC).divide(toFactor, CALC_MC)
        }
        return normalizeZero(result)
    }

    fun formatResult(value: BigDecimal?, precision: DecimalPrecision): String {
        if (value == null) return ""
        val normalized = normalizeZero(value)
        if (normalized.compareTo(BigDecimal.ZERO) == 0) {
            return when (val scale = precision.fixedScale) {
                null -> "0"
                else -> BigDecimal.ZERO.setScale(scale, RoundingMode.HALF_UP).toPlainString()
            }
        }

        val abs = normalized.abs()
        if (abs >= SCIENTIFIC_HIGH || abs < SCIENTIFIC_LOW) {
            val pattern = when (precision) {
                DecimalPrecision.AUTO -> "0.######E0"
                DecimalPrecision.TWO -> "0.00E0"
                DecimalPrecision.FOUR -> "0.0000E0"
                DecimalPrecision.SIX -> "0.000000E0"
            }
            val df = DecimalFormat(pattern, DecimalFormatSymbols(Locale.US))
            df.roundingMode = RoundingMode.HALF_UP
            return df.format(normalized)
        }

        return when (val scale = precision.fixedScale) {
            null -> {
                val rounded = normalized.setScale(AUTO_MAX_FRACTION_DIGITS, RoundingMode.HALF_UP)
                normalizeZero(rounded).stripTrailingZeros().toPlainString()
            }
            else -> {
                normalizeZero(normalized.setScale(scale, RoundingMode.HALF_UP)).toPlainString()
            }
        }
    }

    private fun convertTemperature(value: BigDecimal, fromId: String, toId: String): BigDecimal {
        val celsius = when (fromId) {
            "temp_c" -> value
            "temp_f" -> value.subtract(THIRTY_TWO, CALC_MC).multiply(FIVE, CALC_MC).divide(NINE, CALC_MC)
            "temp_k" -> value.subtract(KELVIN_OFFSET, CALC_MC)
            else -> throw IllegalArgumentException("Unknown temperature unit: $fromId")
        }
        return when (toId) {
            "temp_c" -> celsius
            "temp_f" -> celsius.multiply(NINE, CALC_MC).divide(FIVE, CALC_MC).add(THIRTY_TWO, CALC_MC)
            "temp_k" -> celsius.add(KELVIN_OFFSET, CALC_MC)
            else -> throw IllegalArgumentException("Unknown temperature unit: $toId")
        }
    }

    private fun normalizeZero(value: BigDecimal): BigDecimal =
        if (value.compareTo(BigDecimal.ZERO) == 0) BigDecimal.ZERO else value
}
