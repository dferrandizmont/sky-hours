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
    fun countryName(locale: Locale): String = displayCountry(countryCode, locale).orEmpty()

    /**
     * State or nation, to tell apart cities with the same name ("Springfield · Illinois"). The base only keeps
     * GeoNames' admin1 codes, which are readable for the United States and Great Britain; elsewhere they are
     * numbers (Spain "29"), so nothing is shown rather than a code that means nothing.
     */
    fun regionName(locale: Locale): String? = when (countryCode) {
        "US" -> US_STATES[admin1]
        "GB" -> GB_NATIONS[admin1]?.let { (en, es) -> if (locale.language == "es") es else en }
        else -> null
    }

    /** "Illinois, United States": what goes under the city's name in a result. */
    fun regionAndCountry(locale: Locale): String =
        listOfNotNull(regionName(locale), countryName(locale).ifEmpty { null }).joinToString(", ")

    /** Language-independent city name and region, for saving a place. */
    val storageLabel: String get() = "@city:$countryCode:$name"

    internal val label: String get() = localizeCityLabel(storageLabel, Locale.getDefault())
}

internal fun localizeCityLabel(label: String, locale: Locale): String {
    val parts = label.split(':', limit = 3)
    if (parts.size != 3 || parts[0] != "@city") return label
    val country = displayCountry(parts[1], locale)
    return if (country == null) parts[2] else "${parts[2]}, $country"
}

private fun displayCountry(code: String, locale: Locale): String? =
    code.takeIf { it.length == 2 && it.all { c -> c in 'A'..'Z' } }
        ?.let { Locale.Builder().setRegion(it).build().getDisplayCountry(locale) }
        ?.takeIf { it.isNotBlank() }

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

    internal val size: Int get() = sorted.size

    internal fun timeZoneAt(latitude: Double, longitude: Double): String? =
        sorted.firstOrNull { it.latitude == latitude && it.longitude == longitude }?.timezone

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

private val GB_NATIONS = mapOf(
    "ENG" to ("England" to "Inglaterra"),
    "SCT" to ("Scotland" to "Escocia"),
    "WLS" to ("Wales" to "Gales"),
    "NIR" to ("Northern Ireland" to "Irlanda del Norte"),
)

private val US_STATES = mapOf(
    "AL" to "Alabama", "AK" to "Alaska", "AZ" to "Arizona", "AR" to "Arkansas", "CA" to "California",
    "CO" to "Colorado", "CT" to "Connecticut", "DE" to "Delaware", "DC" to "District of Columbia",
    "FL" to "Florida", "GA" to "Georgia", "HI" to "Hawaii", "ID" to "Idaho", "IL" to "Illinois",
    "IN" to "Indiana", "IA" to "Iowa", "KS" to "Kansas", "KY" to "Kentucky", "LA" to "Louisiana",
    "ME" to "Maine", "MD" to "Maryland", "MA" to "Massachusetts", "MI" to "Michigan", "MN" to "Minnesota",
    "MS" to "Mississippi", "MO" to "Missouri", "MT" to "Montana", "NE" to "Nebraska", "NV" to "Nevada",
    "NH" to "New Hampshire", "NJ" to "New Jersey", "NM" to "New Mexico", "NY" to "New York",
    "NC" to "North Carolina", "ND" to "North Dakota", "OH" to "Ohio", "OK" to "Oklahoma", "OR" to "Oregon",
    "PA" to "Pennsylvania", "RI" to "Rhode Island", "SC" to "South Carolina", "SD" to "South Dakota",
    "TN" to "Tennessee", "TX" to "Texas", "UT" to "Utah", "VT" to "Vermont", "VA" to "Virginia",
    "WA" to "Washington", "WV" to "West Virginia", "WI" to "Wisconsin", "WY" to "Wyoming",
)
