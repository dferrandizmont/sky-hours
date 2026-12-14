package es.skyhours.app.data

import java.io.InputStream
import java.text.Normalizer
import java.util.Locale

/** One row of cities.tsv (GeoNames cities15000, see tools/cities). */
class City internal constructor(
    val name: String,
    val asciiName: String,
    val countryCode: String,
    val admin1: String,
    val latitude: Double,
    val longitude: Double,
    val timezone: String,
    val population: Int,
    val nameEn: String = "",
    val nameEs: String = "",
    val nameLocal: String = "",
    private val region: RegionNames? = null,
) {
    fun countryName(locale: Locale): String = displayCountry(countryCode, locale).orEmpty()

    fun displayName(locale: Locale): String = when (locale.language) {
        "en" -> nameEn
        "es" -> nameEs
        else -> ""
    }.ifEmpty { name }

    /** GeoNames admin1 name, with the older US and GB tables as fallbacks. */
    fun regionName(locale: Locale): String? =
        region?.displayName(locale) ?: when (countryCode) {
            "GB" -> GB_NATIONS[admin1]?.displayName(locale)
            "US" -> US_STATES[admin1]
            else -> null
        }

    /** "Illinois, United States": what goes under the city's name in a result. */
    fun regionAndCountry(locale: Locale): String {
        val country = countryName(locale)
        val region = regionName(locale)?.takeUnless { it.equals(country, ignoreCase = true) }
        return listOfNotNull(region, country.ifEmpty { null }).joinToString(", ")
    }

    /** Language-independent country code and city name, for saving a place. */
    val storageLabel: String get() = "@city:$countryCode:$name"

    internal fun label(locale: Locale): String = localizeCityLabel(storageLabel, locale, this)
}

internal data class RegionNames(val name: String, val en: String = "", val es: String = "") {
    fun displayName(locale: Locale): String = when (locale.language) {
        "en" -> en
        "es" -> es
        else -> ""
    }.ifEmpty { name }
}

internal data class SavedCityName(val countryCode: String, val name: String) {
    companion object {
        fun parse(label: String): SavedCityName? {
            if (!label.startsWith("@city:") || label.getOrNull(8) != ':') return null
            val country = label.substring(6, 8)
            val name = label.substring(9)
            if (!isCountryCode(country) || name.isBlank()) return null
            return SavedCityName(country, name)
        }
    }
}

internal fun localizeCityLabel(label: String, locale: Locale, city: City? = null, cityOnly: Boolean = false): String {
    val saved = SavedCityName.parse(label)
        ?: return if (cityOnly) label.substringBeforeLast(", ") else label
    val name = city?.displayName(locale) ?: saved.name
    val country = if (cityOnly) null else displayCountry(saved.countryCode, locale)
    return if (country == null) name else "$name, $country"
}

private fun isCountryCode(code: String): Boolean = code.length == 2 && code.all { it in 'A'..'Z' }

private fun displayCountry(code: String, locale: Locale): String? =
    code.takeIf(::isCountryCode)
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
        " " + listOf(c.name, c.asciiName, c.nameEn, c.nameEs, c.nameLocal)
            .filter { it.isNotEmpty() }.distinct().map(::normalize).distinct().joinToString(" ")
    }

    internal val size: Int get() = sorted.size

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
        private val separators = Regex("[\\s\\-'’.,/()]+")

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

        /**
         * Cities: name, ascii_name, country_code, admin1, lat, lon, timezone, population, name_en, name_es, name_local.
         * Regions: CC.admin1, name, name_en, name_es. An empty translation means the original name.
         */
        fun parse(stream: InputStream, regionsStream: InputStream? = null): CityIndex {
            val regions = regionsStream?.bufferedReader(Charsets.UTF_8)?.useLines { lines ->
                lines.mapNotNull { line ->
                    if (line.isBlank() || line.trimStart().startsWith('#')) return@mapNotNull null
                    val fields = line.split('\t')
                    if (fields.size !in 2..4) return@mapNotNull null
                    val code = fields[0].trim()
                    val name = fields[1].trim()
                    if (code.isEmpty() || name.isEmpty()) return@mapNotNull null
                    code to RegionNames(name, fields.getOrElse(2) { "" }.trim(), fields.getOrElse(3) { "" }.trim())
                }.toMap()
            }.orEmpty()
            val shared = HashMap<String, String>()
            val list = ArrayList<City>(36000)
            stream.bufferedReader(Charsets.UTF_8).useLines { lines ->
                for (line in lines) {
                    val fields = cityFields(line) ?: continue
                    val region = regions["${fields[2]}.${fields[3]}"]
                    parseCity(fields, region) { shared.getOrPut(it) { it } }?.let(list::add)
                }
            }
            return CityIndex(list)
        }
    }
}

internal fun cityFields(line: String): List<String>? =
    if (line.isEmpty() || line[0] == '#') null else line.split('\t').takeIf { it.size >= 8 }

internal inline fun parseCity(
    fields: List<String>,
    region: RegionNames? = null,
    share: (String) -> String = { it },
): City? {
    val lat = fields[4].toDoubleOrNull() ?: return null
    val lon = fields[5].toDoubleOrNull() ?: return null
    return City(
        name = fields[0],
        asciiName = fields[1].ifEmpty { fields[0] },
        countryCode = share(fields[2]),
        admin1 = share(fields[3]),
        latitude = lat,
        longitude = lon,
        timezone = share(fields[6]),
        population = fields[7].toIntOrNull() ?: 0,
        nameEn = fields.getOrElse(8) { "" },
        nameEs = fields.getOrElse(9) { "" },
        nameLocal = fields.getOrElse(10) { "" },
        region = region,
    )
}

private val GB_NATIONS = mapOf(
    "ENG" to RegionNames("England", es = "Inglaterra"),
    "SCT" to RegionNames("Scotland", es = "Escocia"),
    "WLS" to RegionNames("Wales", es = "Gales"),
    "NIR" to RegionNames("Northern Ireland", es = "Irlanda del Norte"),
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
