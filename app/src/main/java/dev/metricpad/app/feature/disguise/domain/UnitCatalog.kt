package dev.metricpad.app.feature.disguise.domain

import java.math.BigDecimal

enum class UnitCategory {
    LENGTH,
    WEIGHT,
    TEMPERATURE,
    AREA,
    VOLUME,
    DATA_SIZE,
    SPEED,
    TIME
}

/**
 * Immutable measurement unit definition.
 * [toBaseFactor] converts 1 unit into the category's SI base unit; null for affine scales (Temperature).
 */
data class MeasurementUnit(
    val id: String,
    val category: UnitCategory,
    val symbol: String,
    val displayName: String,
    val toBaseFactor: BigDecimal?
)

object UnitCatalog {
    // Length (base: meter)
    private val lengthUnits = listOf(
        MeasurementUnit("len_mm", UnitCategory.LENGTH, "mm", "Millimeter", BigDecimal("0.001")),
        MeasurementUnit("len_cm", UnitCategory.LENGTH, "cm", "Centimeter", BigDecimal("0.01")),
        MeasurementUnit("len_m", UnitCategory.LENGTH, "m", "Meter", BigDecimal.ONE),
        MeasurementUnit("len_km", UnitCategory.LENGTH, "km", "Kilometer", BigDecimal("1000")),
        MeasurementUnit("len_in", UnitCategory.LENGTH, "in", "Inch", BigDecimal("0.0254")),
        MeasurementUnit("len_ft", UnitCategory.LENGTH, "ft", "Foot", BigDecimal("0.3048")),
        MeasurementUnit("len_yd", UnitCategory.LENGTH, "yd", "Yard", BigDecimal("0.9144")),
        MeasurementUnit("len_mi", UnitCategory.LENGTH, "mi", "Mile", BigDecimal("1609.344")),
        MeasurementUnit("len_nmi", UnitCategory.LENGTH, "nmi", "Nautical Mile", BigDecimal("1852"))
    )

    // Weight / Mass (base: kilogram)
    private val weightUnits = listOf(
        MeasurementUnit("wt_mg", UnitCategory.WEIGHT, "mg", "Milligram", BigDecimal("0.000001")),
        MeasurementUnit("wt_g", UnitCategory.WEIGHT, "g", "Gram", BigDecimal("0.001")),
        MeasurementUnit("wt_kg", UnitCategory.WEIGHT, "kg", "Kilogram", BigDecimal.ONE),
        MeasurementUnit("wt_t", UnitCategory.WEIGHT, "t", "Metric Ton", BigDecimal("1000")),
        MeasurementUnit("wt_oz", UnitCategory.WEIGHT, "oz", "Ounce", BigDecimal("0.028349523125")),
        MeasurementUnit("wt_lb", UnitCategory.WEIGHT, "lb", "Pound", BigDecimal("0.45359237")),
        MeasurementUnit("wt_st", UnitCategory.WEIGHT, "st", "Stone", BigDecimal("6.35029318"))
    )

    // Temperature (affine conversions handled explicitly in UnitConversionEngine)
    private val temperatureUnits = listOf(
        MeasurementUnit("temp_c", UnitCategory.TEMPERATURE, "°C", "Celsius", null),
        MeasurementUnit("temp_f", UnitCategory.TEMPERATURE, "°F", "Fahrenheit", null),
        MeasurementUnit("temp_k", UnitCategory.TEMPERATURE, "K", "Kelvin", null)
    )

