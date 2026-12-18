package es.skyhours.app.ui

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.provider.Settings
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import es.skyhours.app.SkyHoursApp
import es.skyhours.app.data.AppSettings
import es.skyhours.app.data.City
import es.skyhours.app.data.CityIndex
import es.skyhours.app.data.SampledPickerLock
import es.skyhours.app.data.WallpaperPickerReconciliation
import es.skyhours.app.sky.RenderOptions
import es.skyhours.app.sky.Sky
import es.skyhours.app.sky.SkyEvents
import es.skyhours.app.sky.SkySchedule
import es.skyhours.app.sky.ShootingStarTimer
import es.skyhours.app.sky.SkyState
import es.skyhours.app.wallpaper.AppliedState
import es.skyhours.app.wallpaper.LiveEngines
import es.skyhours.app.wallpaper.StaticImageResult
import es.skyhours.app.wallpaper.Target
import es.skyhours.app.wallpaper.WallpaperActions
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.UUID
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

private const val PICKER_RECONCILIATION_MS = 5_000L
private const val PICKER_POLL_MS = 700L
private const val PICKER_ID = "wallpaper_picker_id"
private const val PICKER_RESULT_DEADLINE = "wallpaper_picker_result_deadline"

class SkyViewModel(
    application: Application,
    private val savedStateHandle: SavedStateHandle,
) : AndroidViewModel(application) {
    private val app = application as SkyHoursApp

    val palette = app.palette
    val celestial = app.celestial
    internal val headerShootingStars by lazy { ShootingStarTimer(celestial.live, app.skyEvents.appearance.meteor) }
    private val skyGridCache = SkyGridCache(palette, celestial, app::stateAt)

    /** Null until DataStore has answered (a few milliseconds): the UI shows nothing meanwhile. */
    val settings: StateFlow<AppSettings?> =
        app.settingsWithCityZone.map { saved ->
            saved.copy(fixedSkyId = palette.fixedSky(saved.fixedSkyId).id, lockSkyId = palette.fixedSky(saved.lockSkyId).id)
        }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private val _applied = MutableStateFlow(AppliedState(home = false, lock = false))
    val applied: StateFlow<AppliedState> = _applied
    private val _lockApplying = MutableStateFlow(false)
    val lockApplying: StateFlow<Boolean> = _lockApplying
    private var wallpaperPickerRefresh: Job? = null
    private var latePickerReconciliation: Job? = null
    private val bootCount by lazy { Settings.Global.getInt(app.contentResolver, Settings.Global.BOOT_COUNT, 0) }

    private val _lockAlsoNotice = MutableStateFlow(false)
    /**
     * Set when a picker opened from Home ended with the lock screen ours as well although it was not before: some
     * phones apply the live wallpaper to both screens whatever the user chose. Home says so once, until the next apply.
     */
    val lockAlsoNotice: StateFlow<Boolean> = _lockAlsoNotice

    /** Where the wallpaper was just set from the welcome screen; Home says so once, then clears it. */
    private val _welcomeNotice = MutableStateFlow<AppliedState?>(null)
    val welcomeNotice: StateFlow<AppliedState?> = _welcomeNotice

    private val _cities = MutableStateFlow<CityIndex?>(null)
    val cities: StateFlow<CityIndex?> = _cities
    private var citiesLoading = false

    private val restoredPicker = viewModelScope.async {
        val saved = app.settings.readWallpaperPicker()
        if (!savedStateHandle.contains(PICKER_ID) && !savedStateHandle.contains(PICKER_RESULT_DEADLINE)) {
            saved.reconciliation?.let { savedStateHandle[PICKER_ID] = it.id }
        }
        _lockAlsoNotice.value = saved.noticePending
        refreshApplied()
        saved.reconciliation
    }

    init {
        viewModelScope.launch { LiveEngines.changes.collect { refreshApplied() } }
        wallpaperPickerRefresh = viewModelScope.launch {
            val picker = restoredPicker.await() ?: return@launch
            if (picker.bootCount != bootCount) {
                clearPickerReconciliation(picker.id)
                return@launch
            }
            val deadline = savedStateHandle.get<Long>(PICKER_RESULT_DEADLINE)
            val pending = if (picker.deadline == null && deadline != null &&
                savedStateHandle.get<String>(PICKER_ID) == picker.id
            ) {
                savePickerResult(deadline, picker.id)
            } else {
                picker
            }
            pending?.let { reconcileWallpaperPicker(it) }
        }
    }

    fun refreshApplied(): AppliedState {
        val actual = WallpaperActions.applied(app)
        if (actual.lockKnown && !actual.lock) dismissLockAlsoNotice()
        _applied.value = actual
        return actual
    }

    /**
     * Opens the system picker. With [watchLock] (the picker of Home, where the user may ask for the home screen only)
     * the lock screen is remembered, so that [finishWallpaperPicker] can tell whether the phone also took it.
     */
    fun openWallpaperPicker(context: Context, watchLock: Boolean = false, launch: (Intent) -> Unit) {
        stopPickerRefresh()
        savedStateHandle.remove<Long>(PICKER_RESULT_DEADLINE)
        wallpaperPickerRefresh = viewModelScope.launch {
            restoredPicker.await()
            val before = if (watchLock) WallpaperActions.applied(app) else null
            val picker = WallpaperPickerReconciliation(
                id = UUID.randomUUID().toString(),
                beforeLock = before?.takeIf { it.lockKnown }?.lock,
                bootCount = bootCount,
            )
            app.settings.editWallpaperPicker { it.copy(reconciliation = picker) } ?: return@launch
            savedStateHandle[PICKER_ID] = picker.id
            var launched = false
            WallpaperActions.openPicker(context) {
                launch(it)
                launched = true
            }
            if (!launched) clearPickerReconciliation(picker.id)
        }
    }

    fun dismissLockAlsoNotice() {
        if (!_lockAlsoNotice.compareAndSet(true, false)) return
        viewModelScope.launch { app.settings.editWallpaperPicker { it.copy(noticePending = false) } }
    }

    fun finishWallpaperPicker(resultCode: Int) {
        val returnedAt = SystemClock.elapsedRealtime()
        val deadline = (returnedAt + PICKER_RECONCILIATION_MS).takeIf { resultCode == Activity.RESULT_OK }
        // Android can save the activity before DataStore commits the delivered result.
        if (deadline != null) savedStateHandle[PICKER_RESULT_DEADLINE] = deadline
        else savedStateHandle.remove<Long>(PICKER_RESULT_DEADLINE)
        stopPickerRefresh()
        refreshApplied()
        wallpaperPickerRefresh = viewModelScope.launch {
            restoredPicker.await()
            if (deadline == null) {
                clearPickerReconciliation()
                settleWallpaperPicker(returnedAt)
                refreshApplied()
                return@launch
            }

            savePickerResult(deadline)?.let { reconcileWallpaperPicker(it) }
        }
    }

    private suspend fun savePickerResult(deadline: Long, pickerId: String? = null): WallpaperPickerReconciliation? {
        val saved = app.settings.editWallpaperPicker { state ->
            val picker = state.reconciliation ?: return@editWallpaperPicker state
            if (pickerId != null && picker.id != pickerId) return@editWallpaperPicker state
            if (picker.bootCount != bootCount) return@editWallpaperPicker state.copy(reconciliation = null)
            if (picker.deadline != null) return@editWallpaperPicker state
            state.copy(reconciliation = picker.copy(deadline = deadline), noticePending = false)
        } ?: return null
        savedStateHandle.remove<Long>(PICKER_RESULT_DEADLINE)
        if (!saved.noticePending) _lockAlsoNotice.value = false
        return saved.reconciliation?.takeIf { pickerId == null || it.id == pickerId }
    }

    private suspend fun settleWallpaperPicker(returnedAt: Long) {
        // Use the original settle time after restoration. Android can publish destinations after returning.
        val pollAt = returnedAt + PICKER_POLL_MS
        if (SystemClock.elapsedRealtime() < pollAt) {
            delay(pollAt - SystemClock.elapsedRealtime())
            refreshApplied()
        }
        delay(pollAt + PICKER_POLL_MS - SystemClock.elapsedRealtime())
    }

    private suspend fun reconcileWallpaperPicker(picker: WallpaperPickerReconciliation) {
        val deadline = picker.deadline ?: return
        if (picker.settingsUpdated && SystemClock.elapsedRealtime() >= deadline) {
            clearPickerReconciliation(picker.id)
            return
        }
        if (!picker.settingsUpdated) settleWallpaperPicker(deadline - PICKER_RECONCILIATION_MS)

        val actual = refreshApplied()
        // A successful picker result still updates Settings if the device slept past the notice deadline.
        val saved = recordPickerSample(picker, actual) ?: return
        latePickerReconciliation = viewModelScope.launch {
            var current = saved
            var previous = actual
            while (true) {
                val remaining = deadline - SystemClock.elapsedRealtime()
                if (remaining <= 0) break
                val report = withTimeoutOrNull(minOf(PICKER_POLL_MS, remaining)) {
                    applied.first { it != previous }
                }
                if (SystemClock.elapsedRealtime() >= deadline) break
                // The manager can publish new destinations without a live engine change.
                val confirmed = report ?: refreshApplied()
                current = recordPickerSample(current, confirmed) ?: return@launch
                previous = confirmed
            }
            clearPickerReconciliation(picker.id)
        }
    }

    private suspend fun recordPickerSample(
        picker: WallpaperPickerReconciliation,
        actual: AppliedState,
    ): WallpaperPickerReconciliation? {
        val sampledLock = when {
            !actual.lockKnown -> SampledPickerLock.UNKNOWN
            actual.lock -> SampledPickerLock.APPLIED
            else -> SampledPickerLock.NOT_APPLIED
        }
        val lockChanged = sampledLock != picker.lastSampledLock
        val updateSettings = !picker.settingsUpdated || (lockChanged && actual.lockKnown && picker.lastSampledLock != null)
        val earnNotice = !picker.noticeEarned && lockAlsoTaken(picker.beforeLock, actual) &&
            SystemClock.elapsedRealtime() < checkNotNull(picker.deadline)
        if (!updateSettings && !earnNotice && !lockChanged) return picker
        val saved = app.settings.saveWallpaperPickerSample(
            picker, sampledLock, if (updateSettings) actual::lockModeAfterPicker else null, earnNotice,
        ) ?: return null
        val record = saved.reconciliation?.takeIf { it.id == picker.id } ?: return null
        if (earnNotice && saved.noticePending) {
            _lockAlsoNotice.value = true
            if (_applied.value.lockKnown && !_applied.value.lock) dismissLockAlsoNotice()
        }
        return record
    }

    suspend fun awaitWallpaperPicker() {
        wallpaperPickerRefresh?.join()
    }

    internal fun cancelLockReconciliation(): Job {
        stopPickerRefresh()
        savedStateHandle.remove<Long>(PICKER_RESULT_DEADLINE)
        return viewModelScope.launch {
            restoredPicker.await()
            clearPickerReconciliation()
        }
    }

    private fun stopPickerRefresh() {
        wallpaperPickerRefresh?.cancel()
        latePickerReconciliation?.cancel()
    }

    private suspend fun clearPickerReconciliation(id: String? = null) {
        app.settings.editWallpaperPicker { state ->
            if (id == null || state.reconciliation?.id == id) state.copy(reconciliation = null) else state
        }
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

    fun setShootingStars(enabled: Boolean) {
        viewModelScope.launch { app.settings.setShootingStars(enabled) }
    }

    fun setClouds(enabled: Boolean) {
        viewModelScope.launch { app.settings.setClouds(enabled) }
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
        val sky = palette.fixedSky(skyId)
        viewModelScope.launch {
            val result = try {
                applyStillImage(context, fixedState(sky), s.renderOptions(), Target.LOCK).await()
            } finally {
                _lockApplying.value = false
            }
            onResult(result)
        }
    }

    /** A confirmed image change can finish even if its sheet closes while Android is applying it. */
    internal fun applyStillImage(context: Context, state: SkyState, options: RenderOptions, target: Target) =
        viewModelScope.async {
            if (target != Target.HOME) cancelLockReconciliation().join()
            WallpaperActions.setStaticImage(context, state, options, target).also { result ->
                if (result.imageApplied) {
                    if (target != Target.HOME) dismissLockAlsoNotice()
                    refreshApplied()
                }
            }
        }

    /** Reads the city base once, off the main thread. */
    fun loadCities() {
        if (citiesLoading || _cities.value != null) return
        citiesLoading = true
        viewModelScope.launch {
            _cities.value = app.loadCities()
        }
    }

    internal fun rememberCity(city: City) = app.savedCities.remember(city)

    // ---- schedule helpers shared by the screens -----------------------------------------------

    /** The sky at a real instant: what the wallpaper itself shows. */
    fun stateAt(s: AppSettings, instant: Instant, zone: ZoneId = ZoneId.systemDefault()): SkyState =
        app.stateAt(s, instant, zone)

    fun upcomingEvents(s: AppSettings, date: LocalDate, zone: ZoneId): (Instant) -> SkyEvents.Upcoming? =
        app.skyEvents.upcomingForDay(date, zone = zone, lat = s.latitude, lon = s.longitude)

    /** The sky calendar: every event of the next twelve months, for the place of [s]. */
    fun upcomingYear(s: AppSettings, now: Instant, zone: ZoneId): List<SkyEvents.Dated> =
        app.skyEvents.upcomingYear(now, zone, s.latitude, s.longitude)

    fun fixedState(sky: Sky): SkyState = SkySchedule.fixedState(celestial, sky)

    internal fun skyGrid(s: AppSettings, now: ZonedDateTime): SkyGrid = skyGridCache.get(s, now)
}

/**
 * True when a picker that began with the lock screen not ours ended with both screens ours. The system picker does
 * not say what the user chose, so this is the closest the app can get to "the phone also took the lock screen".
 */
internal fun lockAlsoTaken(beforeLock: Boolean?, after: AppliedState): Boolean =
    beforeLock == false && after.home && after.lock

/** The notice stays up only while the lock screen is still ours. */
internal fun showLockAlsoNotice(pending: Boolean, applied: AppliedState): Boolean = pending && applied.lock
