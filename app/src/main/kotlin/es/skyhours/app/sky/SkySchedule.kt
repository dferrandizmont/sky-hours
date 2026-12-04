package es.skyhours.app.sky

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.math.abs

enum class ScheduleKind { ORIGINAL, SUN, CUSTOM }

sealed interface SkyMode {
    /** One sky for ever: no redraws except on visibility. */
    data class Fixed(val skyId: String) : SkyMode

    data class Auto(val kind: ScheduleKind) : SkyMode
}

/** Everything [SkySchedule] needs besides the clock. [customMinutes] maps sky id to minutes after midnight. */
data class ScheduleConfig(
    val mode: SkyMode = SkyMode.Auto(ScheduleKind.ORIGINAL),
    val customMinutes: Map<String, Int> = emptyMap(),
    val latitude: Double? = null,
    val longitude: Double? = null,
)

/** A sky pinned to a moment of the day (minutes after local midnight; may be unwrapped, i.e. outside 0..1440). */
class Anchor(val sky: Sky, val minutes: Double)

/**
 * What to draw at one instant: the sky below ([a]) fades into the sky above ([b]) by [mix]
 * (in OKLCH), plus how visible the sun and moon are and where the sun is.
 */
class SkyState(
    val a: Sky,
    val b: Sky,
    val mix: Float,
    val sunElevation: Float,
    val sunOpacity: Float,
    val moonOpacity: Float,
    /** Phase of the moon; by default the waxing crescent of the still images. */
    val moon: MoonLook = MoonLook.CRESCENT,
    /** How complete the star field is: 0 by day, 1 at night (from the sun's elevation). */
    val starsOpacity: Float = 0f,
) {
    fun withMoon(look: MoonLook) = SkyState(a, b, mix, sunElevation, sunOpacity, moonOpacity, look, starsOpacity)

    fun withStarsOpacity(opacity: Float) = SkyState(a, b, mix, sunElevation, sunOpacity, moonOpacity, moon, opacity)

    val dominant: Sky get() = if (mix < 0.5f) a else b

    /**
     * Four sRGB stops (top to bottom) of the fade from [a] into [b]: each stop blends in OKLCH
     * along the shortest hue path (yellow into purple goes through orange and pink, not through a
     * muddy brown). Length 12: r,g,b per stop. The vertical gradient inside one sky is not touched.
     */
    fun stops(): FloatArray {
        val out = FloatArray(a.colors.size * 3)
        for (i in a.colors.indices) {
            val c = ColorMath.mixOklch(a.colors[i], b.colors[i], mix)
            for (k in 0..2) out[i * 3 + k] = c[k]
        }
        return out
    }
}

sealed interface CustomError {
    /** The time of [sky] is not strictly later than that of [after]. */
    data class OutOfOrder(val sky: Sky, val after: Sky) : CustomError

    data class OutOfRange(val sky: Sky) : CustomError
}

object SkySchedule {
    /** Never let two anchors sit closer than this (minutes): the fade would be a step. */
    private const val MIN_GAP = 1.0

    // ---- Custom schedule -------------------------------------------------------------------

    /** Custom times, filling gaps with the original ones. */
    fun customTimes(palette: SkyPalette, custom: Map<String, Int>): Map<String, Int> =
        palette.skies.associate { it.id to (custom[it.id] ?: it.minutes) }

    /** The ten times must increase strictly in palette order within one day. */
    fun validateCustom(palette: SkyPalette, custom: Map<String, Int>): CustomError? {
        val times = customTimes(palette, custom)
        var prev: Sky? = null
        for (sky in palette.skies) {
            val t = times.getValue(sky.id)
            if (t !in 0..1439) return CustomError.OutOfRange(sky)
            if (prev != null && t <= times.getValue(prev.id)) return CustomError.OutOfOrder(sky, prev)
            prev = sky
        }
        return null
    }

    // ---- Anchors ---------------------------------------------------------------------------

    private fun originalAnchors(palette: SkyPalette) =
        palette.skies.map { Anchor(it, it.minutes.toDouble()) }

