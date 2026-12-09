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

class Clouds(val shapes: List<CloudShape>, val driftPerMinute: Float, val fps: Int, val fadeFrom: Float, val fadeTo: Float, val edgeTo: Float) {
    companion object {
        fun parse(o: JSONObject?): Clouds {
            val data = o ?: JSONObject(DEFAULT_CLOUDS)
            val list = data.getJSONArray("shapes")
            return Clouds((0 until list.length()).map { i ->
                val s = list.getJSONObject(i)
                CloudShape(s.getDouble("x").toFloat(), s.getDouble("y").toFloat(), s.getDouble("width").toFloat(), s.getDouble("height").toFloat(), s.getDouble("day_alpha").toFloat(), s.getDouble("edge_alpha").toFloat(), s.optBoolean("twilight_only", false))
            }, data.getDouble("drift_per_minute").toFloat(), data.getInt("fps"), data.getDouble("fade_from").toFloat(), data.getDouble("fade_to").toFloat(), data.getDouble("edge_to").toFloat())
        }
        private const val DEFAULT_CLOUDS = """{"drift_per_minute":0.04,"fps":4,"fade_from":-6,"fade_to":0,"edge_to":30,"shapes":[{"x":0.25,"y":0.32,"width":0.42,"height":0.055,"day_alpha":0.10,"edge_alpha":0.18},{"x":0.72,"y":0.53,"width":0.36,"height":0.045,"day_alpha":0.13,"edge_alpha":0.22},{"x":0.48,"y":0.7,"width":0.48,"height":0.05,"day_alpha":0,"edge_alpha":0.20,"twilight_only":true}]}"""
    }
}

class DayMoon(val maxAlpha: Float, val fadeTo: Float) {
    companion object {
        fun parse(o: JSONObject?) = DayMoon(o?.optDouble("max_alpha", 0.18)?.toFloat() ?: 0.18f, o?.optDouble("fade_to", 3.0)?.toFloat() ?: 3f)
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
) {
    /** Vertical position (fraction of height) of the sun at [elevation] degrees. */
    fun sunY(elevation: Float): Float =
        sunY0 - (if (elevation >= 0f) sunPerDegree else sunBelowPerDegree) * elevation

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
