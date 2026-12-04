package es.skyhours.app.data

import es.skyhours.app.sky.ScheduleKind
import java.io.InputStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async

/**
 * The place nobody has to choose: until the user picks a schedule or a place, the app takes the most
 * populated city of the phone's time zone (from the offline city base) and uses the real sun there.
 * No permission, nothing leaves the phone. The place is marked [AppSettings.placeAuto] and follows
 * the time zone; any choice of the user ([AppSettings.scheduleChosen], a place of their own, "Forget
 * location") ends it.
 */
object AutoPlace {
    /** Does [s] need a city for [zoneId]? Cheap, so callers can skip reading the city base. */
    fun needed(s: AppSettings, zoneId: String): Boolean = when {
        s.scheduleChosen -> false
        s.placeAuto -> s.placeZone != zoneId
        else -> !s.hasPlace && s.placeName == null
    }

    /**
     * The settings after looking at [zoneId], with the [city] found for it (null: the zone has none).
     * Returns [s] itself when nothing changes.
     */
    fun resolve(s: AppSettings, zoneId: String, city: City?): AppSettings {
        if (!needed(s, zoneId)) return s
        if (s.placeAuto) {
            // The zone changed and the place is still automatic: follow it, or let it go if the zone has no city.
            return if (city != null) s.withAutoPlace(city, zoneId)
            else s.copy(
                latitude = null, longitude = null, placeName = null, placeAuto = false, placeZone = null,
                schedule = if (s.schedule == ScheduleKind.SUN) ScheduleKind.ORIGINAL else s.schedule,
            )
        }
        // First run: the real sun in that city, unless the zone has no city (then the original schedule stays).
        return if (city != null) s.withAutoPlace(city, zoneId).copy(schedule = ScheduleKind.SUN, fixed = false) else s
    }

    private fun AppSettings.withAutoPlace(city: City, zoneId: String) = copy(
        latitude = city.latitude, longitude = city.longitude, placeName = city.storageLabel,
        placeAuto = true, placeZone = zoneId,
    )

    /**
     * The most populated city of the time zone [zoneId] in cities.tsv, or null. Reads the file line by
     * line without building the search index (a rare job: first run, a change of zone).
     * [canonical] maps zone aliases to one name (Android: ICU), so "Europe/Kiev" finds "Europe/Kyiv".
     */
    fun cityFor(zoneId: String, canonical: (String) -> String = { it }, open: () -> InputStream): City? {
        val wanted = canonical(zoneId)
        val memo = HashMap<String, Boolean>()
        var best: City? = null
        open().bufferedReader(Charsets.UTF_8).useLines { lines ->
            for (line in lines) {
                if (line.isEmpty() || line[0] == '#') continue
                val f = line.split('\t')
                if (f.size < 8) continue
                val tz = f[6]
                val match = tz == zoneId || memo.getOrPut(tz) { canonical(tz) == wanted }
                if (!match) continue
                val pop = f[7].toIntOrNull() ?: 0
                if (best == null || pop > best!!.population) {
                    val lat = f[4].toDoubleOrNull() ?: continue
                    val lon = f[5].toDoubleOrNull() ?: continue
                    best = City(f[0], f[1].ifEmpty { f[0] }, f[2], f[3], lat, lon, tz, pop)
                }
            }
        }
        return best
    }
}

/** One cache for the activity and all engines, including results for zones without cities. */
internal class AutoPlaceResolver(
    private val lookupScope: CoroutineScope,
    private val currentZone: () -> String,
    private val lookup: (String) -> City?,
    private val update: suspend ((AppSettings) -> AppSettings) -> AppSettings,
) {
    private val cities = mutableMapOf<String, Deferred<City?>>()

    suspend fun resolveAndSave(settings: AppSettings, preview: Boolean = false): AppSettings {
        val zone = currentZone()
        if (!AutoPlace.needed(settings, zone)) return settings
        val city = cityFor(zone).await()
        val resolve: (AppSettings) -> AppSettings = {
            if (zone == currentZone()) AutoPlace.resolve(it, zone, city) else it
        }
        val resolved = resolve(settings)
        return if (preview || resolved == settings) resolved else update(resolve)
    }

    private fun cityFor(zone: String): Deferred<City?> = synchronized(cities) {
        cities[zone] ?: lookupScope.async(start = CoroutineStart.LAZY) { lookup(zone) }.also { job ->
            cities[zone] = job
            job.invokeOnCompletion { error ->
                if (error != null) synchronized(cities) { cities.remove(zone, job) }
            }
        }
    }
}
