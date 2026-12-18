package es.skyhours.app.sky

import java.text.DateFormatSymbols
import java.util.Locale
import org.json.JSONObject

internal const val SKY_STOP_COUNT = 4
private const val INVALID_STOP_POSITIONS = "Palette stops must be four finite, strictly increasing positions"

internal fun requireSkyStopPositions(stops: FloatArray) {
    require(stops.size == SKY_STOP_COUNT && stops.indices.all { i ->
        stops[i].isFinite() && (i == 0 || stops[i] > stops[i - 1])
    }) { INVALID_STOP_POSITIONS }
}

/** One of the ten skies of the palette (sky-hours.json). Colours are 0xFFRRGGBB, top to bottom. */
class Sky(
    val id: String,
    val order: Int,
    /** Original time of the sky, in minutes after local midnight. */
    val minutes: Int,
    /** Sun elevation (degrees) this sky stands for. */
    val sunElevation: Int,
    val name: String,
    val colors: IntArray,
    val darkText: Boolean,
    val oledColors: IntArray? = null,
) {
    internal fun colors(oled: Boolean) = if (oled) oledColors ?: colors else colors

    override fun toString() = "Sky($id $name)"
}

class SkyPalette(val skies: List<Sky>, val stops: FloatArray) {
    private val byId = skies.associateBy { it.id }

    operator fun get(id: String): Sky? = byId[id]

    fun require(id: String): Sky = byId[id] ?: error("Unknown sky $id")

    internal fun fixedSky(id: String): Sky =
        byId[id] ?: byId[es.skyhours.app.data.AppSettings.DEFAULT_FIXED_SKY] ?: skies.last()

    fun byOrder(order: Int): Sky = skies.first { it.order == order }

    /** The sky whose original time is [fraction] of the way (0..1) between two skies. */
    fun fractionBetween(id: String, from: String, to: String): Double {
        val a = require(from).minutes.toDouble()
        val b = require(to).minutes.toDouble()
        return (require(id).minutes - a) / (b - a)
    }

    companion object {
        fun parse(json: String): SkyPalette {
            val root = JSONObject(json)
            val stopsJson = requireNotNull(root.optJSONArray("stops")) { INVALID_STOP_POSITIONS }
            val stops = FloatArray(stopsJson.length()) { stopsJson.optDouble(it).toFloat() / 100f }
            requireSkyStopPositions(stops)
            val arr = root.getJSONArray("skies")
            val skies = (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                val colorsJson = o.getJSONArray("colors")
                val oledJson = o.optJSONArray("oled")
                val (h, m) = o.getString("time").split(":").map { it.toInt() }
                Sky(
                    id = o.getString("id"),
                    order = o.getInt("order"),
                    minutes = h * 60 + m,
                    sunElevation = o.getInt("sun"),
                    name = o.getString("name"),
                    colors = IntArray(colorsJson.length()) { parseHex(colorsJson.getString(it)) },
                    darkText = o.getString("text") == "dark",
                    oledColors = oledJson?.let { colors ->
                        IntArray(colorsJson.length()) { parseHex(colors.getString(it)) }
                    },
                )
            }.sortedBy { it.order }
            return SkyPalette(skies, stops)
        }
    }
}

class Body(val color: Int, val halo: List<Pair<Float, Float>>)

class Arc(
    val xRise: Double,
    val xSet: Double,
    val pMin: Double,
    val pMax: Double,
    val circumpolarAmplitude: Double,
) {
    companion object {
        internal fun parse(o: JSONObject, pMin: Double, pMax: Double) = Arc(
            xRise = o.getDouble("x_rise"),
            xSet = o.getDouble("x_set"),
            pMin = pMin,
            pMax = pMax,
            circumpolarAmplitude = o.getDouble("circumpolar_amplitude"),
        )
    }
}