    // Area (base: square meter)
    private val areaUnits = listOf(
        MeasurementUnit("area_mm2", UnitCategory.AREA, "mm²", "Square Millimeter", BigDecimal("0.000001")),
        MeasurementUnit("area_cm2", UnitCategory.AREA, "cm²", "Square Centimeter", BigDecimal("0.0001")),
        MeasurementUnit("area_m2", UnitCategory.AREA, "m²", "Square Meter", BigDecimal.ONE),
        MeasurementUnit("area_ha", UnitCategory.AREA, "ha", "Hectare", BigDecimal("10000")),
        MeasurementUnit("area_km2", UnitCategory.AREA, "km²", "Square Kilometer", BigDecimal("1000000")),
        MeasurementUnit("area_in2", UnitCategory.AREA, "in²", "Square Inch", BigDecimal("0.00064516")),
        MeasurementUnit("area_ft2", UnitCategory.AREA, "ft²", "Square Foot", BigDecimal("0.09290304")),
        MeasurementUnit("area_yd2", UnitCategory.AREA, "yd²", "Square Yard", BigDecimal("0.83612736")),
        MeasurementUnit("area_ac", UnitCategory.AREA, "ac", "Acre", BigDecimal("4046.8564224")),
        MeasurementUnit("area_mi2", UnitCategory.AREA, "mi²", "Square Mile", BigDecimal("2589988.110336"))
    )

    // Volume (base: liter)
    private val volumeUnits = listOf(
        MeasurementUnit("vol_ml", UnitCategory.VOLUME, "mL", "Milliliter", BigDecimal("0.001")),
        MeasurementUnit("vol_l", UnitCategory.VOLUME, "L", "Liter", BigDecimal.ONE),
        MeasurementUnit("vol_m3", UnitCategory.VOLUME, "m³", "Cubic Meter", BigDecimal("1000")),
        MeasurementUnit("vol_tsp", UnitCategory.VOLUME, "tsp", "Teaspoon (US)", BigDecimal("0.00492892159375")),
        MeasurementUnit("vol_tbsp", UnitCategory.VOLUME, "tbsp", "Tablespoon (US)", BigDecimal("0.01478676478125")),
        MeasurementUnit("vol_floz", UnitCategory.VOLUME, "fl oz", "Fluid Ounce (US)", BigDecimal("0.0295735295625")),
        MeasurementUnit("vol_cup", UnitCategory.VOLUME, "cup", "Cup (US)", BigDecimal("0.2365882365")),
        MeasurementUnit("vol_pt", UnitCategory.VOLUME, "pt", "Pint (US)", BigDecimal("0.473176473")),
        MeasurementUnit("vol_qt", UnitCategory.VOLUME, "qt", "Quart (US)", BigDecimal("0.946352946")),
        MeasurementUnit("vol_gal", UnitCategory.VOLUME, "gal", "Gallon (US)", BigDecimal("3.785411784"))
    )

    // Data Size (base: byte; supports decimal SI and binary IEC plus bits)
    private val dataUnits = listOf(
        MeasurementUnit("data_bit", UnitCategory.DATA_SIZE, "b", "Bit", BigDecimal("0.125")),
        MeasurementUnit("data_b", UnitCategory.DATA_SIZE, "B", "Byte", BigDecimal.ONE),
        MeasurementUnit("data_kb", UnitCategory.DATA_SIZE, "KB", "Kilobyte (10³)", BigDecimal("1000")),
        MeasurementUnit("data_mb", UnitCategory.DATA_SIZE, "MB", "Megabyte (10⁶)", BigDecimal("1000000")),
        MeasurementUnit("data_gb", UnitCategory.DATA_SIZE, "GB", "Gigabyte (10⁹)", BigDecimal("1000000000")),
        MeasurementUnit("data_tb", UnitCategory.DATA_SIZE, "TB", "Terabyte (10¹²)", BigDecimal("1000000000000")),
        MeasurementUnit("data_kib", UnitCategory.DATA_SIZE, "KiB", "Kibibyte (2¹⁰)", BigDecimal("1024")),
        MeasurementUnit("data_mib", UnitCategory.DATA_SIZE, "MiB", "Mebibyte (2²⁰)", BigDecimal("1048576")),
        MeasurementUnit("data_gib", UnitCategory.DATA_SIZE, "GiB", "Gibibyte (2³⁰)", BigDecimal("1073741824")),
        MeasurementUnit("data_tib", UnitCategory.DATA_SIZE, "TiB", "Tebibyte (2⁴⁰)", BigDecimal("1099511627776"))
    )

