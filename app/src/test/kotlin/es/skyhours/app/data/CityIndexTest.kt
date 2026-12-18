package es.skyhours.app.data

import java.io.File
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class CityIndexTest {
    private val es = Locale.forLanguageTag("es")
    private val en = Locale.ENGLISH
    private fun sampleCities() = javaClass.getResourceAsStream("/cities_sample.tsv")!!

    private val sample: CityIndex by lazy {
        CityIndex.parse(sampleCities(),
            "ES.60\tValencia\nVE.07\tCarabobo\nFR.11\tÎle-de-France\n".byteInputStream())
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

    @Test fun translatedNamesSearchAndSavedLabels() {
        val paris = sample.search("parís").first()
        assertEquals("Paris", paris.name)
        assertEquals("París", paris.displayName(es))
        assertEquals("Paris", paris.displayName(en))
        assertEquals(paris, sample.search("PARIS").first())
        assertEquals("London", sample.search("londres").first().name)
        val munich = sample.search("munich").first()
        assertEquals("Múnich", munich.displayName(es))
        assertEquals("Munich", munich.displayName(en))
        assertEquals(munich, sample.search("múnich").first())
        val newYork = sample.search("nueva york").first()
        assertEquals("New York City", newYork.name)
        assertEquals("New York", newYork.displayName(en))
        assertEquals("Nueva York", newYork.displayName(es))
        val oldLabel = "@city:FR:Paris"
        assertEquals(oldLabel, paris.storageLabel)
        val restored = findSavedCity(SavedPlace(oldLabel, paris.latitude, paris.longitude), ::sampleCities)
        assertEquals("París, Francia", localizeCityLabel(oldLabel, es, restored))
        assertEquals("Paris, France", localizeCityLabel(oldLabel, en, restored))
        assertEquals("París, Francia", paris.label(es))
        assertNull(findSavedCity(SavedPlace(oldLabel, 0.0, 0.0), ::sampleCities))
    }

    @Test fun localNamesAreSearchOnlyAndOldRowsStillParse() {
        val cities = "Munich\t\tDE\t02\t48.1\t11.5\tEurope/Berlin\t1000\t\tMúnich\tMünchen\n" +
            "Ottobrunn bei München\t\tDE\t02\t48.0\t11.6\tEurope/Berlin\t100\t\t\t\n" +
            "Cologne\tKoln\tDE\t07\t50.9\t6.9\tEurope/Berlin\t900\t\tColonia\tKöln\n" +
            "Munich\t\tUS\tND\t48.0\t-98.0\tAmerica/Chicago\t50\t\t\n"
        val index = CityIndex.parse(cities.byteInputStream())
        for (query in listOf("Munchen", "München")) assertEquals("Munich", index.search(query).first().name)
        assertEquals("Cologne", index.search("Koln").first().name)
        assertEquals("Múnich", index.search("Munchen").first().displayName(es))
        assertEquals("", index.search("Munich").last().nameLocal)
    }

    @Test fun savedLookupPrefersTheClosestSameNameInTheSavedCountry() {
        val cities = """
            York		GB	ENG	50.080	-1.000	Europe/London	40
            York		US	NY	50.000	-1.000	America/New_York	30
            New York		GB	ENG	50.000	-1.000	Europe/London	20
            York		GB	WLS	50.030	-1.000	Europe/London	10		York Nuevo
        """.trimIndent()
        val place = SavedPlace("@city:GB:York", 50.0, -1.0)
        val found = findSavedCity(place) { cities.byteInputStream() }
        assertEquals(50.030, found!!.latitude, 0.0)
        assertEquals("York Nuevo, Reino Unido", localizeCityLabel(place.label, es, found))
        assertNull(findSavedCity(place.copy(latitude = 49.9)) { cities.byteInputStream() })
    }

    @Test fun savedLookupHandlesARenameAndLegacyTimeZones() {
        val cities = """
            Kyiv		UA	12	50.450	30.523	Europe/Kyiv	30		Kiev
            Kiev		RU	01	50.451	30.524	Europe/Moscow	20
        """.trimIndent()
        val place = SavedPlace("@city:UA:Kiev", 50.451, 30.524)
        val found = findSavedCity(place) { cities.byteInputStream() }
        assertEquals("Kyiv, Ukraine", localizeCityLabel(place.label, en, found))
        assertEquals("Kiev, Ucrania", localizeCityLabel(place.label, es, found))
        assertEquals("Europe/Kyiv", found!!.timezone)
        assertNull(findSavedCity(place.copy(latitude = 50.475)) { cities.byteInputStream() })
        assertEquals("Europe/Kyiv", findSavedCity(SavedPlace("Kyiv, Ukraine", 50.450, 30.523)) {
            cities.byteInputStream()
        }?.timezone)
        assertNull(findSavedCity(SavedPlace("Saved coordinates", 50.449, 30.523)) { cities.byteInputStream() })
    }

    @Test fun savedLookupUsesExactCoordinatesAsLastFallbackAndScalesLongitude() {
        val cities = """
            Other		US	01	70.000	10.000	America/New_York	50
            Renamed		GB	01	70.000	10.050	Europe/London	40
        """.trimIndent()
        val place = SavedPlace("@city:GB:Old", 70.0, 10.0)
        assertEquals("Renamed", findSavedCity(place) { cities.byteInputStream() }?.name)
        assertEquals("Other", findSavedCity(place.copy(label = "@city:FR:Old")) { cities.byteInputStream() }?.name)
        assertNull(findSavedCity(place.copy(label = "@city:FR:Old", latitude = 70.001)) { cities.byteInputStream() })
    }

    @Test fun regionsDistinguishCities() {
        val cities = sample.search("valencia")
        assertEquals("Valencia, España", cities.first { it.countryCode == "ES" }.regionAndCountry(java.util.Locale.forLanguageTag("es")))
        assertEquals("Carabobo, Venezuela", cities.first { it.countryCode == "VE" }.regionAndCountry(java.util.Locale.forLanguageTag("es")))
        assertEquals("Inglaterra", sample.search("london").first().regionName(java.util.Locale.forLanguageTag("es")))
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

    @Test fun eightColumnCitiesAndMissingOrInvalidRegionsKeepTheUsFallback() {
        val cities = "Springfield\t\tUS\tIL\t39.802\t-89.644\tAmerica/Chicago\t112000\n" +
            "Chicago\t\tUS\tIL\t41.850\t-87.650\tAmerica/Chicago\t2650000\n" +
            "New York City\t\tUS\tNY\t40.714\t-74.006\tAmerica/New_York\t8804190\n"
        val regions = "\n  # comment\tShould be ignored\nUS.IL\t \n\tUnknown\nUS.IL\tIllinois\t\t\textra\n"
        for (stream in listOf(null, regions.byteInputStream())) {
            val index = CityIndex.parse(cities.byteInputStream(), stream)
            val springfield = index.search("springfield").single()
            val chicago = index.search("chicago").single()
            val newYork = index.search("new york").single()
            assertEquals("Springfield", springfield.displayName(es))
            assertEquals("Illinois, Estados Unidos", springfield.regionAndCountry(es))
            assertEquals("Nueva York, Estados Unidos", newYork.regionAndCountry(es))
            assertEquals("New York, United States", newYork.regionAndCountry(en))
            assertSame(springfield.countryCode, chicago.countryCode)
            assertSame(springfield.admin1, chicago.admin1)
            assertSame(springfield.timezone, chicago.timezone)
        }
    }

    @Test fun realBaseLoadsFastAndSearches() {
        val file = File("src/main/assets/cities.tsv")
        val regions = File("src/main/assets/regions.tsv")
        assertTrue("cities.tsv missing", file.isFile)
        assertTrue("regions.tsv missing", regions.isFile)
        assertTrue("file is ${file.length()} bytes", file.length() < 2_265_287)
        val t0 = System.nanoTime()
        val index = file.inputStream().use { cities ->
            regions.inputStream().use { CityIndex.parse(cities, it) }
        }
        val loadMs = (System.nanoTime() - t0) / 1e6
        assertTrue("only ${index.size} cities", index.size > 30_000)
        val t1 = System.nanoTime()
        repeat(20) { index.search("san") }
        val searchMs = (System.nanoTime() - t1) / 1e6 / 20
        println("cities.tsv: ${file.length() / 1000} kB, ${index.size} cities, load $loadMs ms, search $searchMs ms")
        assertTrue("load $loadMs ms", loadMs < 3000)
        assertTrue("search $searchMs ms", searchMs < 60)
        assertEquals("Madrid", index.search("madrid").first().name)
        assertEquals("A Coruña", index.search("a coruna").first().displayName(es))
        assertEquals("París", index.search("paris").first().displayName(es))
        assertEquals("Múnich", index.search("munich").first().displayName(es))
        assertEquals("Munich", index.search("Munchen").first().name)
        assertEquals("Munich", index.search("München").first().name)
        assertEquals("Köln", index.search("Koln").first().name)
        assertEquals("Andalucía, España", index.search("malaga").first().regionAndCountry(es))
        assertEquals("Cataluña, España", index.search("barcelona").first().regionAndCountry(es))
        assertEquals("Inglaterra, Reino Unido", index.search("londres").first().regionAndCountry(es))
        assertEquals("Lombardía, Italia", index.search("milan").first().regionAndCountry(es))
        assertEquals("Baja Austria, Austria", index.search("sankt polten").first { it.countryCode == "AT" }.regionAndCountry(es))
        assertEquals("Región Capital, Dinamarca", index.search("copenhagen").first { it.countryCode == "DK" }.regionAndCountry(es))
        assertEquals("Nueva York, Estados Unidos", index.search("nueva york").first().regionAndCountry(es))
        assertEquals("Yaroslavl, Rusia", index.search("yaroslavl").first().regionAndCountry(es))
        assertEquals("Ginebra, Suiza", index.search("geneva").first { it.countryCode == "CH" }.regionAndCountry(es))
        assertEquals("Geneva, Switzerland", index.search("geneva").first { it.countryCode == "CH" }.regionAndCountry(en))
        val valencias = index.search("valencia")
        assertEquals("Valencia, España", valencias.first { it.countryCode == "ES" }.regionAndCountry(es))
        assertEquals("Carabobo, Venezuela", valencias.first { it.countryCode == "VE" }.regionAndCountry(es))
        val springfields = index.search("springfield")
        assertEquals("Illinois, United States", springfields.first { it.admin1 == "IL" }.regionAndCountry(en))
        assertEquals("Massachusetts, United States", springfields.first { it.admin1 == "MA" }.regionAndCountry(en))
        val guadeloupe = index.search("pointe a pitre").first()
        assertEquals("Guadeloupe", guadeloupe.regionAndCountry(en))
        assertEquals("Guadalupe", guadeloupe.regionAndCountry(es))
        assertTrue(index.search("frankenstein").none { it.name == "Ząbkowice Śląskie" })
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