    private fun customAnchors(palette: SkyPalette, custom: Map<String, Int>): List<Anchor> {
        if (validateCustom(palette, custom) != null) return originalAnchors(palette)
        val t = customTimes(palette, custom)
        return palette.skies.map { Anchor(it, t.getValue(it.id).toDouble()) }
    }

    /**
     * Anchors for the sun-driven schedule on [date] at (lat, lon), as minutes of the civil day
     * (the clock on the wall in [zone], daylight saving included). Skies whose event does not
     * exist that day (polar day/night, white nights) are left out; the rest share the day.
     * Never returns an empty or unordered list. This is what the screens show; the wallpaper
     * itself fades along the real timeline (see [resolveAt]).
     */
    fun sunAnchors(palette: SkyPalette, date: LocalDate, lat: Double, lon: Double, zone: ZoneId): List<Anchor> {
        val (day, events) = sunEvents(palette, date, lat, lon, zone) ?: return originalAnchors(palette)
        return events.map { Anchor(it.sky, day.toCivilMinutes(it.minutes)) }
    }

    /**
     * The sun events of one date on the real timeline: [Anchor.minutes] is minutes since the Unix
     * epoch. Null when the place is invalid. Offsets from solar noon are real minutes, so a
     * daylight-saving change never bends them.
     */
    private fun sunEvents(
        palette: SkyPalette, date: LocalDate, lat: Double, lon: Double, zone: ZoneId,
    ): Pair<Solar.Day, List<Anchor>>? {
        if (lat.isNaN() || lon.isNaN() || abs(lat) > 90.0 || abs(lon) > 180.0) return null
        val day = Solar.day(date, lat, lon, zone)
        if (day.noonEpochMinutes.isNaN() || day.declination.isNaN()) return null
        val raw = ArrayList<Anchor>()
        fun add(order: Int, epoch: Double?) {
            if (epoch != null && !epoch.isNaN()) raw += Anchor(palette.byOrder(order), epoch)
        }

        val rise = day.offsetMinutes(Solar.HORIZON)
        val alwaysUp = rise == null && day.noonElevation > Solar.HORIZON
        if (alwaysUp) {
            // Midnight sun: no night. Stretch the closest day skies over the sun's real range.
            val noonSky = nearestDaySky(palette, day.noonElevation)
            val midnightSky = nearestDaySky(palette, day.midnightElevation)
            raw += Anchor(noonSky, day.epochAt(0.0))
            if (midnightSky !== noonSky) raw += Anchor(midnightSky, day.epochAt(720.0))
            return day to (normalise(raw) ?: return null)
        }

        add(1, day.offsetMinutes(-18.0)?.let { day.epochAt(-it) })
        add(2, day.offsetMinutes(-6.0)?.let { day.epochAt(-it) })
        if (rise != null) {
            add(3, day.epochAt(-rise))
            add(4, day.epochAt(-rise + palette.fractionBetween("sky-0830", "sky-0647", "sky-1204") * rise))
            add(5, day.epochAt(0.0))
            add(6, day.epochAt(palette.fractionBetween("sky-1540", "sky-1204", "sky-1822") * rise))
            add(7, day.epochAt(palette.fractionBetween("sky-1755", "sky-1204", "sky-1822") * rise))
            add(8, day.epochAt(rise))
        }
        add(9, day.offsetMinutes(-8.0)?.let { day.epochAt(it) })
        if (day.midnightElevation < -8.0) add(10, day.epochAt(720.0))
        return day to (normalise(raw) ?: return null)
    }

    /**
     * The sun events of the day before, [date] and the day after, in one ordered list on the real
     * timeline. Looking at the neighbours means midnight is not a seam: the fade that is under way
     * at 00:00 simply carries on, even when an event appears or vanishes between two dates.
     */
    private fun sunTimeline(palette: SkyPalette, date: LocalDate, lat: Double, lon: Double, zone: ZoneId): List<Anchor>? {
        val all = ArrayList<Anchor>()
        for (k in -1L..1L) all += sunEvents(palette, date.plusDays(k), lat, lon, zone)?.second ?: return null
        val sorted = all.sortedBy { it.minutes }
        val out = ArrayList<Anchor>()
        for (a in sorted) if (out.isEmpty() || a.minutes - out.last().minutes >= MIN_GAP) out += a
        return out
    }

