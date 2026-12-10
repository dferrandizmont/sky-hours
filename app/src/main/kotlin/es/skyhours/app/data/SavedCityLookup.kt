package es.skyhours.app.data

import android.util.LruCache
import java.io.InputStream
import kotlin.math.abs
import kotlin.math.cos
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal data class SavedPlace(val label: String, val latitude: Double, val longitude: Double)

/** Resolves the few places in use without parsing regions or building search keys. */
internal class SavedCityLookup(private val open: () -> InputStream) {
    private data class Result(val city: City?)

    private val cache = LruCache<SavedPlace, Result>(8)
    private val scans = Mutex()

    fun cached(place: SavedPlace): City? = cache.get(place)?.city

    fun remember(city: City) {
        cache.put(SavedPlace(city.storageLabel, city.latitude, city.longitude), Result(city))
    }

    suspend fun resolve(place: SavedPlace): City? {
        cache.get(place)?.let { return it.city }
        return scans.withLock {
            cache.get(place)?.let { return@withLock it.city }
            withContext(Dispatchers.IO) {
                findSavedCity(place, open).also { cache.put(place, Result(it)) }
            }
        }
    }
}

/**
 * Prioritize the closest same-name city in the saved country (within 0.1°).
 * A renamed city needs a closer match in the saved country (within 0.02°).
 * Exact coordinates in any country are the last fallback, including for older labels.
 * Cities are in population order, so equally close cities keep the most populous match.
 */
internal fun findSavedCity(place: SavedPlace, open: () -> InputStream): City? {
    val saved = SavedCityName.parse(place.label)
    var closestNamed: City? = null
    var closestNamedDistance = 0.1 * 0.1
    var closestNearby: City? = null
    var closestNearbyDistance = if (saved == null) 0.0 else 0.02 * 0.02
    var exact: City? = null
    val longitudeScale = cos(Math.toRadians(place.latitude))
    open().bufferedReader(Charsets.UTF_8).useLines { lines ->
        for (line in lines) {
            val fields = cityFields(line) ?: continue
            val latOffset = (fields[4].toDoubleOrNull() ?: continue) - place.latitude
            val rawLonOffset = abs((fields[5].toDoubleOrNull() ?: continue) - place.longitude)
            val lonOffset = minOf(rawLonOffset, abs(360 - rawLonOffset))
            if (latOffset == 0.0 && rawLonOffset == 0.0 && exact == null) exact = parseCity(fields)
            if (saved != null && fields[2] != saved.countryCode) continue
            val named = saved?.name == fields[0]
            val scaledLon = lonOffset * longitudeScale
            val distance = latOffset * latOffset + scaledLon * scaledLon
            val best = if (named) closestNamed else closestNearby
            val bestDistance = if (named) closestNamedDistance else closestNearbyDistance
            if (distance < bestDistance || (distance == bestDistance && best == null)) {
                val city = parseCity(fields) ?: continue
                if (latOffset == 0.0 && rawLonOffset == 0.0 && (named || saved == null)) return city
                if (named) {
                    closestNamed = city
                    closestNamedDistance = distance
                } else {
                    closestNearby = city
                    closestNearbyDistance = distance
                }
            }
        }
    }
    return closestNamed ?: closestNearby ?: exact
}
