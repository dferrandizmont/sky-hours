package es.skyhours.app.data

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CityIndexTest {
    private val sample: CityIndex by lazy {
        CityIndex.parse(javaClass.getResourceAsStream("/cities_sample.tsv")!!)
    }

    private fun names(q: String, index: CityIndex = sample) = index.search(q).map { it.name }

    @Test fun sampleHasAtLeastSixtyCities() {
        assertTrue(sample.size >= 60)
    }

    @Test fun ignoresAccentsAndCase() {
        assertEquals("Córdoba", names("cordoba").first())
        assertEquals("Córdoba", names("CÓRDOBA").first())
        assertEquals("Málaga", names("malaga").first())
        assertEquals("A Coruña", names("a coruna").first())
        assertEquals("São Paulo", names("sao paulo").first())
        assertEquals("Tromsø", names("tromso").first())
        assertEquals("Reykjavík", names("reykjavik").first())
        assertEquals("Ávila", names("avila").first())
    }

    @Test fun savedCityLabelsUseTheCurrentAppLanguage() {
        val encoded = "@city:ES:Madrid"
        assertEquals("Madrid, Spain", localizeCityLabel(encoded, java.util.Locale.US))
        assertEquals("Madrid, España", localizeCityLabel(encoded, java.util.Locale.forLanguageTag("es-ES")))
        assertEquals("Madrid, España", localizeCityLabel("Madrid, España", java.util.Locale.US))
    }

    @Test fun everyWordMustStartAWordOfTheCity() {
        assertEquals(listOf("New York City"), names("york"))
        assertEquals(listOf("New York City"), names("new yo"))
        assertTrue(names("ork").isEmpty())
        assertTrue(names("   ").isEmpty())
        assertTrue(names("zzzz").isEmpty())
    }

    @Test fun biggestFirst() {
        val r = sample.search("c", limit = 60)
        assertTrue("only ${r.size}", r.size > 5)
        assertTrue(r.zipWithNext().all { (a, b) -> a.population >= b.population })
        assertEquals("Madrid", names("madrid").first())
    }

    @Test fun limitIsRespected() {
        assertEquals(5, sample.search("a", limit = 5).size)
    }

    @Test fun rowsAreParsedWithCoordinatesAndZone() {
        val valencia = sample.search("valencia").first { it.countryCode == "ES" }
        assertEquals(39.47, valencia.latitude, 0.05)
        assertEquals(-0.38, valencia.longitude, 0.05)
        assertEquals("Europe/Madrid", valencia.timezone)
        assertTrue(valencia.population > 500_000)
    }

    @Test fun asciiNameIsFoundToo() {
        // GeoNames lists "Castelló de la Plana" with the ASCII name "Castello de la Plana".
        assertEquals("Castelló de la Plana", names("castello de la").first())
        assertEquals("Castelló de la Plana", names("castelló").first())
    }

    @Test fun realBaseLoadsFastAndSearches() {
        val file = File("src/main/assets/cities.tsv")
        assertTrue("cities.tsv missing", file.isFile)
        assertTrue("file is ${file.length()} bytes", file.length() < 2_100_000)
        val t0 = System.nanoTime()
        val index = file.inputStream().use { CityIndex.parse(it) }
        val loadMs = (System.nanoTime() - t0) / 1e6
        assertTrue("only ${index.size} cities", index.size > 30_000)
        val t1 = System.nanoTime()
        repeat(20) { index.search("san") }
        val searchMs = (System.nanoTime() - t1) / 1e6 / 20
        println("cities.tsv: ${file.length() / 1000} kB, ${index.size} cities, load $loadMs ms, search $searchMs ms")
        assertTrue("load $loadMs ms", loadMs < 3000)
        assertTrue("search $searchMs ms", searchMs < 60)
        val top = index.search("valencia").map { it.label }
        assertTrue(top.any { it.startsWith("Valencia") })
        assertEquals("Madrid", index.search("madrid").first().name)
    }

    @Test fun customMinutesRoundTrip() {
        val m = mapOf("sky-0458" to 30, "sky-2330" to 1439)
        assertEquals(m, SettingsRepository.decodeCustom(SettingsRepository.encodeCustom(m)))
        assertEquals(emptyMap<String, Int>(), SettingsRepository.decodeCustom(""))
        assertEquals(emptyMap<String, Int>(), SettingsRepository.decodeCustom(null))
        assertEquals(mapOf("a" to 1), SettingsRepository.decodeCustom("a=1;broken;b=x"))
        assertEquals(mapOf("a" to 0, "b" to 1439), SettingsRepository.decodeCustom("a=0;b=1439;c=-1;d=1440"))
    }
}
