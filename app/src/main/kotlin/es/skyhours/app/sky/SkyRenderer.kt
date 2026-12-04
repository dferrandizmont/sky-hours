package es.skyhours.app.sky

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.BlendMode
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ComposeShader
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import java.util.Random
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt

internal const val MIN_LAYER_OPACITY = 0.002f

class RenderOptions(
    val sunMoon: Boolean = true,
    val grain: Boolean = true,
    /** The night star field. */
    val stars: Boolean = true,
    /** Grain sigma in 8-bit levels (same default as tools/wallpapers). */
    val grainSigma: Float = 1.2f,
)

/**
 * Draws a [SkyState] on any [Canvas]: the live wallpaper engine, the Compose previews and the
 * static-image export all share it, so they look the same as the PNGs of tools/wallpapers.
 *
 * Gradient and grain are one shader (the grain is summed to the float gradient before the 8-bit
 * write), so the grain also dithers the gradient and avoids banding.
 *
 * Everything that does not depend on the frame is built once: the gradient positions, the
 * sun/moon colour tables, the grain shader and the colour strips of the skies already drawn.
 * [draw] may be called from several threads at once (engine, previews, image export): the caches
 * are immutable once published and the paints are per call.
 *
 * @param stops positions (0..1) of the four colour stops, from the palette.
 */
class SkyRenderer(private val celestial: Celestial, stops: FloatArray = DEFAULT_STOPS) {
    private val stopPositions = stops.copyOf()
    private val sunProfile = bodyProfile(celestial.sun, celestial)
    private val moonHaloProfile = bodyProfile(celestial.moon, celestial, haloOnly = true)
    private val samplePositions = FloatArray(SAMPLES) { it / (SAMPLES - 1f) }