class MoonPath(
    val arc: Arc,
    val y0: Float,
    val perDegree: Float,
    val belowPerDegree: Float,
    val fadeFrom: Float,
    val fadeTo: Float,
    val sunFadeFrom: Float,
    val sunFadeTo: Float,
) {
    fun y(altitude: Float): Float {
        // The disc is already invisible at fadeFrom. Keep it just outside the picture below that.
        val elevation = altitude.coerceAtLeast(fadeFrom)
        val slope = if (elevation >= 0f) perDegree else belowPerDegree
        return y0 - slope * elevation
    }

    fun opacity(altitude: Float, sunElevation: Float): Float =
        ColorMath.smoothstep(fadeFrom, fadeTo, altitude) *
            (1f - ColorMath.smoothstep(sunFadeTo, sunFadeFrom, sunElevation))
}

/** Cloud ellipses, in fractions of canvas width and height. */
data class CloudShape(val x: Float, val y: Float, val width: Float, val height: Float, val dayAlpha: Float, val edgeAlpha: Float, val twilightOnly: Boolean)

class Clouds(val shapes: List<CloudShape>, val driftPerMinute: Float, val fps: Int, val fadeFrom: Float, val fadeTo: Float, val edgeTo: Float, val variation: CloudVariation = CloudVariation.parse(null)) {
    companion object {
        fun parse(o: JSONObject?): Clouds {
            val data = o ?: JSONObject(DEFAULT_CLOUDS)
            val list = data.getJSONArray("shapes")
            return Clouds((0 until list.length()).map { i ->
                val s = list.getJSONObject(i)
                CloudShape(s.getDouble("x").toFloat(), s.getDouble("y").toFloat(), s.getDouble("width").toFloat(), s.getDouble("height").toFloat(), s.getDouble("day_alpha").toFloat(), s.getDouble("edge_alpha").toFloat(), s.optBoolean("twilight_only", false))
            }, data.getDouble("drift_per_minute").toFloat(), data.getInt("fps"), data.getDouble("fade_from").toFloat(), data.getDouble("fade_to").toFloat(), data.getDouble("edge_to").toFloat(), CloudVariation.parse(data.optJSONObject("variation")))
        }
        private const val DEFAULT_CLOUDS = """{"drift_per_minute":0.04,"fps":4,"fade_from":-6,"fade_to":0,"edge_to":30,"shapes":[{"x":0.25,"y":0.32,"width":0.42,"height":0.055,"day_alpha":0.10,"edge_alpha":0.18},{"x":0.72,"y":0.53,"width":0.36,"height":0.045,"day_alpha":0.13,"edge_alpha":0.22},{"x":0.48,"y":0.7,"width":0.48,"height":0.05,"day_alpha":0,"edge_alpha":0.20,"twilight_only":true}]}"""
    }
}

class DayMoon(val maxAlpha: Float, val fadeTo: Float) {
    companion object {
        fun parse(o: JSONObject?) = DayMoon(o?.optDouble("max_alpha", 0.18)?.toFloat() ?: 0.18f, o?.optDouble("fade_to", 3.0)?.toFloat() ?: 3f)
    }
}

/**
 * Real-sun height. In the first stretch above the horizon the disc climbs [perDegree] of the height per
 * degree (the golden-hour look); higher up the climb is squeezed (a p-norm soft minimum) so the disc
 * approaches [top] but never leaves the picture, not even at the zenith of the tropics.
 */
class SeasonalSun(val perDegree: Float, val top: Float, val sharpness: Float) {
    /** Climb above the horizon line [y0], as a fraction of the height, for an elevation above 0. */
    fun lift(elevation: Float, y0: Float): Float {
        val cap = y0 - top
        val linear = perDegree * elevation
        if (linear <= 0f) return 0f
        val norm = Math.pow(
            (Math.pow(linear.toDouble(), sharpness.toDouble()) + Math.pow(cap.toDouble(), sharpness.toDouble())),
            1.0 / sharpness,
        ).toFloat()
        return linear * cap / norm
    }

    companion object {
        fun parse(o: JSONObject?) = SeasonalSun(
            o?.optDouble("per_degree", 0.0150)?.toFloat() ?: 0.0150f,
            o?.optDouble("top", 0.066)?.toFloat() ?: 0.066f,
            o?.optDouble("sharpness", 6.0)?.toFloat() ?: 6f,
        )
    }
}

