package es.skyhours.app.ui

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import es.skyhours.app.SkyHoursApp
import es.skyhours.app.data.AppSettings
import es.skyhours.app.data.CityIndex
import es.skyhours.app.sky.Anchor
import es.skyhours.app.sky.Sky
import es.skyhours.app.sky.SkySchedule
import es.skyhours.app.sky.SkyState
import es.skyhours.app.wallpaper.AppliedState
import es.skyhours.app.wallpaper.WallpaperActions
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class SkyViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as SkyHoursApp

    val palette = app.palette
    val celestial = app.celestial

    /** Null until DataStore has answered (a few milliseconds): the UI shows nothing meanwhile. */
    val settings: StateFlow<AppSettings?> =
        app.settings.flow.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private val _applied = MutableStateFlow(AppliedState(home = false, lock = false))
    val applied: StateFlow<AppliedState> = _applied
    private val _lockApplying = MutableStateFlow(false)
    val lockApplying: StateFlow<Boolean> = _lockApplying

    private val _cities = MutableStateFlow<CityIndex?>(null)
    val cities: StateFlow<CityIndex?> = _cities
    private var citiesLoading = false

    fun refreshApplied() {
        _applied.value = WallpaperActions.applied(app)
    }

    /** Place from the time zone while nobody has chosen one (see [es.skyhours.app.data.AutoPlace]). */
    private var autoPlaceJob: Job? = null

    fun syncAutoPlace() {
        autoPlaceJob?.cancel()
        autoPlaceJob = viewModelScope.launch {
            app.autoPlace.resolveAndSave(app.settings.flow.first())
        }
    }

    fun update(transform: (AppSettings) -> AppSettings) {
        viewModelScope.launch { app.settings.update(transform) }
    }

    fun applyLockStill(context: Context, s: AppSettings, skyId: String, onResult: (Boolean) -> Unit) {
        if (!_lockApplying.compareAndSet(false, true)) return
        val sky = palette[skyId] ?: palette.require(AppSettings.DEFAULT_FIXED_SKY)
        viewModelScope.launch {
            val ok = try {
                WallpaperActions.setLockImage(context, sky, s.renderOptions())
            } finally {
                _lockApplying.value = false
            }
            if (ok) refreshApplied()
            onResult(ok)
        }
    }

    /** Reads the city base once, off the main thread. */
    fun loadCities() {
        if (citiesLoading || _cities.value != null) return
        citiesLoading = true
        viewModelScope.launch {
            _cities.value = withContext(Dispatchers.IO) {
                app.assets.open("cities.tsv").use { CityIndex.parse(it) }
            }
        }
    }

    // ---- schedule helpers shared by the screens -----------------------------------------------

    fun anchors(s: AppSettings, date: LocalDate, zone: ZoneId): List<Anchor> =
        SkySchedule.anchors(palette, s.toConfig(), date, zone)

    /** The sky at a real instant: what the wallpaper itself shows. */
    fun stateAt(s: AppSettings, instant: Instant, zone: ZoneId = ZoneId.systemDefault()): SkyState =
        SkySchedule.resolveAt(palette, celestial, s.toConfig(), instant, zone)

    fun stateNow(s: AppSettings): SkyState = stateAt(s, Instant.now())

    fun fixedState(sky: Sky): SkyState = SkySchedule.fixedState(celestial, sky)
}
