package es.skyhours.app.data

import android.content.Context
import androidx.datastore.core.DataMigration
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import es.skyhours.app.sky.RenderOptions
import es.skyhours.app.sky.ScheduleConfig
import es.skyhours.app.sky.ScheduleKind
import es.skyhours.app.sky.SkyMode
import java.io.IOException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.retryWhen

enum class LockMode { NONE, STATIC, ANIMATED }

data class AppSettings(
    val onboarded: Boolean = false,
    val fixed: Boolean = false,
    val schedule: ScheduleKind = ScheduleKind.ORIGINAL,
    val fixedSkyId: String = DEFAULT_FIXED_SKY,
    /** Sky id -> minutes after midnight, only the ones the user changed. */
    val customMinutes: Map<String, Int> = emptyMap(),
    val latitude: Double? = null,
    val longitude: Double? = null,
    val placeName: String? = null,
    val systemColorsFollow: Boolean = true,
    /** Sky the system colours stay on while [systemColorsFollow] is off. */
    val frozenColorsSkyId: String? = null,
    val sunMoon: Boolean = true,
    val grain: Boolean = true,
    val lockMode: LockMode = LockMode.NONE,
    /** Sky of the "still sky" lock screen image. */
    val lockSkyId: String = DEFAULT_FIXED_SKY,
    /** Stars at night. */
    val stars: Boolean = true,
    /** Cross-fade from the last frame to the current sky when the screen is unlocked. */
    val unlockFade: Boolean = true,
    /** The user has picked a schedule, a mode or a place: from then on nothing is chosen for them. */
    val scheduleChosen: Boolean = false,
    /** The saved place was deduced from the time zone ([AutoPlace]); it follows the zone until the user picks one. */
    val placeAuto: Boolean = false,
    /** Time zone id the automatic place was deduced for. */
    val placeZone: String? = null,
    val sunArc: Boolean = true,
    val moonReal: Boolean = true,
    val oledNight: Boolean = false,
    val skyEvents: Boolean = true,
    val liveSky: Boolean = false,
) {
    fun renderOptions() = RenderOptions(
        sunMoon = sunMoon, grain = grain, stars = stars, oledNight = oledNight, skyEvents = skyEvents,
    )

    val hasPlace: Boolean get() = latitude != null && longitude != null

    fun withManualScheduleChoice(): AppSettings = copy(
        scheduleChosen = true,
        placeAuto = false,
        placeZone = null,
    )

    /** Stops the sky changing through the day: one sky for good. */
    fun pinned(skyId: String): AppSettings = withManualScheduleChoice().copy(fixed = true, fixedSkyId = skyId)

    /** Undo of [pinned]: puts back what the pin changed, but only while that same sky is still pinned. */
    fun unpinned(previous: AppSettings, skyId: String): AppSettings =
        if (fixed && fixedSkyId == skyId) {
            copy(
                fixed = previous.fixed,
                fixedSkyId = previous.fixedSkyId,
                scheduleChosen = previous.scheduleChosen,
                placeAuto = previous.placeAuto,
                placeZone = previous.placeZone,
            )
        } else {
            this
        }

    /** The sky follows the schedule again. */
    fun backToAutomatic(): AppSettings = withManualScheduleChoice().copy(fixed = false)

    fun toConfig(): ScheduleConfig = ScheduleConfig(
        mode = if (fixed) SkyMode.Fixed(fixedSkyId) else SkyMode.Auto(schedule),
        customMinutes = customMinutes,
        latitude = latitude,
        longitude = longitude,
        sunArc = sunArc,
        moonReal = moonReal,
        skyEvents = skyEvents,
    )

    /**
     * Forgets the saved place (coordinates, name, "my location" marker); the real-sun schedule goes back
     * to the original one, and the app does not deduce a place again (the user has chosen).
     */
    fun forgetPlace(): AppSettings = withManualScheduleChoice().copy(
        latitude = null,
        longitude = null,
        placeName = null,
        schedule = if (schedule == ScheduleKind.SUN) ScheduleKind.ORIGINAL else schedule,
    )

    /** A place the user picked, optionally for the moon without changing the wallpaper schedule. */
    fun withChosenPlace(lat: Double, lon: Double, name: String, keepSchedule: Boolean = false): AppSettings {
        val placed = withManualScheduleChoice().copy(latitude = lat, longitude = lon, placeName = name)
        return if (keepSchedule) placed else placed.copy(schedule = ScheduleKind.SUN, fixed = false)
    }

    companion object {
        const val DEFAULT_FIXED_SKY = "sky-2330"

        /** [placeName] marker for a place read from the device (the label is translated when shown). */
        const val PLACE_MINE = "@mine"
    }
}

