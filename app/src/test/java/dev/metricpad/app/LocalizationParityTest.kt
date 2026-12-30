package dev.metricpad.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Verifies 100% key and format-placeholder parity between default English `values/strings.xml`
 * and Arabic RTL `values-ar/strings.xml`, plus neutral cover/launcher copy hygiene.
 */
class LocalizationParityTest {

    private val formatSpecRegex = Regex("%\\d+\\$[sd]")

    @Test
    fun arabicAndEnglishStrings_haveExactKeyAndPlaceholderParity() {
        val enFile = resolveResFile("src/main/res/values/strings.xml")
        val arFile = resolveResFile("src/main/res/values-ar/strings.xml")

        val enMap = parseStringResources(enFile)
        val arMap = parseStringResources(arFile)

        assertTrue("Expected non-empty English strings.xml", enMap.size > 100)

        val missingInArabic = enMap.keys - arMap.keys
        val extraInArabic = arMap.keys - enMap.keys
        assertTrue("Missing keys in values-ar/strings.xml: $missingInArabic", missingInArabic.isEmpty())
        assertTrue("Extra keys in values-ar/strings.xml: $extraInArabic", extraInArabic.isEmpty())

        for ((key, enValue) in enMap) {
            val arValue = arMap.getValue(key)
            assertTrue("Arabic string '$key' must not be blank", arValue.isNotBlank())
            val enPlaceholders = formatSpecRegex.findAll(enValue).map { it.value }.sorted().toList()
            val arPlaceholders = formatSpecRegex.findAll(arValue).map { it.value }.sorted().toList()
            assertEquals("Format placeholder mismatch for key '$key'", enPlaceholders, arPlaceholders)
        }

        // Verify launcher labels & converter cover strings stay strictly neutral in both languages.
        val neutralCoverKeys = listOf(
            "app_name",
            "app_name_metricpad",
            "app_name_unitlog",
            "app_name_timer",
            "prefs_about_summary"
        )
        val forbiddenTerms = listOf("vault", "secret", "hidden", "decoy", "خزنة", "سري", "مخفي", "وهمي")
        for (key in neutralCoverKeys) {
            val enText = enMap.getValue(key).lowercase()
            val arText = arMap.getValue(key).lowercase()
            for (word in forbiddenTerms) {
                assertFalse("Forbidden term '$word' found in EN '$key'", enText.contains(word))
                assertFalse("Forbidden term '$word' found in AR '$key'", arText.contains(word))
            }
        }
    }

    private fun resolveResFile(relativeToApp: String): File {
        val candidates = listOf(
            File(relativeToApp),
            File("app/$relativeToApp")
        )
        return candidates.firstOrNull { it.exists() }
            ?: error("Could not locate $relativeToApp from ${File(".").absolutePath}")
    }

    private fun parseStringResources(file: File): Map<String, String> {
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
        val nodes = doc.getElementsByTagName("string")
        val result = LinkedHashMap<String, String>()
        for (i in 0 until nodes.length) {
            val node = nodes.item(i)
            val name = node.attributes.getNamedItem("name").nodeValue
            result[name] = node.textContent
        }
        return result
    }
}
