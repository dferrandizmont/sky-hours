package es.skyhours.app

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Every visible text exists in English and Spanish, and the per-app language list is declared. */
class ResourcesTest {
    private val res = File("src/main/res")

    private fun strings(dir: String, translatableOnly: Boolean = false): Map<String, String> =
        Regex("""<string name="([^"]+)"[^>]*>(.*?)</string>""", RegexOption.DOT_MATCHES_ALL)
            .findAll(File(res, "$dir/strings.xml").readText())
            .filter { !translatableOnly || !it.value.substringBefore('>').contains("translatable=\"false\"") }
            .associate { it.groupValues[1] to it.groupValues[2] }

    @Test fun spanishHasEveryString() {
        val en = strings("values", translatableOnly = true)
        val es = strings("values-es")
        assertEquals("missing in values-es", emptySet<String>(), en.keys - es.keys)
        assertEquals("extra in values-es", emptySet<String>(), es.keys - en.keys)
        assertTrue("each translatable string is localized", en.keys.none { en[it] == es[it] })
    }

    @Test fun eventPluralHasLocalizedValuesForEachLanguagesQuantities() {
        fun eventPlurals(dir: String): Map<String, String> {
            val resource = File(res, "$dir/strings.xml").readText()
                .substringAfter("<plurals name=\"event_in_days\">", "").substringBefore("</plurals>")
            return Regex("""<item quantity="([^"]+)">(.*?)</item>""").findAll(resource)
                .associate { it.groupValues[1] to it.groupValues[2] }
        }
        val en = eventPlurals("values")
        val es = eventPlurals("values-es")
        assertEquals(setOf("one", "other"), en.keys)
        assertEquals(setOf("one", "many", "other"), es.keys)
        assertTrue(en.keys.all { en[it] != es[it] })
    }

    @Test fun wallpaperDescriptionIsTranslated() {
        assertTrue(strings("values")["wallpaper_description"]!!.startsWith("Ten skies blend"))
        assertTrue(strings("values-es")["wallpaper_description"]!!.startsWith("Diez cielos que cambian"))
        assertTrue(File(res, "xml/wallpaper.xml").readText().contains("@string/wallpaper_description"))
    }

    @Test fun perAppLanguageListsEnglishAndSpanish() {
        val cfg = File(res, "xml/locales_config.xml").readText()
        assertEquals(listOf("en", "es"), Regex("""<locale android:name="([^"]+)"""").findAll(cfg).map { it.groupValues[1] }.toList())
        assertTrue(File("src/main/AndroidManifest.xml").readText().contains("""android:localeConfig="@xml/locales_config""""))
    }
}
