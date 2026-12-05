package es.skyhours.app.ui

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.Intent
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import es.skyhours.app.SkyHoursApp
import es.skyhours.app.data.AppSettings
import es.skyhours.app.data.CityIndex
import es.skyhours.app.sky.Anchor
import es.skyhours.app.sky.Sky
import es.skyhours.app.sky.SkyEvents
import es.skyhours.app.sky.SkySchedule
import es.skyhours.app.sky.SkyState
import es.skyhours.app.wallpaper.AppliedState
import es.skyhours.app.wallpaper.LiveEngines
import es.skyhours.app.wallpaper.StaticImageResult
import es.skyhours.app.wallpaper.WallpaperActions
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class SkyViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as SkyHoursApp

    val palette = app.palette
    val celestial = app.celestial

    /** Null until DataStore has answered (a few milliseconds): the UI shows nothing meanwhile. */
    val settings: StateFlow<AppSettings?> =
        app.settings.flow.map { saved ->
            saved.copy(fixedSkyId = palette.fixedSky(saved.fixedSkyId).id, lockSkyId = palette.fixedSky(saved.lockSkyId).id)
        }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private val _applied = MutableStateFlow(AppliedState(home = false, lock = false))
    val applied: StateFlow<AppliedState> = _applied
    private val _lockApplying = MutableStateFlow(false)
    val lockApplying: StateFlow<Boolean> = _lockApplying
    private var wallpaperPickerRefresh: Job? = null
    private var lateLockReconciliation: Job? = null

    /** Where the wallpaper was just set from the welcome screen; Home says so once, then clears it. */
    private val _welcomeNotice = MutableStateFlow<AppliedState?>(null)
    val welcomeNotice: StateFlow<AppliedState?> = _welcomeNotice

    private val _cities = MutableStateFlow<CityIndex?>(null)
    val cities: StateFlow<CityIndex?> = _cities
    private var citiesLoading = false

    init {
        viewModelScope.launch { LiveEngines.changes.collect { refreshApplied() } }
    }

    fun refreshApplied(): AppliedState {
        return WallpaperActions.applied(app).also { _applied.value = it }
    }

    fun openWallpaperPicker(context: Context, launch: (Intent) -> Unit) {
        WallpaperActions.openPicker(context) {
            cancelLockReconciliation()
            launch(it)
        }
    }

    fun finishWallpaperPicker(resultCode: Int) {
        cancelLockReconciliation()
        refreshApplied()
        wallpaperPickerRefresh = viewModelScope.launch {
            // The picker can return before Android publishes the new destination.
            delay(700)
            refreshApplied()
            delay(700)
            val actual = refreshApplied()
            if (resultCode != Activity.RESULT_OK) return@launch
            app.settings.update { it.copy(lockMode = actual.lockModeAfterPicker(it.lockMode)) }
            lateLockReconciliation = viewModelScope.launch {
                val confirmed = applied.first { it.lockKnown && (!actual.lockKnown || it.lock != actual.lock) }
                app.settings.update { it.copy(lockMode = confirmed.lockModeAfterPicker(it.lockMode)) }
            }
        }
    }

    suspend fun awaitWallpaperPicker() {
        wallpaperPickerRefresh?.join()
    }

    internal fun cancelLockReconciliation() {
        wallpaperPickerRefresh?.cancel()
        lateLockReconciliation?.cancel()
    }

    fun announceApplied(where: AppliedState) {
        _welcomeNotice.value = where
    }

    fun consumeWelcomeNotice() {
        _welcomeNotice.value = null
    }

    /** Place from the time zone while nobody has chosen one (see [es.skyhours.app.data.AutoPlace]). */
    private var autoPlaceJob: Job? = null

    fun syncAutoPlace() {
        autoPlaceJob?.cancel()
        autoPlaceJob = viewModelScope.launch {
            app.autoPlace.resolveAndSave(app.settings.flow.first())
        }
    }

    /** Counts every change of "automatic or pinned, and on which sky": an Undo is only valid while it has not moved. */
    private val modeEpoch = java.util.concurrent.atomic.AtomicLong()

    private fun AppSettings.changeOfMode(old: AppSettings): AppSettings {
        if (fixed != old.fixed || fixedSkyId != old.fixedSkyId) modeEpoch.incrementAndGet()
        return this
    }

    fun update(transform: (AppSettings) -> AppSettings) {
        viewModelScope.launch { app.settings.update { old -> transform(old).changeOfMode(old) } }
    }

    fun setSunArc(enabled: Boolean) {
        viewModelScope.launch { app.settings.setSunArc(enabled) }
    }

    fun setMoonReal(enabled: Boolean) {
        viewModelScope.launch { app.settings.setMoonReal(enabled) }
    }

    fun setOledNight(enabled: Boolean) {
        viewModelScope.launch { app.settings.setOledNight(enabled) }
    }

    fun setSkyEvents(enabled: Boolean) {
        viewModelScope.launch { app.settings.setSkyEvents(enabled) }
    }

    fun setLiveSky(enabled: Boolean) {
        viewModelScope.launch { app.settings.setLiveSky(enabled) }
    }

    /** What "Always keep this sky" replaced, and which pin it was, so that its Undo can tell it is still the latest. */
    class PinUndo internal constructor(internal val before: AppSettings, internal val epoch: Long)

    /** Pins [skyId]; the previous state is read inside the same write, not from a copy the screen may have kept. */
    suspend fun pin(skyId: String): PinUndo {
        var before = AppSettings()
        app.settings.update { old ->
            before = old
            old.pinned(skyId).changeOfMode(old)
        }
        return PinUndo(before, modeEpoch.get())
    }

    /** Undo of [pin]; does nothing if the mode has changed since (another pin, "Back to automatic", the Mode screen). */
    fun undoPin(undo: PinUndo, skyId: String) {
        viewModelScope.launch {
            app.settings.update { old ->
                if (modeEpoch.get() == undo.epoch) old.unpinned(undo.before, skyId).changeOfMode(old) else old
            }
        }
    }

    fun applyLockStill(context: Context, s: AppSettings, skyId: String, onResult: (StaticImageResult) -> Unit) {
        if (!_lockApplying.compareAndSet(false, true)) return
        cancelLockReconciliation()
        val sky = palette.fixedSky(skyId)
        viewModelScope.launch {
            val result = try {
                WallpaperActions.setLockImage(context, sky, s.renderOptions())
            } finally {
                _lockApplying.value = false
            }
            if (result.imageApplied) refreshApplied()
            onResult(result)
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
        app.stateAt(s, instant, zone)

    fun upcomingEvents(s: AppSettings, date: LocalDate, zone: ZoneId): (Instant) -> SkyEvents.Upcoming? =
        app.skyEvents.upcomingForDay(date, zone = zone, lat = s.latitude, lon = s.longitude)

    fun fixedState(sky: Sky): SkyState = SkySchedule.fixedState(celestial, sky)
}