    private fun nearestDaySky(palette: SkyPalette, elevation: Double): Sky =
        palette.skies.filter { it.sunElevation >= 0 }.minByOrNull { abs(it.sunElevation - elevation) }!!

    /** Sort and drop anchors that crowd the previous one. Null if nothing is left. */
    private fun normalise(raw: List<Anchor>): List<Anchor>? {
        if (raw.isEmpty()) return null
        val sorted = raw.sortedBy { it.minutes }
        val out = ArrayList<Anchor>()
        for (a in sorted) {
            if (out.isEmpty() || a.minutes - out.last().minutes >= MIN_GAP) out += a
        }
        // Wrap-around gap (last -> first + 24 h) must also stay open.
        while (out.size > 1 && out.first().minutes + 1440.0 - out.last().minutes < MIN_GAP) out.removeAt(out.size - 1)
        return out
    }

    fun anchors(palette: SkyPalette, config: ScheduleConfig, date: LocalDate, zone: ZoneId): List<Anchor> {
        val mode = config.mode
        if (mode is SkyMode.Fixed) return listOf(Anchor(palette.fixedSky(mode.skyId), 0.0))
        return when ((mode as SkyMode.Auto).kind) {
            ScheduleKind.ORIGINAL -> originalAnchors(palette)
            ScheduleKind.CUSTOM -> customAnchors(palette, config.customMinutes)
            ScheduleKind.SUN -> {
                val lat = config.latitude
                val lon = config.longitude
                if (lat == null || lon == null) originalAnchors(palette)
                else sunAnchors(palette, date, lat, lon, zone)
            }
        }
    }

    // ---- State at a moment -----------------------------------------------------------------

    /** [minutes] is a time of day (any real number: it is wrapped). */
    fun stateAt(palette: SkyPalette, celestial: Celestial, anchors: List<Anchor>, minutes: Double): SkyState {
        require(anchors.isNotEmpty())
        if (anchors.size == 1) return build(celestial, anchors[0].sky, anchors[0].sky, 0f)
        val first = anchors.first().minutes
        // Bring m into [first, first + 1440).
        val m = first + (minutes - first).mod(1440.0)
        for (i in anchors.indices) {
            val a = anchors[i]
            val last = i == anchors.lastIndex
            val bT = if (last) anchors[0].minutes + 1440.0 else anchors[i + 1].minutes
            if (m < bT) {
                val b = if (last) anchors[0] else anchors[i + 1]
                val span = bT - a.minutes
                val mix = if (span <= 0.0) 0.0 else ((m - a.minutes) / span).coerceIn(0.0, 1.0)
                return build(celestial, a.sky, b.sky, mix.toFloat())
            }
        }
        return build(celestial, anchors.last().sky, anchors.first().sky, 1f)
    }

    private fun build(celestial: Celestial, a: Sky, b: Sky, mix: Float): SkyState {
        val elevation = a.sunElevation + (b.sunElevation - a.sunElevation) * mix
        val sun = ColorMath.smoothstep(celestial.sunFadeFrom, celestial.sunFadeTo, elevation)
        var moonWeight = 0f
        if (a.id == celestial.moonSkyId) moonWeight += 1f - mix
        if (b.id == celestial.moonSkyId) moonWeight += mix
        val moon = ColorMath.smoothstep(0f, 0.35f, moonWeight.coerceIn(0f, 1f))
        return SkyState(
            a, b, mix, elevation, sun, moon,
            MoonLook(celestial.moonStaticIllumination, waxing = true, north = true),
            celestial.stars.strength(elevation),
        )
    }

    fun fixedState(celestial: Celestial, sky: Sky): SkyState = build(celestial, sky, sky, 0f)