/**
 * Moonlight washes out the faint stars. [maxDim] is the share a faint star loses at full moonlight
 * right next to the moon; far away it loses [farShare] of that. Stars with a base opacity of [brightFrom]
 * or less are faint, and at [brightTo] or more they are untouched.
 */
class Moonlight(
    val maxDim: Float,
    val brightFrom: Float,
    val brightTo: Float,
    val farShare: Float,
    /** Distances (in canvas widths) where the dimming starts to ease and where it reaches the far share. */
    val nearRadius: Float,
    val farRadius: Float,
    /** Moon illumination below which it adds no light, and where it counts in full. */
    val illuminationFrom: Float,
    val illuminationTo: Float,
    /** Altitude (degrees) where the moon's light is complete. */
    val altitudeFull: Float,
) {
    /** 0 (no moonlight) to 1, from the lit fraction, the altitude and an eclipse. */
    fun strength(illumination: Float, altitude: Float, eclipse: Float): Float =
        ColorMath.smoothstep(illuminationFrom, illuminationTo, illumination) *
            ColorMath.smoothstep(0f, altitudeFull, altitude) * (1f - eclipse.coerceIn(0f, 1f))

    /** What is left of a star of base opacity [starAlpha], [distance] canvas widths from the moon. */
    fun survival(moonlight: Float, starAlpha: Float, distance: Float): Float {
        if (moonlight <= 0f) return 1f
        val faint = 1f - ColorMath.smoothstep(brightFrom, brightTo, starAlpha)
        val near = 1f - ColorMath.smoothstep(nearRadius, farRadius, distance)
        return 1f - moonlight * maxDim * faint * (farShare + (1f - farShare) * near)
    }

    companion object {
        fun parse(o: JSONObject?) = Moonlight(
            maxDim = o?.optDouble("max_dim", 0.7)?.toFloat() ?: 0.7f,
            brightFrom = o?.optDouble("bright_from", 0.72)?.toFloat() ?: 0.72f,
            brightTo = o?.optDouble("bright_to", 0.92)?.toFloat() ?: 0.92f,
            farShare = o?.optDouble("far_share", 0.55)?.toFloat() ?: 0.55f,
            nearRadius = o?.optDouble("near_radius", 0.12)?.toFloat() ?: 0.12f,
            farRadius = o?.optDouble("far_radius", 0.65)?.toFloat() ?: 0.65f,
            illuminationFrom = o?.optDouble("illumination_from", 0.08)?.toFloat() ?: 0.08f,
            illuminationTo = o?.optDouble("illumination_to", 0.85)?.toFloat() ?: 0.85f,
            altitudeFull = o?.optDouble("altitude_full", 12.0)?.toFloat() ?: 12f,
        )
    }
}

/**
 * A soft warm glow at the horizon, centred under the sun, while it is in twilight: it grows in from
 * [inFrom] to [inTo] degrees of (palette) sun elevation and is gone again between [outFrom] and [outTo].
 * Size is in canvas widths (radius) and heights (vertical radius); [centerY] is a fraction of the height.
 */
class HorizonGlow(
    val color: Int,
    val maxAlpha: Float,
    val inFrom: Float,
    val inTo: Float,
    val outFrom: Float,
    val outTo: Float,
    val centerY: Float,
    val radiusW: Float,
    val radiusH: Float,
) {
    fun intensity(sunElevation: Float): Float =
        ColorMath.smoothstep(inFrom, inTo, sunElevation) * (1f - ColorMath.smoothstep(outFrom, outTo, sunElevation))

    companion object {
        fun parse(o: JSONObject?) = HorizonGlow(
            color = parseHex(o?.optString("color", "#FFA66B") ?: "#FFA66B"),
            maxAlpha = o?.optDouble("max_alpha", 0.2)?.toFloat() ?: 0.2f,
            inFrom = o?.optDouble("in_from", -10.0)?.toFloat() ?: -10f,
            inTo = o?.optDouble("in_to", -3.0)?.toFloat() ?: -3f,
            outFrom = o?.optDouble("out_from", 3.0)?.toFloat() ?: 3f,
            outTo = o?.optDouble("out_to", 14.0)?.toFloat() ?: 14f,
            centerY = o?.optDouble("center_y", 0.95)?.toFloat() ?: 0.95f,
            radiusW = o?.optDouble("radius_w", 0.8)?.toFloat() ?: 0.8f,
            radiusH = o?.optDouble("radius_h", 0.24)?.toFloat() ?: 0.24f,
        )
    }
}

