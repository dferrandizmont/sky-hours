package es.skyhours.app

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Every visible text exists in English and Spanish, and the per-app language list is declared. */
class ResourcesTest {
    private val res = File("src/main/res")

    private fun strings(dir: String): Map<String, String> =
        Regex("""<string name="([^"]+)"[^>]*>(.*?)</string>""", RegexOption.DOT_MATCHES_ALL)
            .findAll(File(res, "$dir/strings.xml").readText())
            .associate { it.groupValues[1] to it.groupValues[2] }

    @Test fun spanishHasEveryString() {
        val en = strings("values")
        val es = strings("values-es")
        assertEquals("missing in values-es", emptySet<String>(), en.keys - es.keys)
        assertEquals("extra in values-es", emptySet<String>(), es.keys - en.keys)
        // Only these may read the same in both languages (a brand, a format and an address with no words).
        val same = en.keys.filter { en[it] == es[it] }.toSet()
        assertEquals(setOf("app_name", "sun_coordinates", "settings_source_hint"), same)
    }

    @Test fun wallpaperDescriptionIsTranslated() {
        assertTrue(strings("values")["wallpaper_description"]!!.startsWith("The sky"))
        assertTrue(strings("values-es")["wallpaper_description"]!!.startsWith("El cielo"))
        assertTrue(File(res, "xml/wallpaper.xml").readText().contains("@string/wallpaper_description"))
    }

    @Test fun perAppLanguageListsEnglishAndSpanish() {
        val cfg = File(res, "xml/locales_config.xml").readText()
        assertEquals(listOf("en", "es"), Regex("""<locale android:name="([^"]+)"""").findAll(cfg).map { it.groupValues[1] }.toList())
        assertTrue(File("src/main/AndroidManifest.xml").readText().contains("""android:localeConfig="@xml/locales_config""""))
    }
}