    /** Fade on a real timeline of anchors (minutes since the epoch): between the two around [epochMinutes]. */
    private fun stateOnTimeline(celestial: Celestial, anchors: List<Anchor>, epochMinutes: Double): SkyState {
        if (anchors.size == 1 || epochMinutes < anchors.first().minutes) {
            return build(celestial, anchors.first().sky, anchors.first().sky, 0f)
        }
        var i = anchors.lastIndex
        while (i > 0 && anchors[i].minutes > epochMinutes) i--
        if (i == anchors.lastIndex) return build(celestial, anchors[i].sky, anchors[i].sky, 0f)
        val a = anchors[i]
        val b = anchors[i + 1]
        val span = b.minutes - a.minutes
        val mix = if (span <= 0.0) 0.0 else ((epochMinutes - a.minutes) / span).coerceIn(0.0, 1.0)
        return build(celestial, a.sky, b.sky, mix.toFloat())
    }

    /**
     * The sky at a real [instant]. The real-sun schedule follows the sun along the real timeline
     * (daylight-saving changes and midnight are not seams); original and custom schedules are
     * civil: the clock on the wall decides, so a repeated hour shows the same sky twice.
     */
    fun resolveAt(palette: SkyPalette, celestial: Celestial, config: ScheduleConfig, instant: Instant, zone: ZoneId): SkyState =
        withRealMoon(resolveSky(palette, celestial, config, instant, zone), config, instant)

    /** The moon as it really is at [instant], seen from the saved place's hemisphere (north without a place). */
    private fun withRealMoon(state: SkyState, config: ScheduleConfig, instant: Instant): SkyState =
        state.withMoon(MoonPhase.lookAt(instant, north = (config.latitude ?: 1.0) >= 0.0))

    private fun resolveSky(palette: SkyPalette, celestial: Celestial, config: ScheduleConfig, instant: Instant, zone: ZoneId): SkyState {
        val local = LocalDateTime.ofInstant(instant, zone)
        val date = local.toLocalDate()
        val minutes = local.toLocalTime().toNanoOfDay() / 6.0e10
        val mode = config.mode
        if (mode is SkyMode.Auto && mode.kind == ScheduleKind.SUN) {
            val lat = config.latitude
            val lon = config.longitude
            if (lat != null && lon != null && lat in -90.0..90.0 && lon in -180.0..180.0) {
                val timeline = sunTimeline(palette, date, lat, lon, zone)
                val state = if (timeline != null) {
                    val epochMinutes = instant.epochSecond / 60.0 + instant.nano / 6.0e10
                    stateOnTimeline(celestial, timeline, epochMinutes)
                } else {
                    stateAt(palette, celestial, originalAnchors(palette), minutes)
                }
                return state.withStarsOpacity(celestial.stars.strength(Solar.elevation(instant, lat, lon).toFloat()))
            }
        }
        return stateAt(palette, celestial, anchors(palette, config, date, zone), minutes)
    }

    /** A nonexistent time moves forward by the gap. A repeated time selects its first occurrence. */
    fun civilInstant(date: LocalDate, zone: ZoneId, minutes: Double): Instant {
        val nanos = Math.round(minutes.wrapDay() * 6.0e10).mod(86_400_000_000_000L)
        return date.atStartOfDay().plusNanos(nanos).atZone(zone).toInstant()
    }

    /** One-stop helper: state for [config] at [minutes] (civil time of day) of [date]. */
    internal fun resolve(
        palette: SkyPalette,
        celestial: Celestial,
        config: ScheduleConfig,
        date: LocalDate,
        zone: ZoneId,
        minutes: Double,
    ): SkyState = resolveAt(palette, celestial, config, civilInstant(date, zone, minutes), zone)

    /** Effective time of every sky for the UI: sky id -> minutes of day (wrapped), absent when skipped. */
    fun effectiveTimes(anchors: List<Anchor>, fixed: Boolean): Map<String, Int> =
        if (fixed) emptyMap()
        else anchors.associate { it.sky.id to Math.round(it.minutes.wrapDay()).toInt().mod(1440) }
}