/**
 * How one body warms near the horizon: its colour leans towards [color] by up to [strength] (a mix 0..1) while it is lower
 * than [fullBelow] degrees, and is back to its own colour from [noneAbove] degrees up.
 */
class WarmBody(val color: Int, val strength: Float, val fullBelow: Float, val noneAbove: Float) {
    /** The mix towards [color] at an [altitude] in degrees: [strength] at the horizon, 0 high up. */
    fun weight(altitude: Float): Float {
        if (!altitude.isFinite()) return 0f
        return (strength * (1f - ColorMath.smoothstep(fullBelow, noneAbove, altitude))).coerceIn(0f, 1f)
    }

    companion object {
        internal fun parse(o: JSONObject?, color: String, strength: Double, fullBelow: Double, noneAbove: Double) = WarmBody(
            color = parseHex(o?.optString("color", color) ?: color),
            strength = o?.optDouble("strength", strength)?.toFloat() ?: strength.toFloat(),
            fullBelow = o?.optDouble("full_below", fullBelow)?.toFloat() ?: fullBelow.toFloat(),
            noneAbove = o?.optDouble("none_above", noneAbove)?.toFloat() ?: noneAbove.toFloat(),
        )
    }
}

/**
 * Low sun and moon turn warm: a soft amber for the sun, a pale gold for the moon, fading out as they rise. Automatic
 * schedules only (see SkyState.sunWarmth); the lunar-eclipse colour takes precedence over the moon's.
 */
class WarmHorizon(val sun: WarmBody, val moon: WarmBody) {
    companion object {
        fun parse(o: JSONObject?) = WarmHorizon(
            sun = WarmBody.parse(o?.optJSONObject("sun"), "#FFD450", 0.60, 0.0, 7.0),
            moon = WarmBody.parse(o?.optJSONObject("moon"), "#FFD79A", 0.5, 1.0, 12.0),
        )
    }
}

/**
 * Cloud layout that changes with the date. [variants] distinct shapes per cloud keep the painter's cache
 * and memory flat; each day picks one of them and shifts the position and length within the given spans
 * (fractions of the canvas). Seed 0 is the layout of celestial.json, untouched.
 */
class CloudVariation(
    val variants: Int,
    val shiftX: Float,
    val shiftY: Float,
    val widthScale: Float,
) {
    private fun hash(seed: Int, index: Int, salt: Int): Int {
        var h = seed * -0x61c88647 + index * 0x2545F491 + salt * 0x27d4eb2f
        h = h xor (h ushr 15)
        h *= -0x7a143595
        h = h xor (h ushr 13)
        h *= -0x3d4d51cb
        return h xor (h ushr 16)
    }

    /** Uniform in -1..1, fixed by (seed, cloud, salt). */
    private fun unit(seed: Int, index: Int, salt: Int): Float = (hash(seed, index, salt) ushr 8) / 8388608f - 1f

    fun active(seed: Int) = seed != 0

    /** Which of the [variants] shapes cloud [index] takes (the painter's seed is variants * (index + 1) + variant; the reference layout keeps seed = index). */
    fun variant(seed: Int, index: Int): Int = if (seed == 0) 0 else (hash(seed, index, 0) ushr 1) % variants

    fun painterSeed(seed: Int, index: Int): Int = if (seed == 0) index else variants * (index + 1) + variant(seed, index)

    fun dx(seed: Int, index: Int) = if (seed == 0) 0f else unit(seed, index, 1) * shiftX
    fun dy(seed: Int, index: Int) = if (seed == 0) 0f else unit(seed, index, 2) * shiftY
    fun widthFactor(seed: Int, index: Int) = if (seed == 0) 1f else 1f + unit(seed, index, 3) * widthScale

    companion object {
        fun parse(o: JSONObject?) = CloudVariation(
            variants = o?.optInt("variants", 6)?.coerceAtLeast(1) ?: 6,
            shiftX = o?.optDouble("shift_x", 0.14)?.toFloat() ?: 0.14f,
            shiftY = o?.optDouble("shift_y", 0.035)?.toFloat() ?: 0.035f,
            widthScale = o?.optDouble("width_scale", 0.18)?.toFloat() ?: 0.18f,
        )
    }
}

