package es.skyhours.app.sky

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.BlendMode
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorSpace
import android.graphics.ComposeShader
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import androidx.core.graphics.alpha
import androidx.core.graphics.blue
import androidx.core.graphics.createBitmap
import androidx.core.graphics.green
import androidx.core.graphics.red
import java.util.Random
import kotlin.math.abs
import kotlin.math.ceil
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
    val oledNight: Boolean = false,
    val skyEvents: Boolean = true,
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
 * are immutable once published, strip construction protects its scratch arrays, and the paints
 * are per call.
 *
 * @param stops positions (0..1) of the four colour stops, from the palette.
 */
class SkyRenderer internal constructor(
    private val celestial: Celestial,
    stops: FloatArray,
    private val eventAppearance: SkyEvents.Appearance?,
) {
    constructor(celestial: Celestial, stops: FloatArray = DEFAULT_STOPS) : this(celestial, stops, null)

    private val stopPositions = stops.copyOf().also(::requireSkyStopPositions)
    private val widths = FloatArray(SKY_STOP_COUNT - 1) { stopPositions[it + 1] - stopPositions[it] }
    private val stripScratch = StripScratch()
    private val sunProfile = bodyProfile(celestial.sun, celestial)
    private val moonHaloProfile = bodyProfile(celestial.moon, celestial, disc = false)
    private val samplePositions = FloatArray(SAMPLES) { it / (SAMPLES - 1f) }
    private val stripColorSpace = ColorSpace.get(ColorSpace.Named.EXTENDED_SRGB)
    private val live = celestial.live
    // Bake halos at their brightest so the animation only needs to reduce alpha.
    private val sunHalo by lazy { bodyProfile(celestial.sun, celestial, disc = false).sprite(1f + live.sunAlpha) }
    private val sunDisc by lazy { bodyProfile(celestial.sun, celestial, halo = false).sprite() }
    private val moonHalo by lazy { moonHaloProfile.sprite(1f + live.moonAlpha) }
    private val starPeriods = DoubleArray(celestial.stars.size)
    private val starPhases = DoubleArray(celestial.stars.size)

    init {
        val random = Random(20261204L)
        val period = live.starPeriod
        for (i in starPeriods.indices) {
            starPeriods[i] = period.start + random.nextDouble() * (period.endInclusive - period.start)
            starPhases[i] = random.nextDouble()
        }
    }

    /** Colour strips (64 float colours) of recent skies: fixed skies and idle frames reuse them. */
    private val strips = object : LinkedHashMap<StripKey, Strip>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<StripKey, Strip>) = size > MAX_STRIPS
    }

    // Two skies for an unlock fade and one for the app preview. Keep them only while in use.
    private val gradients = object : LinkedHashMap<GradientKey, Bitmap>(4, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<GradientKey, Bitmap>) = size > 3
    }
    private var liveGradientUsers = 0

    internal fun acquireLiveGradients() {
        synchronized(gradients) { liveGradientUsers++ }
    }

    internal fun releaseLiveGradients() = synchronized(gradients) {
        check(liveGradientUsers > 0)
        // A hardware canvas may still reference a frame, so only drop the cache's references.
        if (--liveGradientUsers == 0) gradients.clear()
    }

    private val moonDiscs = object : LinkedHashMap<MoonDiscKey, BodySprite>(4, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<MoonDiscKey, BodySprite>) = size > 3
    }

    @Volatile
    private var noiseCache: Pair<NoiseKey, Shader>? = null

    /** Builds the grain tile now. Call it off the main thread (the first frame then does not pay for it). */
    fun warmUp() {
        GrainTile.bitmap
    }

    fun draw(
        canvas: Canvas, width: Float, height: Float, state: SkyState,
        options: RenderOptions = RenderOptions(), animT: Double? = null,
    ) {
        if (width <= 0f || height <= 0f) return
        val oled = state.usesOledColors(options.oledNight)
        if (animT == null) {
            drawSky(canvas, width, height, state, options, oled)
        } else {
            canvas.drawBitmap(cachedGradient(width, height, state, options, oled), 0f, 0f, null)
        }
        if (options.stars && state.starsOpacity > MIN_LAYER_OPACITY) {
            drawStars(canvas, width, height, state, oled, animT)
        }
        eventAppearance?.meteor?.let { style ->
            if (animT == null) {
                state.visibleMeteor(options.stars)?.let { drawMeteor(canvas, width, height, it, style) }
            } else if (options.skyEvents && options.stars && state.starsOpacity > METEOR_STAR_STRENGTH) {
                live.meteorAt(animT, state.showerSeed)?.let { drawLiveMeteor(canvas, width, height, it, style) }
            }
        }
        if (!options.sunMoon) return
        if (state.sunOpacity > MIN_LAYER_OPACITY) {
            val y = celestial.sunY(state.sunElevation)
            drawSun(canvas, width, height, state.sunX, y, state.sunOpacity, animT)
        }
        if (state.moonOpacity > MIN_LAYER_OPACITY) {
            drawMoon(canvas, width, height, state, animT)
        }
    }

    /**
     * [from] melting into [to]: [to] drawn over [from] with [progress] as its opacity. The unlock
     * fade uses it (~60 times a second for one second); at 0 and 1 it is just one sky.
     */
    internal fun drawCrossfade(canvas: Canvas, width: Float, height: Float, from: SkyState, to: SkyState, progress: Float, options: RenderOptions = RenderOptions()) {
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

    private data class StripKey(val a: String, val b: String, val mix: Float, val amp: Float, val oled: Boolean)

    private class Strip(val colors: LongArray, val noiseScales: LongArray?) {
        val luminance by lazy {
            FloatArray(colors.size) { i ->
                0.2126f * ColorMath.srgbToLinear(colors[i].red) +
                    0.7152f * ColorMath.srgbToLinear(colors[i].green) +
                    0.0722f * ColorMath.srgbToLinear(colors[i].blue)
            }
        }
    }

    private data class GradientKey(val width: Float, val height: Float, val strip: StripKey)

    internal fun cachedGradient(
        width: Float, height: Float, state: SkyState, options: RenderOptions,
        oled: Boolean = state.usesOledColors(options.oledNight),
    ): Bitmap {
        val key = GradientKey(width, height, stripKey(state, grainAmplitude(options), oled))
        fun buildGradient(): Bitmap = createBitmap(ceil(width).toInt(), ceil(height).toInt()).apply {
            density = Bitmap.DENSITY_NONE
            if (width == this.width.toFloat() && height == this.height.toFloat()) setHasAlpha(false)
            drawSky(Canvas(this), width, height, state, options, oled)
        }
        return synchronized(gradients) {
            if (liveGradientUsers > 0) gradients.getOrPut(key, ::buildGradient) else buildGradient()
        }
    }

    private fun stripKey(state: SkyState, amp: Float, oled: Boolean) =
        StripKey(state.a.id, state.b.id, state.mix, amp, oled)

    private fun strip(state: SkyState, amp: Float, oled: Boolean): Strip {
        val key = stripKey(state, amp, oled)
        synchronized(strips) { strips[key]?.let { return it } }
        val built = buildStrip(state.stops(oled), amp, oled)
        synchronized(strips) { strips[key] = built }
        return built
    }

    private class StripScratch {
        val linear = Array(SKY_STOP_COUNT) { FloatArray(3) }
        val slopes = Array(SKY_STOP_COUNT - 1) { FloatArray(3) }
        val tangents = Array(SKY_STOP_COUNT) { i ->
            when (i) {
                0 -> slopes.first()
                SKY_STOP_COUNT - 1 -> slopes.last()
                else -> FloatArray(3)
            }
        }
    }

    private fun buildStrip(stops: FloatArray, amp: Float, oled: Boolean): Strip = synchronized(stripScratch) {
        val lin = stripScratch.linear
        val slopes = stripScratch.slopes
        val tangents = stripScratch.tangents
        for (i in lin.indices) for (c in 0..2) {
            lin[i][c] = ColorMath.srgbToLinear(stops[i * 3 + c])
        }
        for (i in slopes.indices) for (c in 0..2) {
            slopes[i][c] = (lin[i + 1][c] - lin[i][c]) / widths[i]
        }
        // Weighted harmonic mean of neighbouring secants. Flat intervals and local extrema
        // need zero tangent so the Hermite curve stays monotone within each segment.
        for (i in 1 until SKY_STOP_COUNT - 1) {
            val w1 = 2f * widths[i] + widths[i - 1]
            val w2 = widths[i] + 2f * widths[i - 1]
            for (c in 0..2) {
                val left = slopes[i - 1][c]
                val right = slopes[i][c]
                tangents[i][c] = if (left * right > 0f) (w1 + w2) / (w1 / left + w2 / right) else 0f
            }
        }

        val colors = LongArray(SAMPLES)
        val noiseScales = if (oled && amp > 0f) LongArray(SAMPLES) else null
        val fullShift = if (amp > 0f) amp / 2f + 0.2f / 255f else 0f // + measured 8-bit rounding bias
        var segment = 0
        for (i in 0 until SAMPLES) {
            val t = samplePositions[i]
            while (segment < SKY_STOP_COUNT - 2 && t > stopPositions[segment + 1]) segment++
            val seg = segment
            val u = ((t - stopPositions[seg]) / widths[seg]).coerceIn(0f, 1f)
            val blend = u * u * (3f - 2f * u)
            val tangentScale = widths[seg] * u * (1f - u)
            fun channel(c: Int): Float {
                val start = lin[seg][c]
                val end = lin[seg + 1][c]
                val value = start + blend * (end - start) +
                    tangentScale * ((1f - u) * tangents[seg][c] - u * tangents[seg + 1][c])
                return ColorMath.linearToSrgb(value.coerceIn(minOf(start, end), maxOf(start, end)))
            }
            val r = channel(0)
            val g = channel(1)
            val b = channel(2)
            var shift = fullShift
            if (noiseScales != null) {
                val strength = ColorMath.smoothstep(0f, 0.03f, maxOf(r, g, b))
                val scale = amp * strength
                noiseScales[i] = Color.pack(scale, scale, scale, 1f, stripColorSpace)
                shift *= strength
            }
            // Extended sRGB packs half-floats, preserving the strip before dithering.
            // OLED needs signed values in the dimmer channels until the noise is added.
            colors[i] = Color.pack(
                if (noiseScales == null) (r - shift).coerceAtLeast(0f) else r - shift,
                if (noiseScales == null) (g - shift).coerceAtLeast(0f) else g - shift,
                if (noiseScales == null) (b - shift).coerceAtLeast(0f) else b - shift,
                1f, stripColorSpace,
            )
        }
        Strip(colors, noiseScales)
    }

    /** For OLED the scales belong to the cached strip and span the height of the canvas. */
    private data class NoiseKey(val amp: Float, val scales: LongArray?, val height: Float)

    private fun noiseShader(amp: Float, scales: LongArray?, h: Float): Shader {
        val key = NoiseKey(amp, scales, if (scales == null) 0f else h)
        noiseCache?.let { if (it.first == key) return it.second }
        val tile = BitmapShader(GrainTile.bitmap, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
        val scaler = if (scales == null) {
            val scale = Color.pack(amp, amp, amp)
            LinearGradient(0f, 0f, 1f, 1f, scale, scale, Shader.TileMode.CLAMP)
        } else {
            LinearGradient(0f, 0f, 0f, h, scales, samplePositions, Shader.TileMode.CLAMP)
        }
        val noise = ComposeShader(tile, scaler, BlendMode.MODULATE)
        noiseCache = key to noise
        return noise
    }

    // Grain: signed noise = A * tile - A / 2, with tile uniform-ish in 0..1; A = 8 sigma / 255.
    private fun grainAmplitude(options: RenderOptions) = if (options.grain) 8f * options.grainSigma / 255f else 0f

    private fun drawSky(canvas: Canvas, w: Float, h: Float, state: SkyState, options: RenderOptions, oled: Boolean) {
        val amp = grainAmplitude(options)
        val strip = strip(state, amp, oled)
        val gradient = LinearGradient(0f, 0f, 0f, h, strip.colors, samplePositions, Shader.TileMode.CLAMP)
        // Paints are per call: the engine, the previews and the image export may draw at the same time.
        val skyPaint = Paint()
        skyPaint.shader = if (amp > 0f) ComposeShader(gradient, noiseShader(amp, strip.noiseScales, h), BlendMode.PLUS) else gradient
        canvas.drawRect(0f, 0f, w, h, skyPaint)
    }

    /**
     * The fixed stars (table in celestial.json, no work per frame beyond one loop): each one is
     * faded by the night strength and by the brightness of the sky behind it, so none shines on a
     * bright horizon. Drawn before the sun and moon, which cover them.
     */
    private fun drawStars(canvas: Canvas, w: Float, h: Float, state: SkyState, oled: Boolean, animT: Double?) {
        val st = celestial.stars
        val lum = strip(state, 0f, oled).luminance
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val red = ColorMath.red(st.color)
        val green = ColorMath.green(st.color)
        val blue = ColorMath.blue(st.color)
        for (i in 0 until st.size) {
            val f = st.y[i] * (SAMPLES - 1)
            val k = f.toInt().coerceIn(0, SAMPLES - 2)
            val l = lum[k] + (lum[k + 1] - lum[k]) * (f - k)
            val baseAlpha = st.alpha[i] * state.starsOpacity * st.survival(l)
            val a = if (animT == null) baseAlpha else {
                val pulse = LiveSky.wave(animT, starPeriods[i], starPhases[i])
                (baseAlpha * (1f + live.starAlpha * pulse)).coerceAtMost(1f)
            }
            if (a < 0.004f) continue
            paint.color = Color.argb((a * 255f + 0.5f).toInt(), (red * 255f + 0.5f).toInt(), (green * 255f + 0.5f).toInt(), (blue * 255f + 0.5f).toInt())
            canvas.drawCircle(st.x[i] * w, st.y[i] * h, maxOf(st.radiusW[i] * w, st.minRadiusPx), paint)
        }
    }

    private fun drawMeteor(canvas: Canvas, w: Float, h: Float, seed: Int, style: SkyEvents.MeteorStyle) {
        val random = Random(seed.toLong())
        fun sample(range: ClosedFloatingPointRange<Float>) = range.start + random.nextFloat() * (range.endInclusive - range.start)
        val x = sample(style.xRange) * w
        val y = sample(style.yRange) * h
        val angle = Math.toRadians(sample(style.angleDegrees).toDouble())
        val dy = sin(angle).toFloat()
        val direction = if (random.nextBoolean()) 1f else -1f
        val length = minOf(style.lengthW * w, y / dy)
        val tailX = x + direction * length * cos(angle).toFloat()
        val tailY = y - length * dy
        drawMeteorTrail(canvas, w, style, x, y, tailX, tailY, style.headAlpha)
    }

    private fun drawLiveMeteor(canvas: Canvas, w: Float, h: Float, meteor: LiveSky.Meteor, style: SkyEvents.MeteorStyle) {
        val random = Random(meteor.seed.toLong())
        val direction = if (random.nextBoolean()) 1f else -1f
        val angle = Math.toRadians(
            (style.angleDegrees.start + random.nextFloat() * (style.angleDegrees.endInclusive - style.angleDegrees.start)).toDouble(),
        )
        val dx = direction * cos(angle).toFloat()
        val dy = sin(angle).toFloat()
        val left = style.xRange.start * w
        val right = style.xRange.endInclusive * w
        val startX = if (direction > 0f) left else right
        val startY = (style.yRange.start + random.nextFloat() * (style.yRange.endInclusive - style.yRange.start)) * h
        val travel = minOf((right - left) / abs(dx), (h - startY) / dy)
        val distance = travel * meteor.progress
        val tail = (distance - style.lengthW * w).coerceAtLeast(0f)
        val alpha = style.headAlpha * sin(Math.PI * meteor.progress).toFloat()
        if (alpha <= 0f) return
        drawMeteorTrail(canvas, w, style, startX + dx * distance, startY + dy * distance,
            startX + dx * tail, startY + dy * tail, alpha)
    }

    private fun drawMeteorTrail(
        canvas: Canvas, w: Float, style: SkyEvents.MeteorStyle, x: Float, y: Float, tailX: Float, tailY: Float, alpha: Float,
    ) {
        val color = celestial.stars.color
        val rgb = color and 0x00ffffff
        val head = rgb or ((alpha * 255f + 0.5f).toInt() shl 24)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            strokeWidth = maxOf(style.widthW * w, style.minWidthPx)
            shader = LinearGradient(x, y, tailX, tailY, head, rgb, Shader.TileMode.CLAMP)
        }
        canvas.drawLine(x, y, tailX, tailY, paint)
    }

    private fun drawSun(canvas: Canvas, w: Float, h: Float, x: Float, y: Float, opacity: Float, animT: Double?) {
        val radius = celestial.radiusW * w
        val cx = x * w
        val cy = y * h
        if (animT != null) {
            drawLiveSun(canvas, h, cx, cy, radius, opacity, animT)
            return
        }
        val reach = radius * REACH
        if (cy + reach < 0f || cy - reach > h) return
        val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = sunProfile.shader(cx, cy, reach) }
        bodyPaint.alpha = (opacity.coerceIn(0f, 1f) * 255f + 0.5f).toInt()
        canvas.drawRect(cx - reach, cy - reach, cx + reach, cy + reach, bodyPaint)
    }

    private fun drawLiveSun(canvas: Canvas, h: Float, cx: Float, cy: Float, radius: Float, opacity: Float, animT: Double) {
        val pulse = LiveSky.wave(animT, live.sunPeriod)
        val haloRadius = radius * (1f + live.sunRadius * pulse)
        val reach = maxOf(haloRadius * sunHalo.radiusScale, radius * sunDisc.radiusScale)
        if (cy + reach < 0f || cy - reach > h) return
        val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        val alpha = (opacity.coerceIn(0f, 1f) * 255f + 0.5f).toInt()
        // The disc and halo fade together at the horizon.
        val layer = if (alpha < 255) canvas.saveLayerAlpha(cx - reach, cy - reach, cx + reach, cy + reach, alpha) else null
        try {
            paint.alpha = ((1f + live.sunAlpha * pulse) / (1f + live.sunAlpha) * 255f + 0.5f).toInt()
            sunHalo.draw(canvas, cx, cy, haloRadius, paint)
            paint.alpha = 255
            sunDisc.draw(canvas, cx, cy, radius, paint)
        } finally {
            layer?.let { canvas.restoreToCount(it) }
        }
    }

    /**
     * The moon with its phase, three layers over the sky (the same recipe as tools/wallpapers):
     * the halo scaled by the lit fraction, the whole disc as faint earthshine (fading out as the
     * lit part grows), and the lit part of the disc cut by the terminator, its edge softened like
     * the sun's. A new moon is just the faint disc, without halo.
     */
    private fun drawMoon(canvas: Canvas, w: Float, h: Float, state: SkyState, animT: Double?) {
        val radius = celestial.radiusW * w
        val cx = state.moonX * w
        val cy = state.moonY * h
        val reach = radius * REACH
        if (cy + reach < 0f || cy - reach > h) return
        val k = state.moon.illumination.coerceIn(0f, 1f)
        val op = state.moonOpacity.coerceIn(0f, 1f)
        val eclipse = state.moon.eclipse.coerceIn(0f, 1f)
        val litRight = state.moon.litRight
        val haloStrength = if (eventAppearance == null) 1f else 1f - 0.8f * eclipse
        if (animT != null) {
            val paint = Paint(Paint.FILTER_BITMAP_FLAG)
            if (k >= NEW_MOON_ILLUMINATION) {
                val pulse = 1f + live.moonAlpha * LiveSky.wave(animT, live.moonPeriod)
                paint.alpha = (op * k * haloStrength * (pulse / (1f + live.moonAlpha)) * 255f + 0.5f).toInt()
                moonHalo.draw(canvas, cx, cy, radius, paint)
            }
            paint.alpha = 255
            moonDisc(MoonDiscKey(k, litRight, eclipse, op)).draw(canvas, cx, cy, radius, paint)
            return
        }

        if (k >= NEW_MOON_ILLUMINATION) {
            val halo = Paint(Paint.ANTI_ALIAS_FLAG)
            halo.shader = moonHaloProfile.shader(cx, cy, reach)
            halo.alpha = (op * k * haloStrength * 255f + 0.5f).toInt()
            canvas.drawRect(cx - reach, cy - reach, cx + reach, cy + reach, halo)
        }
        drawMoonDisc(canvas, cx, cy, radius, k, litRight, op, moonColor(eclipse))
    }

    private data class MoonDiscKey(val illumination: Float, val litRight: Boolean, val eclipse: Float, val opacity: Float)

    private fun moonDisc(key: MoonDiscKey): BodySprite = synchronized(moonDiscs) {
        moonDiscs.getOrPut(key) {
            bodySprite(SPRITE_RADIUS * (1f + 4f * celestial.edgeSigma)) { canvas, center ->
                drawMoonDisc(canvas, center, center, SPRITE_RADIUS, key.illumination, key.litRight, key.opacity, moonColor(key.eclipse))
            }
        }
    }

    private fun moonColor(eclipse: Float): Int {
        val color = eventAppearance?.eclipseColor
        if (eclipse <= 0f || color == null) return celestial.moon.color
        val (r, g, b) = ColorMath.mixOklch(celestial.moon.color, color, 0.85f * eclipse)
        return ColorMath.toArgb(r, g, b)
    }

    private fun drawMoonDisc(
        canvas: Canvas, cx: Float, cy: Float, radius: Float, k: Float, litRight: Boolean, op: Float, moonColor: Int,
    ) {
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
            canvas.drawPath(litPath(cx, cy, radius, k, litRight), lit)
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
    private class BodyProfile(val positions: FloatArray, val colors: LongArray) {
        fun shader(cx: Float, cy: Float, reach: Float, strength: Float = 1f): RadialGradient {
            val stops = if (strength == 1f) colors else LongArray(colors.size) { i ->
                val color = colors[i]
                Color.pack(color.red, color.green, color.blue, color.alpha * strength)
            }
            return RadialGradient(cx, cy, reach, stops, positions, Shader.TileMode.CLAMP)
        }

        fun sprite(strength: Float = 1f): BodySprite {
            val lastVisible = colors.indexOfLast { it.alpha > 0f }
            val extent = positions[(lastVisible + 1).coerceAtMost(positions.lastIndex)]
            val reach = SPRITE_RADIUS * REACH
            return bodySprite(reach * extent) { canvas, center ->
                val paint = Paint().apply { shader = shader(center, center, reach, strength) }
                canvas.drawRect(0f, 0f, 2 * center, 2 * center, paint)
            }
        }
    }

    private class BodySprite(val bitmap: Bitmap) {
        val radiusScale = bitmap.width / (2 * SPRITE_RADIUS)

        fun draw(canvas: Canvas, cx: Float, cy: Float, radius: Float, paint: Paint) {
            val half = radius * radiusScale
            canvas.drawBitmap(bitmap, null, RectF(cx - half, cy - half, cx + half, cy + half), paint)
        }
    }

    private companion object {
        const val SAMPLES = 64
        const val REACH = 14f
        const val SPRITE_RADIUS = 64f
        const val MAX_STRIPS = 32
        const val TERMINATOR_STEPS = 96
        val DEFAULT_STOPS = floatArrayOf(0f, 0.33f, 0.67f, 1f)

        fun bodySprite(extent: Float, draw: (Canvas, Float) -> Unit): BodySprite {
            val center = ceil(extent).toInt() + 1
            val bitmap = createBitmap(2 * center, 2 * center)
            draw(Canvas(bitmap), center.toFloat())
            return BodySprite(bitmap)
        }

        fun bodyProfile(body: Body, celestial: Celestial, disc: Boolean = true, halo: Boolean = true): BodyProfile {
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
                val discAlpha = if (disc) 0.5f * (1f - erf(z)) else 0f
                var haloAlpha = 0f
                if (halo) for ((a, s) in body.halo) haloAlpha += a * exp(-(d * d) / (2f * s * s))
                val alpha = (discAlpha + (1f - discAlpha) * haloAlpha.coerceIn(0f, 1f)).coerceIn(0f, 1f)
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
