package es.skyhours.app

import android.app.Application
import es.skyhours.app.data.AppSettings
import es.skyhours.app.data.AutoPlace
import es.skyhours.app.data.AutoPlaceResolver
import es.skyhours.app.data.CityIndex
import es.skyhours.app.data.SettingsRepository
import es.skyhours.app.sky.Celestial
import es.skyhours.app.sky.Sky
import es.skyhours.app.sky.SkyEvents
import es.skyhours.app.sky.SkyPalette
import es.skyhours.app.sky.SkyRenderer
import es.skyhours.app.sky.SkySchedule
import es.skyhours.app.sky.ShootingStarConditions
import es.skyhours.app.sky.SkyState
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.map

/** Process-wide singletons: the palette and celestial data are tiny and read once from assets. */
class SkyHoursApp : Application() {
    val settings: SettingsRepository by lazy { SettingsRepository(this) }

    private val cityIndex by lazy {
        CoroutineScope(SupervisorJob() + Dispatchers.IO).async(start = CoroutineStart.LAZY) {
            assets.open("cities.tsv").use { CityIndex.parse(it) }
        }
    }

    internal suspend fun loadCities(): CityIndex = cityIndex.await()

    // Older versions saved the chosen city's coordinates without its time zone.
    internal val settingsWithCityZone
        get() = settings.flow.map { saved ->
            val lat = saved.latitude
            val lon = saved.longitude
            if (saved.placeZone == null && !saved.placeAuto && saved.placeName != null &&
                saved.placeName != AppSettings.PLACE_MINE && lat != null && lon != null
            ) {
                saved.copy(placeZone = loadCities().timeZoneAt(lat, lon))
            } else {
                saved
            }
        }

    val palette: SkyPalette by lazy {
        SkyPalette.parse(assets.open("sky-hours.json").bufferedReader().use { it.readText() })
    }

    val celestial: Celestial by lazy {
        Celestial.parse(assets.open("celestial.json").bufferedReader().use { it.readText() })
    }

    val skyEvents: SkyEvents by lazy {
        SkyEvents.parse(assets.open("sky-events.json").bufferedReader().use { it.readText() })
    }

    val renderer: SkyRenderer by lazy { SkyRenderer(celestial, palette.stops, skyEvents.appearance) }

    private data class EventDayKey(val date: LocalDate, val zone: ZoneId, val latitude: Double?, val longitude: Double?)

    private var cachedEventDay: Pair<EventDayKey, SkyEvents.Day>? = null

    @Synchronized
    private fun eventsForDay(key: EventDayKey): SkyEvents.Day {
        cachedEventDay?.let { (cachedKey, day) -> if (cachedKey == key) return day }
        return skyEvents.forDay(key.date, key.zone, key.latitude, key.longitude).also {
            cachedEventDay = key to it
        }
    }

    internal fun stateAt(settings: AppSettings, instant: Instant, zone: ZoneId, pureSky: Sky? = null): SkyState {
        val day = eventsAt(settings, instant, zone)
        return SkySchedule.resolveAt(palette, celestial, settings.toConfig(), instant, zone, day, pureSky)
    }

    private fun eventsAt(settings: AppSettings, instant: Instant, zone: ZoneId): SkyEvents.Day? =
        if (settings.skyEvents && !settings.fixed) {
            eventsForDay(EventDayKey(instant.atZone(zone).toLocalDate(), zone, settings.latitude, settings.longitude))
        } else null

    internal fun shootingStarConditions(
        settings: AppSettings, instant: Instant, zone: ZoneId,
    ): ShootingStarConditions {
        val night = SkySchedule.isShootingStarNight(palette, celestial, settings.toConfig(), instant, zone)
        return ShootingStarConditions(night, if (night) eventsAt(settings, instant, zone)?.showerSeed(instant) else null)
    }

    internal val autoPlace by lazy {
        AutoPlaceResolver(
            lookupScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
            currentZone = { ZoneId.systemDefault().id },
            lookup = { zone ->
                AutoPlace.cityFor(zone, canonical = { android.icu.util.TimeZone.getCanonicalID(it) ?: it }) {
                    assets.open("cities.tsv")
                }
            },
            update = settings::update,
        )
    }

    override fun onCreate() {
        super.onCreate()
        // The grain tile is 65,536 random numbers: build it now, off the main thread, so the first frame does not.
        Thread({ renderer.warmUp() }, "sky-warm-up").apply { isDaemon = true }.start()
    }
}