internal val settingsCorruptionHandler = ReplaceFileCorruptionHandler<Preferences> { emptyPreferences() }

private val Context.settingsStore: DataStore<Preferences> by preferencesDataStore(
    name = "settings",
    corruptionHandler = settingsCorruptionHandler,
    produceMigrations = { listOf(SettingsRepository.legacyScheduleMigration) },
)

class SettingsRepository internal constructor(private val store: DataStore<Preferences>) {
    constructor(context: Context) : this(context.applicationContext.settingsStore)

    val flow: Flow<AppSettings> = flow {
        val initialDelayMillis = 1_000L
        var retryDelayMillis = initialDelayMillis
        emitAll(
            store.data
                .onEach { retryDelayMillis = initialDelayMillis }
                .retryWhen { error, _ ->
                    if (error !is IOException) return@retryWhen false
                    emit(emptyPreferences())
                    delay(retryDelayMillis)
                    retryDelayMillis = (retryDelayMillis * 2).coerceAtMost(300_000L)
                    true
                },
        )
    }.map { it.toSettings() }.distinctUntilChanged()

    suspend fun update(transform: (AppSettings) -> AppSettings): AppSettings =
        updateOrNull(transform) ?: flow.first()

    suspend fun setSunArc(enabled: Boolean) = update { it.copy(sunArc = enabled) }

    suspend fun setMoonReal(enabled: Boolean) = update { it.copy(moonReal = enabled) }

    suspend fun setOledNight(enabled: Boolean) = update { it.copy(oledNight = enabled) }

    suspend fun setSkyEvents(enabled: Boolean) = update { it.copy(skyEvents = enabled) }

    suspend fun setLiveSky(enabled: Boolean) = update { it.copy(liveSky = enabled) }

    internal suspend fun updateOrNull(transform: (AppSettings) -> AppSettings): AppSettings? = try {
        store.edit { prefs ->
            val current = prefs.toSettings()
            val next = transform(current)
            if (next != current) prefs.write(next)
        }.toSettings()
    } catch (_: IOException) {
        null
    }

    private object K {
        val onboarded = booleanPreferencesKey("onboarded")
        val fixed = booleanPreferencesKey("fixed")
        val schedule = stringPreferencesKey("schedule")
        val fixedSky = stringPreferencesKey("fixed_sky")
        val custom = stringPreferencesKey("custom_minutes")
        val lat = doublePreferencesKey("lat")
        val lon = doublePreferencesKey("lon")
        val place = stringPreferencesKey("place_name")
        val systemColors = booleanPreferencesKey("system_colors_follow")
        val frozen = stringPreferencesKey("frozen_colors_sky")
        val sunMoon = booleanPreferencesKey("sun_moon")
        val grain = booleanPreferencesKey("grain")
        val lock = stringPreferencesKey("lock_mode")
        val lockSky = stringPreferencesKey("lock_sky")
        val stars = booleanPreferencesKey("stars")
        val unlockFade = booleanPreferencesKey("unlock_fade")
        val scheduleChosen = booleanPreferencesKey("schedule_chosen")
        val placeAuto = booleanPreferencesKey("place_auto")
        val placeZone = stringPreferencesKey("place_zone")
        val sunArc = booleanPreferencesKey("sun_arc")
        val moonReal = booleanPreferencesKey("moon_real")
        val oledNight = booleanPreferencesKey("oled_night")
        val skyEvents = booleanPreferencesKey("sky_events")
        val liveSky = booleanPreferencesKey("live_sky")
    }