    /** Colour strips (64 float colours) of recent skies: fixed skies and idle frames reuse them. */
    private val strips = object : LinkedHashMap<StripKey, LongArray>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<StripKey, LongArray>) = size > MAX_STRIPS
    }

    @Volatile
    private var noiseCache: Pair<Float, Shader>? = null

    init {
        require(stopPositions.size == STOPS) { "the palette needs $STOPS stops" }
    }

    /** Builds the grain tile now. Call it off the main thread (the first frame then does not pay for it). */
    fun warmUp() {
        GrainTile.bitmap
    }

    fun draw(canvas: Canvas, width: Float, height: Float, state: SkyState, options: RenderOptions = RenderOptions()) {
        drawSky(canvas, width, height, state, options)
        if (options.stars && state.starsOpacity > MIN_LAYER_OPACITY) drawStars(canvas, width, height, state)
        if (!options.sunMoon) return
        if (state.sunOpacity > MIN_LAYER_OPACITY) {
            val y = celestial.sunY(state.sunElevation)
            drawBody(canvas, width, height, celestial.sunX, y, sunProfile, state.sunOpacity)
        }
        if (state.moonOpacity > MIN_LAYER_OPACITY) {
            drawMoon(canvas, width, height, state.moon, state.moonOpacity)
        }
    }

    /**
     * [from] melting into [to]: [to] drawn over [from] with [progress] as its opacity. The unlock
     * fade uses it (~60 times a second for one second); at 0 and 1 it is just one sky.
     */
    fun drawCrossfade(canvas: Canvas, width: Float, height: Float, from: SkyState, to: SkyState, progress: Float, options: RenderOptions = RenderOptions()) {
        drawCrossfade(canvas, width, height, progress,
            from = { draw(canvas, width, height, from, options) },
            to = { draw(canvas, width, height, to, options) },
        )
    }

    internal fun drawCrossfade(canvas: Canvas, width: Float, height: Float, progress: Float, from: () -> Unit, to: () -> Unit) {
        val t = progress.coerceIn(0f, 1f)
        if (t <= 0f) return from()
        if (t >= 1f) return to()
        from()
        val layer = canvas.saveLayerAlpha(0f, 0f, width, height, (t * 255f + 0.5f).toInt())
        try {
            to()
        } finally {
            canvas.restoreToCount(layer)
        }
    }

    private data class StripKey(val a: String, val b: String, val mix: Float, val shift: Float)

    private fun strip(state: SkyState, shift: Float): LongArray {
        val key = StripKey(state.a.id, state.b.id, state.mix, shift)
        synchronized(strips) { strips[key]?.let { return it } }
        val built = buildStrip(state.stops(), shift)
        synchronized(strips) { strips[key] = built }
        return built
    }

    private fun buildStrip(stops: FloatArray, shift: Float): LongArray {
        val lin = Array(STOPS) { ColorMath.srgbToLinear3(stops, it) }
        val colors = LongArray(SAMPLES)
        for (i in 0 until SAMPLES) {
            val t = samplePositions[i]
            var seg = 0
            while (seg < STOPS - 2 && t > stopPositions[seg + 1]) seg++
            val f = ((t - stopPositions[seg]) / (stopPositions[seg + 1] - stopPositions[seg])).coerceIn(0f, 1f)
            val r = ColorMath.linearToSrgb(lin[seg][0] + (lin[seg + 1][0] - lin[seg][0]) * f) - shift
            val g = ColorMath.linearToSrgb(lin[seg][1] + (lin[seg + 1][1] - lin[seg][1]) * f) - shift
            val b = ColorMath.linearToSrgb(lin[seg][2] + (lin[seg + 1][2] - lin[seg][2]) * f) - shift
            colors[i] = Color.pack(r.coerceIn(0f, 1f), g.coerceIn(0f, 1f), b.coerceIn(0f, 1f))
        }
        return colors
    }

    /** tile * amp, the signed-noise part of the shader; it only depends on the amplitude. */
    private fun noiseShader(amp: Float): Shader {
        noiseCache?.let { if (it.first == amp) return it.second }
        val tile = BitmapShader(GrainTile.bitmap, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
        val scale = Color.pack(amp, amp, amp)
        val scaler = LinearGradient(0f, 0f, 1f, 1f, scale, scale, Shader.TileMode.CLAMP)
        val noise = ComposeShader(tile, scaler, BlendMode.MODULATE)
        noiseCache = amp to noise
        return noise
    }

    private fun drawSky(canvas: Canvas, w: Float, h: Float, state: SkyState, options: RenderOptions) {
        // Grain: signed noise = A * tile - A / 2, with tile uniform-ish in 0..1; A = 8 sigma / 255.
        val amp = if (options.grain) 8f * options.grainSigma / 255f else 0f
        val shift = if (amp > 0f) amp / 2f + 0.2f / 255f else 0f // + measured 8-bit rounding bias
        val gradient = LinearGradient(0f, 0f, 0f, h, strip(state, shift), samplePositions, Shader.TileMode.CLAMP)
        // Paints are per call: the engine, the previews and the image export may draw at the same time.
        val skyPaint = Paint()
        skyPaint.shader = if (amp > 0f) ComposeShader(gradient, noiseShader(amp), BlendMode.PLUS) else gradient
        canvas.drawRect(0f, 0f, w, h, skyPaint)
    }

    /**
     * The fixed stars (table in celestial.json, no work per frame beyond one loop): each one is
     * faded by the night strength and by the brightness of the sky behind it, so none shines on a
     * bright horizon. Drawn before the sun and moon, which cover them.
     */
    private fun drawStars(canvas: Canvas, w: Float, h: Float, state: SkyState) {
        val st = celestial.stars
        val strip = strip(state, 0f)
        val lum = FloatArray(SAMPLES) { i ->
            0.2126f * ColorMath.srgbToLinear(Color.red(strip[i])) +
                0.7152f * ColorMath.srgbToLinear(Color.green(strip[i])) +
                0.0722f * ColorMath.srgbToLinear(Color.blue(strip[i]))
        }
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val red = ColorMath.red(st.color)
        val green = ColorMath.green(st.color)
        val blue = ColorMath.blue(st.color)
        for (i in 0 until st.size) {
            val f = st.y[i] * (SAMPLES - 1)
            val k = f.toInt().coerceIn(0, SAMPLES - 2)
            val l = lum[k] + (lum[k + 1] - lum[k]) * (f - k)
            val a = st.alpha[i] * state.starsOpacity * st.survival(l)
            if (a < 0.004f) continue
            paint.color = Color.argb((a * 255f + 0.5f).toInt(), (red * 255f + 0.5f).toInt(), (green * 255f + 0.5f).toInt(), (blue * 255f + 0.5f).toInt())
            canvas.drawCircle(st.x[i] * w, st.y[i] * h, maxOf(st.radiusW[i] * w, st.minRadiusPx), paint)
        }
    }

    private fun drawBody(canvas: Canvas, w: Float, h: Float, x: Float, y: Float, profile: BodyProfile, opacity: Float) {
        val radius = celestial.radiusW * w
        val cx = x * w
        val cy = y * h
        val reach = radius * REACH
        if (cy + reach < 0f || cy - reach > h) return
        val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        bodyPaint.shader = RadialGradient(cx, cy, reach, profile.colors, profile.positions, Shader.TileMode.CLAMP)
        bodyPaint.alpha = (opacity.coerceIn(0f, 1f) * 255f + 0.5f).toInt()
        canvas.drawRect(cx - reach, cy - reach, cx + reach, cy + reach, bodyPaint)
    }

    /**
     * The moon with its phase, three layers over the sky (the same recipe as tools/wallpapers):
     * the halo scaled by the lit fraction, the whole disc as faint earthshine (fading out as the
     * lit part grows), and the lit part of the disc cut by the terminator, its edge softened like
     * the sun's. A new moon is just the faint disc, without halo.
     */
    private fun drawMoon(canvas: Canvas, w: Float, h: Float, look: MoonLook, opacity: Float) {
        val radius = celestial.radiusW * w
        val cx = celestial.moonX * w
        val cy = celestial.moonY * h
        val reach = radius * REACH
        if (cy + reach < 0f || cy - reach > h) return
        val k = look.illumination.coerceIn(0f, 1f)
        val op = opacity.coerceIn(0f, 1f)
        val moonColor = celestial.moon.color

        if (k >= NEW_MOON_ILLUMINATION) {
            val halo = Paint(Paint.ANTI_ALIAS_FLAG)
            halo.shader = RadialGradient(cx, cy, reach, moonHaloProfile.colors, moonHaloProfile.positions, Shader.TileMode.CLAMP)
            halo.alpha = (op * k * 255f + 0.5f).toInt()
            canvas.drawRect(cx - reach, cy - reach, cx + reach, cy + reach, halo)
        }

        // Soft edge: the Gaussian blur of the shape, sigma = edge_sigma disc radii (Skia: sigma = 0.57735 r + 0.5).
        val sigmaPx = celestial.edgeSigma * radius
        val blur = BlurMaskFilter(maxOf((sigmaPx - 0.5f) / 0.57735f, 0.01f), BlurMaskFilter.Blur.NORMAL)

        val earthAlpha = celestial.earthshineAlpha * (1f - k) * op
        if (earthAlpha > 0.001f) {
            val earth = Paint(Paint.ANTI_ALIAS_FLAG)
            earth.color = moonColor
            earth.alpha = (earthAlpha * 255f + 0.5f).toInt()
            earth.maskFilter = blur
            canvas.drawCircle(cx, cy, radius, earth)
        }

        if (k >= NEW_MOON_ILLUMINATION) {
            val lit = Paint(Paint.ANTI_ALIAS_FLAG)
            lit.color = moonColor
            lit.alpha = (op * 255f + 0.5f).toInt()
            lit.maskFilter = blur
            canvas.drawPath(litPath(cx, cy, radius, k, look.litRight), lit)
        }
    }

    /**
     * The lit part: the half disc on the lit side plus (gibbous) or minus (crescent) the half
     * ellipse of the terminator, whose semi-axis along x is R * (1 - 2k) (negative: bulging to the dark side).
     */
    private fun litPath(cx: Float, cy: Float, r: Float, k: Float, litRight: Boolean): Path {
        val side = if (litRight) 1f else -1f
        val tx = r * (1f - 2f * k)
        val path = Path()
        val n = TERMINATOR_STEPS
        for (i in 0..n) {
            val theta = Math.PI * i / n
            val x = cx + side * r * sin(theta).toFloat()
            val y = cy - r * cos(theta).toFloat()
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        for (i in n downTo 0) {
            val theta = Math.PI * i / n
            path.lineTo(cx + side * tx * sin(theta).toFloat(), cy - r * cos(theta).toFloat())
        }
        path.close()
        return path
    }

    /** Colour table of disc + halo along the distance in disc radii (sampled, finer near the edge). */
    private class BodyProfile(val positions: FloatArray, val colors: LongArray)

    private companion object {
        const val SAMPLES = 64
        const val STOPS = 4
        const val REACH = 14f
        const val MAX_STRIPS = 32
        const val TERMINATOR_STEPS = 96
        val DEFAULT_STOPS = floatArrayOf(0f, 0.33f, 0.67f, 1f)

        fun bodyProfile(body: Body, celestial: Celestial, haloOnly: Boolean = false): BodyProfile {
            val radii = ArrayList<Float>()
            var r = 0f
            while (r < 1.5f) { radii += r; r += if (r in 0.7f..1.3f) 0.01f else 0.05f }
            while (r < REACH) { radii += r; r += 0.2f }
            radii += REACH
            val red = ColorMath.red(body.color)
            val green = ColorMath.green(body.color)
            val blue = ColorMath.blue(body.color)
            val colors = LongArray(radii.size) { i ->
                val d = radii[i]
                val z = (d - 1f) / (celestial.edgeSigma * sqrt(2f))
                val disc = 0.5f * (1f - erf(z))
                var halo = 0f
                for ((a, s) in body.halo) halo += a * exp(-(d * d) / (2f * s * s))
                val alpha = if (haloOnly) halo.coerceIn(0f, 1f) else (disc + (1f - disc) * halo.coerceIn(0f, 1f)).coerceIn(0f, 1f)
                Color.pack(red, green, blue, alpha)
            }
            return BodyProfile(FloatArray(radii.size) { radii[it] / REACH }, colors)
        }

        /** Abramowitz-Stegun 7.1.26. */
        fun erf(x: Float): Float {
            val s = if (x < 0f) -1f else 1f
            val ax = abs(x)
            val t = 1f / (1f + 0.3275911f * ax)
            val y = 1f - (((((1.061405429f * t - 1.453152027f) * t) + 1.421413741f) * t - 0.284496736f) * t + 0.254829592f) * t * exp(-ax * ax)
            return s * y
        }
    }
}

private fun ColorMath.srgbToLinear3(stops: FloatArray, i: Int) =
    floatArrayOf(srgbToLinear(stops[i * 3]), srgbToLinear(stops[i * 3 + 1]), srgbToLinear(stops[i * 3 + 2]))

/** 256 x 256 gaussian noise (sigma = 1/8 of the range, clipped at +-4 sigma), fixed seed. */
internal object GrainTile {
    private const val SIZE = 256

    val bitmap: Bitmap by lazy {
        val rnd = Random(20261204L)
        val px = IntArray(SIZE * SIZE) {
            val g = rnd.nextGaussian().coerceIn(-4.0, 4.0)
            val v = ((0.5 + g / 8.0) * 255.0 + 0.5).toInt().coerceIn(0, 255)
            Color.rgb(v, v, v)
        }
        Bitmap.createBitmap(px, SIZE, SIZE, Bitmap.Config.ARGB_8888)
    }
}
