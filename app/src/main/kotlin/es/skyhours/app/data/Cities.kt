package es.skyhours.app.data

import java.io.InputStream
import java.text.Normalizer
import java.util.Locale

/** One row of cities.tsv (GeoNames cities15000, see tools/cities). */
class City(
    val name: String,
    val asciiName: String,
    val countryCode: String,
    val admin1: String,
    val latitude: Double,
    val longitude: Double,
    val timezone: String,
    val population: Int,
) {
    val countryName: String get() = Locale.Builder().setRegion(countryCode).build().getDisplayCountry()

    /** "Valencia, Spain". */
    val label: String get() = countryName.takeIf { it.isNotBlank() }?.let { "$name, $it" } ?: name
}

/**
 * Offline city search: accent- and case-insensitive, every word of the query must start a word of
 * the city (name or ASCII name), biggest cities first.
 */
class CityIndex(cities: List<City>) {
    private val sorted = cities.sortedByDescending { it.population }
    private val keys = Array(sorted.size) { i ->
        val c = sorted[i]
        val a = normalize(c.name)
        val b = normalize(c.asciiName)
        " " + (if (a == b) a else "$a $b")
    }

    val size: Int get() = sorted.size

    fun search(query: String, limit: Int = 30): List<City> {
        val tokens = normalize(query).split(' ').filter { it.isNotEmpty() }.map { " $it" }
        if (tokens.isEmpty()) return emptyList()
        val out = ArrayList<City>(limit)
        for (i in sorted.indices) {
            val key = keys[i]
            if (tokens.all { key.contains(it) }) {
                out += sorted[i]
                if (out.size >= limit) break
            }
        }
        return out
    }

    companion object {
        private val marks = Regex("\\p{M}+")
        private val separators = Regex("[\\s\\-'’.,/]+")

        /** Lower-case, no accents, words separated by single spaces. */
        fun normalize(s: String): String {
            val sb = StringBuilder(s.length)
            for (ch in s) {
                when (ch) {
                    'ß' -> sb.append("ss")
                    'ø', 'Ø' -> sb.append('o')
                    'æ', 'Æ' -> sb.append("ae")
                    'œ', 'Œ' -> sb.append("oe")
                    'ł', 'Ł' -> sb.append('l')
                    'đ', 'Đ' -> sb.append('d')
                    'ð', 'Ð' -> sb.append('d')
                    'þ', 'Þ' -> sb.append("th")
                    'ı' -> sb.append('i')
                    else -> sb.append(ch)
                }
            }
            val decomposed = Normalizer.normalize(sb.toString(), Normalizer.Form.NFD)
            return marks.replace(decomposed, "").lowercase(Locale.ROOT).replace(separators, " ").trim()
        }

        /** Columns: name, ascii_name (empty = same), country_code, admin1, lat, lon, timezone, population. */
        fun parse(stream: InputStream): CityIndex {
            val list = ArrayList<City>(36000)
            stream.bufferedReader(Charsets.UTF_8).useLines { lines ->
                for (line in lines) {
                    if (line.isEmpty() || line[0] == '#') continue
                    val f = line.split('\t')
                    if (f.size < 8) continue
                    val lat = f[4].toDoubleOrNull() ?: continue
                    val lon = f[5].toDoubleOrNull() ?: continue
                    list += City(
                        name = f[0],
                        asciiName = f[1].ifEmpty { f[0] },
                        countryCode = f[2],
                        admin1 = f[3],
                        latitude = lat,
                        longitude = lon,
                        timezone = f[6],
                        population = f[7].toIntOrNull() ?: 0,
                    )
                }
            }
            return CityIndex(list)
        }
    }
}