/** Sun and moon description (celestial.json). Positions are fractions of the canvas. */
class Celestial(
    /** Disc radius as a fraction of the canvas width. */
    val radiusW: Float,
    val edgeSigma: Float,
    val sun: Body,
    val moon: Body,
    val sunX: Float,
    val sunY0: Float,
    val sunPerDegree: Float,
    /** Slope below the horizon: steeper, so the disc crosses the bottom edge while it is still lit. */
    val sunBelowPerDegree: Float,
    val sunFadeFrom: Float,
    val sunFadeTo: Float,
    val sunArc: Arc,
    val moonSkyId: String,
    val moonX: Float,
    val moonY: Float,
    val moonPath: MoonPath,
    /** Lit fraction of the moon in still images and PNGs (a waxing crescent). */
    val moonStaticIllumination: Float,
    /** Alpha of the unlit part of the disc at new moon (earthshine); it fades out with the lit fraction. */
    val earthshineAlpha: Float,
    val stars: Stars,
    val live: LiveSky,
    val clouds: Clouds = Clouds.parse(null),
    val dayMoon: DayMoon = DayMoon.parse(null),
    val seasonalSun: SeasonalSun = SeasonalSun.parse(null),
    val moonlight: Moonlight = Moonlight.parse(null),
    val glow: HorizonGlow = HorizonGlow.parse(null),
    val warm: WarmHorizon = WarmHorizon.parse(null),
) {
    /** Vertical position (fraction of height) of the sun at [elevation] degrees. */
    fun sunY(elevation: Float): Float =
        sunY0 - (if (elevation >= 0f) sunPerDegree else sunBelowPerDegree) * elevation

    /** Vertical position of the sun at its real [elevation]: higher in summer, lower in winter (see [SeasonalSun]). */
    fun seasonalSunY(elevation: Float): Float =
        if (elevation <= 0f) sunY(elevation) else sunY0 - seasonalSun.lift(elevation, sunY0)

    companion object {
        fun parse(json: String): Celestial {
            val root = JSONObject(json)
            val bodies = root.getJSONObject("bodies")
            fun body(name: String): Body {
                val o = bodies.getJSONObject(name)
                val halo = o.getJSONArray("halo")
                return Body(
                    parseHex(o.getString("color")),
                    (0 until halo.length()).map {
                        val p = halo.getJSONArray(it)
                        p.getDouble(0).toFloat() to p.getDouble(1).toFloat()
                    },
                )
            }
            val path = root.getJSONObject("sun_path")
            val arc = path.getJSONObject("arc")
            val sunArc = Arc.parse(arc, arc.getDouble("p_min"), arc.getDouble("p_max"))
            val moonPath = root.getJSONObject("moon_path")
            val skies = root.getJSONObject("skies")
            val moonId = skies.keys().asSequence().first { skies.getJSONObject(it).getString("body") == "moon" }
            val moon = skies.getJSONObject(moonId)
            return Celestial(
                radiusW = root.getDouble("radius_w").toFloat(),
                edgeSigma = root.getDouble("edge_sigma").toFloat(),
                sun = body("sun"),
                moon = body("moon"),
                sunX = path.getDouble("x").toFloat(),
                sunY0 = path.getDouble("y0").toFloat(),
                sunPerDegree = path.getDouble("per_degree").toFloat(),
                sunBelowPerDegree = path.getDouble("below_per_degree").toFloat(),
                sunFadeFrom = path.getDouble("fade_from").toFloat(),
                sunFadeTo = path.getDouble("fade_to").toFloat(),
                sunArc = sunArc,
                moonSkyId = moonId,
                moonX = moon.getDouble("x").toFloat(),
                moonY = moon.getDouble("y").toFloat(),
                moonPath = MoonPath(
                    arc = Arc.parse(moonPath, sunArc.pMin, sunArc.pMax),
                    y0 = moonPath.getDouble("y0").toFloat(),
                    perDegree = moonPath.getDouble("per_degree").toFloat(),
                    belowPerDegree = moonPath.getDouble("below_per_degree").toFloat(),
                    fadeFrom = moonPath.getDouble("fade_from").toFloat(),
                    fadeTo = moonPath.getDouble("fade_to").toFloat(),
                    sunFadeFrom = moonPath.getDouble("sun_fade_from").toFloat(),
                    sunFadeTo = moonPath.getDouble("sun_fade_to").toFloat(),
                ),
                moonStaticIllumination = root.getJSONObject("moon_phase").getDouble("static_illumination").toFloat(),
                earthshineAlpha = root.getJSONObject("moon_phase").getDouble("earthshine_alpha").toFloat(),
                stars = Stars.parse(root.getJSONObject("stars")),
                live = LiveSky.parse(root.getJSONObject("live")),
                clouds = Clouds.parse(root.optJSONObject("clouds")),
                dayMoon = DayMoon.parse(root.optJSONObject("day_moon")),
                seasonalSun = SeasonalSun.parse(path.optJSONObject("seasonal")),
                moonlight = Moonlight.parse(root.optJSONObject("moonlight")),
                glow = HorizonGlow.parse(root.optJSONObject("horizon_glow")),
                warm = WarmHorizon.parse(root.optJSONObject("warm_horizon")),
            )
        }
    }
}

