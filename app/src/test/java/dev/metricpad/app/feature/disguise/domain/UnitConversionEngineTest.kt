package dev.metricpad.app.feature.disguise.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.math.BigDecimal

class UnitConversionEngineTest {

    @Test
    fun lengthConversions_areExact() {
        val inch = UnitCatalog.unitById("len_in")!!
        val cm = UnitCatalog.unitById("len_cm")!!
        val result = UnitConversionEngine.convert("1", inch, cm)
        assertEquals("2.54", UnitConversionEngine.formatResult(result, DecimalPrecision.AUTO))

        val km = UnitCatalog.unitById("len_km")!!
        val m = UnitCatalog.unitById("len_m")!!
        assertEquals(
            "1500",
            UnitConversionEngine.formatResult(UnitConversionEngine.convert("1.5", km, m), DecimalPrecision.AUTO)
        )
    }

    @Test
    fun weightConversions_areAccurate() {
        val lb = UnitCatalog.unitById("wt_lb")!!
        val kg = UnitCatalog.unitById("wt_kg")!!
        assertEquals(
            "0.45359237",
            UnitConversionEngine.formatResult(UnitConversionEngine.convert("1", lb, kg), DecimalPrecision.AUTO)
        )
    }

    @Test
    fun temperatureConversions_handleNegativeAndAffineScales() {
        val c = UnitCatalog.unitById("temp_c")!!
        val f = UnitCatalog.unitById("temp_f")!!
        val k = UnitCatalog.unitById("temp_k")!!

        // -40 °C == -40 °F
        assertEquals(
            "-40",
            UnitConversionEngine.formatResult(UnitConversionEngine.convert("-40", c, f), DecimalPrecision.AUTO)
        )
        // 0 °C == 32 °F == 273.15 K
        assertEquals(
            "32",
            UnitConversionEngine.formatResult(UnitConversionEngine.convert("0", c, f), DecimalPrecision.AUTO)
        )
        assertEquals(
            "273.15",
            UnitConversionEngine.formatResult(UnitConversionEngine.convert("0", c, k), DecimalPrecision.AUTO)
        )
        // 100 °C == 212 °F -> back to 100 °C
        val f100 = UnitConversionEngine.convert("100", c, f)!!
        assertEquals("212", UnitConversionEngine.formatResult(f100, DecimalPrecision.AUTO))
        val backToC = UnitConversionEngine.convert(f100, f, c)
        assertEquals("100", UnitConversionEngine.formatResult(backToC, DecimalPrecision.AUTO))
    }

    @Test
    fun dataSizeConversions_distinguishDecimalSiAndBinaryIec() {
        val kb = UnitCatalog.unitById("data_kb")!!
        val kib = UnitCatalog.unitById("data_kib")!!
        val b = UnitCatalog.unitById("data_b")!!

        assertEquals(
            "1000",
            UnitConversionEngine.formatResult(UnitConversionEngine.convert("1", kb, b), DecimalPrecision.AUTO)
        )
        assertEquals(
            "1024",
            UnitConversionEngine.formatResult(UnitConversionEngine.convert("1", kib, b), DecimalPrecision.AUTO)
        )
    }

    @Test
    fun areaVolumeSpeedAndTimeConversions_areAccurate() {
        val ha = UnitCatalog.unitById("area_ha")!!
        val m2 = UnitCatalog.unitById("area_m2")!!
        assertEquals("10000", UnitConversionEngine.formatResult(UnitConversionEngine.convert("1", ha, m2), DecimalPrecision.AUTO))

        val gal = UnitCatalog.unitById("vol_gal")!!
        val l = UnitCatalog.unitById("vol_l")!!
        assertEquals("3.7854", UnitConversionEngine.formatResult(UnitConversionEngine.convert("1", gal, l), DecimalPrecision.FOUR))

        val kmh = UnitCatalog.unitById("spd_kmh")!!
        val ms = UnitCatalog.unitById("spd_ms")!!
        assertEquals("10", UnitConversionEngine.formatResult(UnitConversionEngine.convert("36", kmh, ms), DecimalPrecision.AUTO))

        val hr = UnitCatalog.unitById("time_h")!!
        val sec = UnitCatalog.unitById("time_s")!!
        assertEquals("3600", UnitConversionEngine.formatResult(UnitConversionEngine.convert("1", hr, sec), DecimalPrecision.AUTO))
    }

    @Test
    fun formattingAndInvalidInputs_areHandledCleanly() {
        val m = UnitCatalog.unitById("len_m")!!
        val ft = UnitCatalog.unitById("len_ft")!!

        assertNull(UnitConversionEngine.convert("", m, ft))
        assertNull(UnitConversionEngine.convert("-", m, ft))
        assertNull(UnitConversionEngine.convert(".", m, ft))
        assertNull(UnitConversionEngine.convert("abc", m, ft))
        assertEquals("", UnitConversionEngine.formatResult(null, DecimalPrecision.AUTO))
        assertEquals("0", UnitConversionEngine.formatResult(BigDecimal("-0.000"), DecimalPrecision.AUTO))
        assertEquals("0.00", UnitConversionEngine.formatResult(BigDecimal.ZERO, DecimalPrecision.TWO))
    }
}