    private fun Preferences.toSettings(): AppSettings {
        val d = AppSettings()
        return AppSettings(
            onboarded = this[K.onboarded] ?: d.onboarded,
            fixed = this[K.fixed] ?: d.fixed,
            schedule = this[K.schedule]?.let { runCatching { ScheduleKind.valueOf(it) }.getOrNull() } ?: d.schedule,
            fixedSkyId = this[K.fixedSky] ?: d.fixedSkyId,
            customMinutes = decodeCustom(this[K.custom]),
            latitude = this[K.lat],
            longitude = this[K.lon],
            placeName = this[K.place],
            systemColorsFollow = this[K.systemColors] ?: d.systemColorsFollow,
            frozenColorsSkyId = this[K.frozen],
            sunMoon = this[K.sunMoon] ?: d.sunMoon,
            grain = this[K.grain] ?: d.grain,
            lockMode = this[K.lock]?.let { runCatching { LockMode.valueOf(it) }.getOrNull() } ?: d.lockMode,
            lockSkyId = this[K.lockSky] ?: d.lockSkyId,
            stars = this[K.stars] ?: d.stars,
            unlockFade = this[K.unlockFade] ?: d.unlockFade,
            scheduleChosen = this[K.scheduleChosen] ?: d.scheduleChosen,
            placeAuto = this[K.placeAuto] ?: d.placeAuto,
            placeZone = this[K.placeZone],
            sunArc = this[K.sunArc] ?: d.sunArc,
            moonReal = this[K.moonReal] ?: d.moonReal,
            oledNight = this[K.oledNight] ?: d.oledNight,
            skyEvents = this[K.skyEvents] ?: d.skyEvents,
            liveSky = this[K.liveSky] ?: d.liveSky,
        )
    }

    private fun androidx.datastore.preferences.core.MutablePreferences.write(s: AppSettings) {
        this[K.onboarded] = s.onboarded
        this[K.fixed] = s.fixed
        this[K.schedule] = s.schedule.name
        this[K.fixedSky] = s.fixedSkyId
        this[K.custom] = encodeCustom(s.customMinutes)
        if (s.latitude != null && s.longitude != null) {
            this[K.lat] = s.latitude
            this[K.lon] = s.longitude
        } else {
            remove(K.lat); remove(K.lon)
        }
        if (s.placeName != null) this[K.place] = s.placeName else remove(K.place)
        this[K.systemColors] = s.systemColorsFollow
        if (s.frozenColorsSkyId != null) this[K.frozen] = s.frozenColorsSkyId else remove(K.frozen)
        this[K.sunMoon] = s.sunMoon
        this[K.grain] = s.grain
        this[K.lock] = s.lockMode.name
        this[K.lockSky] = s.lockSkyId
        this[K.stars] = s.stars
        this[K.unlockFade] = s.unlockFade
        this[K.scheduleChosen] = s.scheduleChosen
        this[K.placeAuto] = s.placeAuto
        if (s.placeZone != null) this[K.placeZone] = s.placeZone else remove(K.placeZone)
        this[K.sunArc] = s.sunArc
        this[K.moonReal] = s.moonReal
        this[K.oledNight] = s.oledNight
        this[K.skyEvents] = s.skyEvents
        this[K.liveSky] = s.liveSky
    }

    internal companion object {
        val legacyScheduleMigration = object : DataMigration<Preferences> {
            override suspend fun shouldMigrate(currentData: Preferences): Boolean {
                val automatic = currentData[K.placeAuto] == true
                val chosen = currentData[K.scheduleChosen]
                if (chosen == true) return automatic
                val schedule = currentData[K.schedule]
                val manualPlace = !automatic &&
                    (currentData[K.lat] != null || currentData[K.lon] != null || currentData[K.place] != null)
                return currentData[K.fixed] == true || schedule == ScheduleKind.CUSTOM.name ||
                    currentData[K.fixedSky]?.let { it != AppSettings.DEFAULT_FIXED_SKY } == true ||
                    decodeCustom(currentData[K.custom]).isNotEmpty() || manualPlace ||
                    (chosen == null && !automatic && schedule == ScheduleKind.SUN.name)
            }

            override suspend fun migrate(currentData: Preferences): Preferences =
                currentData.toMutablePreferences().apply {
                    this[K.scheduleChosen] = true
                    if (this[K.placeAuto] == true) {
                        this[K.placeAuto] = false
                        remove(K.placeZone)
                    }
                }

            override suspend fun cleanUp() = Unit
        }

        fun encodeCustom(m: Map<String, Int>) = m.entries.joinToString(";") { "${it.key}=${it.value}" }

        fun decodeCustom(s: String?): Map<String, Int> {
            if (s.isNullOrBlank()) return emptyMap()
            return s.split(";").mapNotNull {
                val p = it.split("=")
                val v = p.getOrNull(1)?.toIntOrNull()
                if (p.size == 2 && v != null && v in 0..1439) p[0] to v else null
            }.toMap()
        }
    }
}