    // Speed (base: meters per second)
    private val speedUnits = listOf(
        MeasurementUnit("spd_ms", UnitCategory.SPEED, "m/s", "Meters per Second", BigDecimal.ONE),
        MeasurementUnit("spd_kmh", UnitCategory.SPEED, "km/h", "Kilometers per Hour", BigDecimal("0.277777777777777778")),
        MeasurementUnit("spd_mph", UnitCategory.SPEED, "mph", "Miles per Hour", BigDecimal("0.44704")),
        MeasurementUnit("spd_kn", UnitCategory.SPEED, "kn", "Knot", BigDecimal("0.514444444444444444")),
        MeasurementUnit("spd_fts", UnitCategory.SPEED, "ft/s", "Feet per Second", BigDecimal("0.3048"))
    )

    // Time (base: second)
    private val timeUnits = listOf(
        MeasurementUnit("time_ms", UnitCategory.TIME, "ms", "Millisecond", BigDecimal("0.001")),
        MeasurementUnit("time_s", UnitCategory.TIME, "s", "Second", BigDecimal.ONE),
        MeasurementUnit("time_min", UnitCategory.TIME, "min", "Minute", BigDecimal("60")),
        MeasurementUnit("time_h", UnitCategory.TIME, "h", "Hour", BigDecimal("3600")),
        MeasurementUnit("time_d", UnitCategory.TIME, "d", "Day", BigDecimal("86400")),
        MeasurementUnit("time_wk", UnitCategory.TIME, "wk", "Week", BigDecimal("604800")),
        MeasurementUnit("time_mo", UnitCategory.TIME, "mo", "Month (30d)", BigDecimal("2592000")),
        MeasurementUnit("time_yr", UnitCategory.TIME, "yr", "Year (365d)", BigDecimal("31536000"))
    )

    private val unitsByCategory: Map<UnitCategory, List<MeasurementUnit>> = mapOf(
        UnitCategory.LENGTH to lengthUnits,
        UnitCategory.WEIGHT to weightUnits,
        UnitCategory.TEMPERATURE to temperatureUnits,
        UnitCategory.AREA to areaUnits,
        UnitCategory.VOLUME to volumeUnits,
        UnitCategory.DATA_SIZE to dataUnits,
        UnitCategory.SPEED to speedUnits,
        UnitCategory.TIME to timeUnits
    )

    private val unitsById: Map<String, MeasurementUnit> =
        unitsByCategory.values.flatten().associateBy { it.id }

    fun unitsFor(category: UnitCategory): List<MeasurementUnit> =
        unitsByCategory.getValue(category)

    fun unitById(id: String): MeasurementUnit? = unitsById[id]

    fun defaultPairFor(category: UnitCategory): Pair<MeasurementUnit, MeasurementUnit> = when (category) {
        UnitCategory.LENGTH -> unitById("len_m")!! to unitById("len_ft")!!
        UnitCategory.WEIGHT -> unitById("wt_kg")!! to unitById("wt_lb")!!
        UnitCategory.TEMPERATURE -> unitById("temp_c")!! to unitById("temp_f")!!
        UnitCategory.AREA -> unitById("area_m2")!! to unitById("area_ft2")!!
        UnitCategory.VOLUME -> unitById("vol_l")!! to unitById("vol_gal")!!
        UnitCategory.DATA_SIZE -> unitById("data_mb")!! to unitById("data_gb")!!
        UnitCategory.SPEED -> unitById("spd_kmh")!! to unitById("spd_mph")!!
        UnitCategory.TIME -> unitById("time_min")!! to unitById("time_h")!!
    }
}
