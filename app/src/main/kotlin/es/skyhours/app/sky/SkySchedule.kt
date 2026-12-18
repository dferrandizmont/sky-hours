package es.skyhours.app.sky

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import kotlin.math.abs
import kotlin.math.roundToInt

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
    val sunArc: Boolean = true,
    val moonReal: Boolean = true,
    val skyEvents: Boolean = true,
    val cityZone: ZoneId? = null,
    val useLongitudeForSunZone: Boolean = true,
)

/** A sky pinned to a moment of the day (minutes after local midnight; may be unwrapped, i.e. outside 0..1440). */
class Anchor(val sky: Sky, val minutes: Double, internal val epochMinutes: Double? = null)

/** Ellipse centre and dimensions are fractions of canvas width/height; color is opaque ARGB. */
data class VisibleCloud(val x: Float, val y: Float, val width: Float, val height: Float, val alpha: Float, val color: Int)

/** Draw only the illuminated part, without halo or earthshine. Coordinates are normalized. */
data class DayMoonState(val x: Float, val y: Float, val alpha: Float, val look: MoonLook)

/**
 * What to draw at one instant: the sky below ([a]) fades into the sky above ([b]) by [mix]
 * (in OKLCH), plus the positions and opacities of the sun and moon.
 */
data class SkyState(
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
    val sunX: Float,
    val moonX: Float,
    val moonY: Float,
    val meteorSeed: Int? = null,
    val showerSeed: Int? = null,
    val dayMoon: DayMoonState? = null,
    /** Height of the sun disc (fraction of the canvas); null: the nominal height of [sunElevation]. Real-sun mode sets it from the real elevation. */
    val sunY: Float? = null,
    /** 0..1: how much moonlight washes out the faint stars (real moon only; 0 is the full field). */
    val moonlight: Float = 0f,
    /** 0..1: strength of the warm horizon glow under the sun (automatic schedules only). */
    val horizonGlow: Float = 0f,
    /** The local date's number for the cloud layout; 0 is the layout of celestial.json. */
    val cloudSeed: Int = 0,
    /** 0..1: how far the sun disc and halo lean towards amber near the horizon (automatic schedules only). */
    val sunWarmth: Float = 0f,
    /** 0..1: how far the moon disc and halo lean towards pale gold near the horizon (real moon only; the eclipse colour wins). */
    val moonWarmth: Float = 0f,
) {
    fun withMoon(look: MoonLook) = copy(moon = look)

    internal val isShootingStarNight: Boolean get() = starsOpacity > METEOR_STAR_STRENGTH

    internal fun visibleMeteor(stars: Boolean): Int? =
        meteorSeed.takeIf { stars && starsOpacity > METEOR_STAR_STRENGTH }

    val dominant: Sky get() = if (mix < 0.5f) a else b

    /**
     * Four sRGB stops (top to bottom) of the fade from [a] into [b]: each stop blends in OKLCH
     * along the shortest hue path (yellow into purple goes through orange and pink, not through a
     * muddy brown). Length 12: r,g,b per stop. The vertical gradient inside one sky is not touched.
     */
    fun stops(oled: Boolean = false): FloatArray {
        val left = a.colors(oled)
        val right = b.colors(oled)
        val out = FloatArray(left.size * 3)
        for (i in left.indices) {
            val c = ColorMath.mixOklch(left[i], right[i], mix)
            for (k in 0..2) out[i * 3 + k] = c[k]
        }
        return out
    }

    internal fun usesOledColors(oled: Boolean): Boolean = oled &&
        ((mix < 1f && a.oledColors != null) || (mix > 0f && b.oledColors != null))

    /** [driftSeconds] is elapsed animation time; pass zero for a still composition. */
    fun clouds(celestial: Celestial, enabled: Boolean, oled: Boolean = false, driftSeconds: Double = 0.0): List<VisibleCloud> = buildList {
        val color by lazy {
            val (r, g, b) = ColorMath.mixOklch(a.colors.last(), b.colors.last(), mix)
            cloudTint(celestial, ColorMath.toArgb(r, g, b))
        }
        clouds(celestial, enabled, oled, driftSeconds) { _, cx, cy, width, height, _, alpha, drift ->
            val halfWidth = width / 2f
            val x = (cx + drift + halfWidth).mod(1f + width) - halfWidth
            add(VisibleCloud(x, cy, width, height, alpha, color))
        }
    }

    internal fun cloudTint(celestial: Celestial, horizonColor: Int): Int {
        val highSun = ColorMath.smoothstep(celestial.clouds.fadeTo, celestial.clouds.edgeTo, sunElevation)
        val sunlight = ColorMath.mixRgb(0xFFFFF4E0.toInt(), celestial.sun.color, highSun)
        return ColorMath.mixRgb(horizonColor, sunlight, 0.6f)
    }

    /**
     * The renderer reuses the geometry and lets the painter wrap at the edge of its soft bounds.
     * [draw] gets the cloud's centre, length and height (fractions of the canvas, for this day's layout),
     * its painter seed (a bounded set: cloud index times variants plus variant), alpha and drift.
     */
    internal inline fun clouds(
        celestial: Celestial, enabled: Boolean, oled: Boolean, driftSeconds: Double,
        draw: (index: Int, x: Float, y: Float, width: Float, height: Float, seed: Int, alpha: Float, drift: Float) -> Unit,
    ) {
        if (!enabled || oled) return
        val data = celestial.clouds
        val light = ColorMath.smoothstep(data.fadeFrom, data.fadeTo, sunElevation)
        if (light <= 0f) return
        val edge = 1f - ColorMath.smoothstep(data.fadeTo, data.edgeTo, sunElevation)
        val drift = (driftSeconds * data.driftPerMinute / 60.0).toFloat()
        for (index in data.shapes.indices) {
            val shape = data.shapes[index]
            val alpha = light * if (shape.twilightOnly) shape.edgeAlpha * edge else shape.dayAlpha + (shape.edgeAlpha - shape.dayAlpha) * edge
            if (alpha <= 0f) continue
            val variation = data.variation
            val width = shape.width * variation.widthFactor(cloudSeed, index)
            draw(
                index, (shape.x + variation.dx(cloudSeed, index)),
                (shape.y + variation.dy(cloudSeed, index)).coerceIn(0.05f, 0.9f),
                width, shape.height * width / shape.width, variation.painterSeed(cloudSeed, index), alpha, drift,
            )
        }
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

    private const val NEARBY_ZONE_SECONDS = 2 * 3600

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
        return sunAnchors(palette, Solar.day(date, lat, lon, zone))
    }

    private fun sunAnchors(palette: SkyPalette, day: Solar.Day): List<Anchor> {
        val events = sunEvents(palette, day) ?: return originalAnchors(palette)
        return events.map { Anchor(it.sky, day.toCivilMinutes(it.minutes), epochMinutes = it.minutes) }
    }

    /**
     * The sun events of one date on the real timeline: [Anchor.minutes] is minutes since the Unix
     * epoch. Null when the place is invalid. Offsets from solar noon are real minutes, so a
     * daylight-saving change never bends them.
     */
    private fun sunEvents(palette: SkyPalette, day: Solar.Day): List<Anchor>? {
        if (day.latitude !in -90.0..90.0 || day.longitude !in -180.0..180.0) return null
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
            return normalise(raw)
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
        return normalise(raw)
    }

    /**
     * The selected solar day's events and those of its neighbours in one ordered list on the real
     * timeline. Looking at the neighbours means midnight is not a seam: the fade that is under way
     * at 00:00 simply carries on, even when an event appears or vanishes between two dates.
     */
    internal fun sunTimeline(palette: SkyPalette, config: ScheduleConfig, now: ZonedDateTime): List<Anchor>? {
        val selected = selectSunDay(config, now)
        val all = ArrayList<Anchor>()
        for (k in -1L..1L) {
            val day = sunDay(config, selected.copy(date = selected.date.plusDays(k)), now.toLocalDate(), now.zone)
                ?: return null
            all += sunEvents(palette, day) ?: return null
        }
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

    internal data class SunDaySelection(val date: LocalDate, val zone: ZoneId, val isDistant: Boolean)

    /** The latest standard offset in the zone rules, independent of DST and the display clock. */
    private val ZoneId.standardOffsetSeconds: Int
        get() = rules.getStandardOffset(Instant.MAX).totalSeconds

    internal fun selectSunDay(config: ScheduleConfig, now: ZonedDateTime): SunDaySelection {
        val phoneZone = now.zone
        val phoneOffset = phoneZone.standardOffsetSeconds
        val cityZone = config.cityZone
        val longitude = config.longitude?.takeIf { config.useLongitudeForSunZone && it in -180.0..180.0 }
        val longitudeHours = longitude?.div(15.0)
        val placeOffset = cityZone?.standardOffsetSeconds?.toDouble()
            ?: longitudeHours?.times(3600) ?: phoneOffset.toDouble()
        val isDistant = abs(placeOffset - phoneOffset) > NEARBY_ZONE_SECONDS
        val zone = cityZone ?: if (isDistant && longitudeHours != null) {
            ZoneOffset.ofHours(longitudeHours.roundToInt())
        } else {
            phoneZone
        }
        return SunDaySelection(now.withZoneSameInstant(zone).toLocalDate(), zone, isDistant)
    }

    internal fun sunDay(config: ScheduleConfig, selected: SunDaySelection, date: LocalDate, zone: ZoneId): Solar.Day? {
        val lat = config.latitude ?: return null
        val lon = config.longitude ?: return null
        return Solar.day(selected.date, lat, lon, selected.zone, date, zone)
    }

    internal fun anchors(
        palette: SkyPalette, config: ScheduleConfig, now: ZonedDateTime, selected: SunDaySelection? = null,
    ): List<Anchor> = anchors(palette, config) { sunDay(config, selected ?: selectSunDay(config, now), now.toLocalDate(), now.zone) }

    fun anchors(palette: SkyPalette, config: ScheduleConfig, date: LocalDate, zone: ZoneId): List<Anchor> =
        anchors(palette, config) {
            val lat = config.latitude
            val lon = config.longitude
            if (lat == null || lon == null) null
            else Solar.day(date, lat, lon, config.cityZone ?: zone, date, zone)
        }

    private inline fun anchors(
        palette: SkyPalette, config: ScheduleConfig, day: () -> Solar.Day?,
    ): List<Anchor> {
        val mode = config.mode
        if (mode is SkyMode.Fixed) return listOf(Anchor(palette.fixedSky(mode.skyId), 0.0))
        return when ((mode as SkyMode.Auto).kind) {
            ScheduleKind.ORIGINAL -> originalAnchors(palette)
            ScheduleKind.CUSTOM -> customAnchors(palette, config.customMinutes)
            ScheduleKind.SUN -> day()?.let { sunAnchors(palette, it) } ?: originalAnchors(palette)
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
            sunX = celestial.sunX, moonX = celestial.moonX, moonY = celestial.moonY,
        )
    }

    fun fixedState(celestial: Celestial, sky: Sky): SkyState = build(celestial, sky, sky, 0f)

    private val Instant.epochMinutes: Double get() = epochSecond / 60.0 + nano / 6.0e10

    private fun <T> onSunTimeline(
        anchors: List<Anchor>, instant: Instant, resolve: (Anchor, Anchor, Float) -> T,
    ): T {
        val minutes = instant.epochMinutes
        val index = anchors.indexOfLast { it.minutes <= minutes }
        val a = anchors[index.coerceAtLeast(0)]
        val b = anchors.getOrNull(index + 1) ?: a
        val mix = if (a === b) 0f else ((minutes - a.minutes) / (b.minutes - a.minutes)).toFloat()
        return resolve(a, b, mix)
    }

    internal fun dominantSunAnchor(anchors: List<Anchor>, instant: Instant): Anchor =
        onSunTimeline(anchors, instant) { a, b, mix -> if (mix < 0.5f) a else b }

    /**
     * The sky at a real [instant]. The real-sun schedule follows the sun along the real timeline
     * (daylight-saving changes and midnight are not seams); original and custom schedules are
     * civil: the clock on the wall decides, so a repeated hour shows the same sky twice.
     * An anchored preview can supply [pureSky] to keep that palette while resolving the bodies at [instant].
     */
    fun resolveAt(
        palette: SkyPalette,
        celestial: Celestial,
        config: ScheduleConfig,
        instant: Instant,
        zone: ZoneId,
        events: SkyEvents.Day? = null,
        pureSky: Sky? = null,
    ): SkyState {
        val day = events.takeIf { config.skyEvents && config.mode is SkyMode.Auto }
        var state = withRealMoon(resolveSky(palette, celestial, config, instant, zone, pureSky), celestial, config, instant, day)
        state = state.copy(cloudSeed = cloudSeed(celestial, config, instant, zone))
        if (config.mode is SkyMode.Auto) state = state.copy(horizonGlow = celestial.glow.intensity(state.sunElevation))
        return if (day == null) state else state.copy(
            meteorSeed = day.meteorSeed(instant, state.starsOpacity),
            showerSeed = day.showerSeed(instant),
        )
    }

    internal fun isShootingStarNight(
        palette: SkyPalette, celestial: Celestial, config: ScheduleConfig, instant: Instant, zone: ZoneId,
    ): Boolean = resolveSky(palette, celestial, config, instant, zone, pureSky = null).isShootingStarNight

    /**
     * The layout seed of the clouds for the local date of [instant] (never 0, which is the reference layout).
     * Where the sun is still up around local midnight (polar day, white nights) the layout would change in
     * plain view, so the date's seed does not apply there: the reference layout stays until a dark midnight.
     */
    internal fun cloudSeed(celestial: Celestial, config: ScheduleConfig, instant: Instant, zone: ZoneId): Int {
        val lat = config.latitude
        val lon = config.longitude
        val located = lat != null && lon != null && lat in -90.0..90.0 && lon in -180.0..180.0
        // The real-sun schedule lives on its city's solar day; everything else on the phone's calendar.
        val day = if (located && (config.mode as? SkyMode.Auto)?.kind == ScheduleKind.SUN) {
            selectSunDay(config, instant.atZone(zone)).let { it.date to it.zone }
        } else {
            instant.atZone(zone).toLocalDate() to zone
        }
        if (located) {
            val elevation = Solar.elevation(day.first.atStartOfDay(day.second).toInstant(), lat!!, lon!!)
            if (elevation > celestial.clouds.fadeFrom) return 0
        }
        return cloudSeedOf(day.first)
    }

    /** Stable, never 0, and the same for every surface that shows [date]. */
    internal fun cloudSeedOf(date: LocalDate): Int {
        var h = date.toEpochDay().toInt() * -0x61c88647 + 0x1234567
        h = h xor (h ushr 16)
        h *= 0x45d9f3b
        h = h xor (h ushr 16)
        return if (h == 0) 1 else h
    }

    private fun withRealMoon(
        state: SkyState,
        celestial: Celestial,
        config: ScheduleConfig,
        instant: Instant,
        events: SkyEvents.Day?,
    ): SkyState {
        val lat = config.latitude
        val lon = config.longitude
        if (config.mode is SkyMode.Auto && config.moonReal &&
            lat != null && lon != null && lat in -90.0..90.0 && lon in -180.0..180.0
        ) {
            val (position, look) = MoonPhase.positionAndLook(instant, lat, lon)
            val altitude = position.altitude.toFloat()
            val path = celestial.moonPath
            val eclipse = if (altitude > 0f) events?.eclipseDepth(instant) ?: 0f else 0f
            val actualLook = if (eclipse > 0f) look.copy(eclipse = eclipse) else look
            // The lunar-eclipse colour wins over the warm horizon tint.
            val warmth = celestial.warm.moon.weight(altitude) * (1f - eclipse.coerceIn(0f, 1f))
            val x = SkyPath.xAt(position.hourAngle, position.declination, lat, MoonPhase.HORIZON, path.arc)
            val y = path.y(altitude)
            val dayWeight = ColorMath.smoothstep(path.sunFadeTo, path.sunFadeFrom, state.sunElevation)
            val dayAlpha = celestial.dayMoon.maxAlpha * dayWeight *
                ColorMath.smoothstep(MoonPhase.HORIZON.toFloat(), celestial.dayMoon.fadeTo, altitude) *
                ColorMath.smoothstep(0f, NEW_MOON_ILLUMINATION, look.illumination)
            return state.copy(
                moonlight = celestial.moonlight.strength(look.illumination, altitude, eclipse),
                moon = actualLook,
                moonWarmth = warmth,
                moonX = x,
                moonY = y,
                moonOpacity = path.opacity(altitude, state.sunElevation),
                dayMoon = if (dayAlpha > 0f) DayMoonState(x, y, dayAlpha, actualLook) else null,
            )
        }
        return state.withMoon(MoonPhase.lookAt(instant, north = (lat ?: 0.0) >= 0.0))
    }

    private fun resolveSky(
        palette: SkyPalette, celestial: Celestial, config: ScheduleConfig, instant: Instant, zone: ZoneId, pureSky: Sky?,
    ): SkyState {
        val mode = config.mode
        if (mode is SkyMode.Fixed) return fixedState(celestial, palette.fixedSky(mode.skyId))
        val local = LocalDateTime.ofInstant(instant, zone)
        val date = local.toLocalDate()
        val minutes = local.toLocalTime().toNanoOfDay() / 6.0e10
        val pureState = pureSky?.let { fixedState(celestial, it) }
        if (mode is SkyMode.Auto && mode.kind == ScheduleKind.SUN) {
            val lat = config.latitude
            val lon = config.longitude
            if (lat != null && lon != null && lat in -90.0..90.0 && lon in -180.0..180.0) {
                val now = instant.atZone(zone)
                val state = pureState ?: run {
                    val timeline = sunTimeline(palette, config, now)
                    if (timeline != null) {
                        onSunTimeline(timeline, instant) { a, b, mix -> build(celestial, a.sky, b.sky, mix) }
                    } else {
                        stateAt(palette, celestial, originalAnchors(palette), minutes)
                    }
                }
                val angles = Solar.hourAngleAndDeclination(instant, lon)
                val realElevation = Solar.elevation(lat, angles).toFloat()
                return state.copy(
                    sunY = celestial.seasonalSunY((realElevation - Solar.HORIZON).toFloat()), // sunrise sits on the reference horizon line
                    starsOpacity = celestial.stars.strength(realElevation),
                    sunX = if (config.sunArc) SkyPath.xAt(angles.first, angles.second, lat, Solar.HORIZON, celestial.sunArc)
                    else celestial.sunX,
                    sunWarmth = celestial.warm.sun.weight(realElevation),
                )
            }
        }
        val dayAnchors = anchors(palette, config, date, zone)
        // Without a real sun the palette's elevation is the disc's height.
        val state = (pureState ?: stateAt(palette, celestial, dayAnchors, minutes))
            .let { it.copy(sunWarmth = celestial.warm.sun.weight(it.sunElevation)) }
        if (!config.sunArc) return state
        val rise = dayAnchors.first { it.sky.order == 3 }.minutes
        val set = dayAnchors.first { it.sky.order == 8 }.minutes
        // A very asymmetric custom twilight can leave the disc visible 12 hours from the midpoint.
        // Keep the wrap inside the guaranteed dark interval from Dusk Violet to Blue Hour.
        val dusk = dayAnchors.first { it.sky.order == 9 }.minutes
        val blueHour = dayAnchors.first { it.sky.order == 2 }.minutes
        val seam = ((rise + set) / 2.0 + 720.0).coerceIn(dusk, blueHour + 1440.0)
        val start = seam - 1440.0
        val wrapped = start + (minutes - start).wrapDay()
        return state.copy(sunX = SkyPath.x((wrapped - rise) / (set - rise), (config.latitude ?: 0.0) >= 0.0, celestial.sunArc))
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
}
