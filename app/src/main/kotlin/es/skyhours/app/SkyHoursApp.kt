package es.skyhours.app

import android.app.Application
import es.skyhours.app.data.AutoPlace
import es.skyhours.app.data.AutoPlaceResolver
import es.skyhours.app.data.SettingsRepository
import es.skyhours.app.sky.Celestial
import es.skyhours.app.sky.SkyPalette
import es.skyhours.app.sky.SkyRenderer
import java.time.ZoneId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/** Process-wide singletons: the palette and celestial data are tiny and read once from assets. */
class SkyHoursApp : Application() {
    val settings: SettingsRepository by lazy { SettingsRepository(this) }

    val palette: SkyPalette by lazy {
        SkyPalette.parse(assets.open("sky-hours.json").bufferedReader().use { it.readText() })
    }

    val celestial: Celestial by lazy {
        Celestial.parse(assets.open("celestial.json").bufferedReader().use { it.readText() })
    }

    val renderer: SkyRenderer by lazy { SkyRenderer(celestial, palette.stops) }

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