/**
 * The fixed star field of celestial.json: positions (fractions of width/height), radii (fraction
 * of the width) and base opacities, in parallel arrays, plus the rules that fade and dim them.
 */
class Stars(
    val x: FloatArray,
    val y: FloatArray,
    val radiusW: FloatArray,
    val alpha: FloatArray,
    /** Sun elevation where the stars start to show (going down) and where they are complete. */
    val fadeFrom: Float,
    val fadeTo: Float,
    /** Relative luminance of the sky colour above which a star starts to be dimmed, and where it is gone. */
    val dimFrom: Float,
    val dimTo: Float,
    val minRadiusPx: Float,
    val color: Int,
) {
    val size: Int get() = x.size

    /** 0 by day, 1 at night, along the sun's elevation. */
    fun strength(elevation: Float): Float = 1f - ColorMath.smoothstep(fadeTo, fadeFrom, elevation)

    /** How much of a star survives in front of a sky of relative luminance [luminance]. */
    fun survival(luminance: Float): Float = 1f - ColorMath.smoothstep(dimFrom, dimTo, luminance)

    companion object {
        fun parse(o: JSONObject): Stars {
            val list = o.getJSONArray("list")
            val n = list.length()
            val x = FloatArray(n)
            val y = FloatArray(n)
            val r = FloatArray(n)
            val a = FloatArray(n)
            for (i in 0 until n) {
                val row = list.getJSONArray(i)
                x[i] = row.getDouble(0).toFloat()
                y[i] = row.getDouble(1).toFloat()
                r[i] = row.getDouble(2).toFloat()
                a[i] = row.getDouble(3).toFloat()
            }
            return Stars(
                x, y, r, a,
                fadeFrom = o.getDouble("fade_from").toFloat(),
                fadeTo = o.getDouble("fade_to").toFloat(),
                dimFrom = o.getDouble("dim_from").toFloat(),
                dimTo = o.getDouble("dim_to").toFloat(),
                minRadiusPx = o.getDouble("min_radius_px").toFloat(),
                color = parseHex(o.getString("color")),
            )
        }
    }
}

fun parseHex(hex: String): Int = (0xFF000000L or hex.trimStart('#').toLong(16)).toInt()

internal fun formatMinutes(minutes: Int, is24Hour: Boolean = true, locale: Locale = Locale.getDefault()): String {
    val m = minutes.mod(1440)
    if (is24Hour) return String.format(Locale.ROOT, "%02d:%02d", m / 60, m % 60)
    val hour = m / 60
    val marker = DateFormatSymbols.getInstance(locale).amPmStrings[hour / 12]
    return String.format(Locale.ROOT, "%d:%02d", (hour + 11) % 12 + 1, m % 60) + " " + marker
}
