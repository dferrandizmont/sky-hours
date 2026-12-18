package es.skyhours.app.sky

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.BlendMode
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.ColorSpace
import android.graphics.ComposeShader
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Picture
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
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
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

internal const val MIN_LAYER_OPACITY = 0.002f
private const val STAR_DRAW_OPACITY = 0.004f

data class RenderOptions(
    val sunMoon: Boolean = true,
    val grain: Boolean = true,
    /** The night star field. */
    val stars: Boolean = true,
    /** Grain sigma in 8-bit levels (same default as tools/wallpapers). */
    val grainSigma: Float = 1.2f,
    val oledNight: Boolean = false,
    val skyEvents: Boolean = true,
    val clouds: Boolean = true,
)

/**
 * Draws a [SkyState] on any [Canvas]: the live wallpaper engine, the Compose previews and the
 * static-image export all share it, so they look the same as the PNGs of tools/wallpapers.
 *
 * Gradient and grain are one shader (the grain is summed to the float gradient before the 8-bit
 * write), so the grain also dithers the gradient and avoids banding.
 *
 * Each drawing surface prepares its scene when the size, sky or options change. The colour strips,
 * gradient bitmaps and halo sprites are shared by the wallpaper, previews and image export.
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
    // One unit glow shared by every surface; the canvas scales and moves it (nothing is built per frame).
    private val glowShader: Shader = RadialGradient(
        0f, 0f, 1f,
        intArrayOf(
            0xFF000000.toInt() or (celestial.glow.color and 0xFFFFFF),
            (0xB8 shl 24) or (celestial.glow.color and 0xFFFFFF),
            (0x5C shl 24) or (celestial.glow.color and 0xFFFFFF),
            (0x1E shl 24) or (celestial.glow.color and 0xFFFFFF),
            (celestial.glow.color and 0xFFFFFF),
        ),
        floatArrayOf(0f, 0.22f, 0.5f, 0.78f, 1f),
        Shader.TileMode.CLAMP,
    )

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

    // Two skies for an unlock fade and one for the app preview. Compare the fields before constructing an entry.
    private val gradients = ArrayList<Gradient>(3)
    private var liveGradientUsers = 0
    internal var gradientBuilds = 0
        private set

    internal fun acquireLiveGradients() {
        synchronized(gradients) { liveGradientUsers++ }
    }

    internal fun releaseLiveGradients() = synchronized(gradients) {
        check(liveGradientUsers > 0)
        // A hardware canvas may still reference a frame, so only drop the cache's references.
        if (--liveGradientUsers == 0) gradients.clear()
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
        shootingStars: List<ShootingStar> = emptyList(),
        cloudT: Double? = null,
    ) = threadContext.draw(canvas, width, height, state, options, animT,
        if (shootingStars.isEmpty()) ShootingStarFrame.EMPTY else ShootingStarFrame(shootingStars), cloudT)

    private val defaultContext = ThreadLocal.withInitial { DrawContext() }
    internal val threadContext get() = defaultContext.get()!!
    internal val dayMoonMaskBuilds get() = threadContext.dayMoonMaskBuilds

    /** One drawing surface owns its paints and keeps both ends of a crossfade prepared. */
    internal inner class DrawContext {
        private var recent: PreparedSky? = null
        private var previous: PreparedSky? = null
        private val starPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val glowPaint = Paint().apply { shader = glowShader }
        private val spritePaint = Paint(Paint.FILTER_BITMAP_FLAG)
        private val spriteBounds = RectF()
        private val cloudPainter by lazy(LazyThreadSafetyMode.NONE) { CloudPainter() }
        private val meteorPainter by lazy(LazyThreadSafetyMode.NONE) { MeteorPainter() }
        private val dayMoonPainter by lazy(LazyThreadSafetyMode.NONE) { DayMoonPainter() }
        private val moonDiscs = ArrayList<MoonDisc>(3)
        internal val dayMoonMaskBuilds get() = dayMoonPainter.maskBuilds
        internal val cloudTintFilterBuilds get() = cloudPainter.tintFilterBuilds
        internal var sceneBuilds = 0
            private set
        internal var bodyBuilds = 0
            private set

        fun clear() {
            recent = null
            previous = null
            moonDiscs.clear()
        }

        fun draw(
            canvas: Canvas, width: Float, height: Float, state: SkyState, options: RenderOptions,
            animT: Double? = null, shootingStars: ShootingStarFrame = ShootingStarFrame.EMPTY, cloudT: Double? = null,
            cacheGradient: Boolean = false,
        ) {
            if (width <= 0f || height <= 0f) return
            val sky = prepared(width, height, state, options)
            val cached = cacheGradient || animT != null || (cloudT != null && sky.cloudTint != 0)
            if (cached) {
                canvas.drawBitmap(gradient(width, height, state, sky.amp, sky.oled, sky.paint), 0f, 0f, null)
            } else {
                canvas.drawRect(0f, 0f, width, height, sky.paint)
            }
            if (sky.glowAlpha > 0) drawGlow(canvas, width, height, state.sunX, sky.glowAlpha, glowPaint)
            sky.starAlphas?.let { drawStars(canvas, width, height, it, animT, starPaint) }
            if (sky.cloudTint != 0) drawClouds(canvas, width, height, state, cloudT ?: 0.0, sky.cloudTint, cloudPainter)
            if (options.stars && shootingStars.isNotEmpty()) {
                drawShootingStars(canvas, width, height, shootingStars, sky.oled, meteorPainter)
            }
            if (!options.sunMoon) return
            if (animT == null) {
                if (cacheGradient) {
                    sky.rasterBodies?.let { canvas.drawBitmap(it.bitmap, it.left, it.top, null) }
                } else {
                    sky.stillBodies?.let(canvas::drawPicture)
                }
            } else {
                val sunAlpha = sunLayerAlpha(state.sunOpacity)
                if (sunAlpha > 0) {
                    val radius = celestial.radiusW * width
                    drawLiveSun(canvas, height, state.sunX * width, sky.sunY * height, radius,
                        sunAlpha, animT, spritePaint, spriteBounds, sky.sunWarm)
                }
                val reach = celestial.radiusW * width * REACH
                val moonY = state.moonY * height
                if (state.moonOpacity > MIN_LAYER_OPACITY && moonY + reach >= 0f && moonY - reach <= height) {
                    drawLiveMoon(canvas, width, height, state, animT, spritePaint, spriteBounds, liveMoonDisc(state), sky.moonWarm)
                }
            }
            state.dayMoon?.let { moon ->
                dayMoonPainter.draw(
                    canvas, moon.x * width, moon.y * height, celestial.radiusW * width,
                    moon.look.illumination, moon.look.litRight, moon.alpha,
                    tiltDegrees = moon.look.tiltDegrees.finiteOrZero(), color = sky.dayMoonColor, skyColor = sky.dayMoonTint,
                )
            }
        }

        private fun liveMoonDisc(state: SkyState): BodySprite {
            val k = state.moon.illumination.coerceIn(0f, 1f)
            val right = state.moon.litRight
            val eclipse = state.moon.eclipse.coerceIn(0f, 1f)
            val opacity = state.moonOpacity.coerceIn(0f, 1f)
            for (i in moonDiscs.lastIndex downTo 0) {
                val disc = moonDiscs[i]
                if (disc.illumination == k && disc.litRight == right && disc.eclipse == eclipse && disc.opacity == opacity) {
                    if (i != moonDiscs.lastIndex) moonDiscs.add(moonDiscs.removeAt(i))
                    return disc.sprite
                }
            }
            bodyBuilds++
            val sprite = bodySprite(SPRITE_RADIUS * (1f + 4f * celestial.edgeSigma)) { canvas, center ->
                drawMoonDisc(canvas, center, center, SPRITE_RADIUS, k, right, opacity, moonColor(eclipse))
            }
            if (moonDiscs.size == 3) moonDiscs.removeAt(0)
            moonDiscs.add(MoonDisc(k, right, eclipse, opacity, sprite))
            return sprite
        }

        private fun prepared(width: Float, height: Float, state: SkyState, options: RenderOptions): PreparedSky {
            recent?.let { if (it.matches(width, height, state, options)) return it }
            val next = previous?.takeIf { it.matches(width, height, state, options) }
                ?: PreparedSky(width, height, state, options)
            previous = recent
            recent = next
            return next
        }

        private inner class PreparedSky(
            val width: Float, val height: Float, val state: SkyState, val options: RenderOptions,
        ) {
            val oled = state.usesOledColors(options.oledNight)
            val amp = grainAmplitude(options)
            val paint = skyPaint(height, state, amp, oled)
            private val ungrained by lazy(LazyThreadSafetyMode.NONE) { strip(state, 0f, oled) }
            val starAlphas = if (options.stars && state.starsOpacity > MIN_LAYER_OPACITY) {
                FloatArray(celestial.stars.size) { starBaseAlpha(state, ungrained.luminance, it) * moonSurvival(state, it, width, height) }
            } else null
            val glowAlpha = if (oled) 0 else (state.horizonGlow.coerceIn(0f, 1f) * celestial.glow.maxAlpha * 255f + 0.5f).toInt()
            val cloudTint = if (options.clouds && hasVisibleClouds(state, options.oledNight)) {
                state.cloudTint(celestial, ungrained.colorAt(1f))
            } else 0
            val dayMoonTint = state.dayMoon?.takeIf { options.sunMoon }?.let { ungrained.colorAt(it.y) } ?: 0
            val sunY = state.sunY ?: celestial.sunY(state.sunElevation)
            // One filter per prepared sky (none when the body is not warm): nothing is built per frame.
            val sunWarm = if (options.sunMoon) warmFilter(celestial.warm.sun, state.sunWarmth) else null
            val moonWarm = if (options.sunMoon) warmFilter(celestial.warm.moon, state.moonWarmth) else null
            val dayMoonColor = if (state.moonWarmth >= WARM_MIN) {
                ColorMath.mixRgb(DayMoonPainter.COLOR, celestial.warm.moon.color, state.moonWarmth.coerceAtMost(1f))
            } else DayMoonPainter.COLOR
            val stillBodies: Picture? by lazy(LazyThreadSafetyMode.NONE) {
                if (state.sunOpacity <= MIN_LAYER_OPACITY && state.moonOpacity <= MIN_LAYER_OPACITY) return@lazy null
                bodyBuilds++
                val picture = Picture()
                val recording = picture.beginRecording(ceil(width).toInt(), ceil(height).toInt())
                try {
                    if (state.sunOpacity > MIN_LAYER_OPACITY) drawSun(recording, width, height, state.sunX, sunY, state.sunOpacity, sunWarm)
                    if (state.moonOpacity > MIN_LAYER_OPACITY) drawMoon(recording, width, height, state, moonWarm)
                } finally {
                    picture.endRecording()
                }
                picture
            }
            val rasterBodies: BodyLayer? by lazy(LazyThreadSafetyMode.NONE) {
                val picture = stillBodies ?: return@lazy null
                val reach = celestial.radiusW * width * REACH
                var left = width
                var top = height
                var right = 0f
                var bottom = 0f
                fun include(x: Float, y: Float) {
                    val cx = x * width
                    val cy = y * height
                    if (cy + reach < 0f || cy - reach > height) return
                    left = minOf(left, cx - reach)
                    top = minOf(top, cy - reach)
                    right = maxOf(right, cx + reach)
                    bottom = maxOf(bottom, cy + reach)
                }
                if (state.sunOpacity > MIN_LAYER_OPACITY) include(state.sunX, sunY)
                if (state.moonOpacity > MIN_LAYER_OPACITY) include(state.moonX, state.moonY)
                val x = floor(left.coerceAtLeast(0f))
                val y = floor(top.coerceAtLeast(0f))
                val w = ceil(right.coerceAtMost(width) - x).toInt()
                val h = ceil(bottom.coerceAtMost(height) - y).toInt()
                if (w <= 0 || h <= 0) return@lazy null
                bodyBuilds++
                val bitmap = createBitmap(w, h).apply { density = Bitmap.DENSITY_NONE }
                Canvas(bitmap).apply {
                    translate(-x, -y)
                    drawPicture(picture)
                }
                BodyLayer(bitmap, x, y)
            }
            init { sceneBuilds++ }

            fun matches(w: Float, h: Float, sky: SkyState, appearance: RenderOptions): Boolean =
                w == width && h == height && state == sky && options == appearance
        }
    }

    private class BodyLayer(val bitmap: Bitmap, val left: Float, val top: Float)

    internal fun hasPulsingHalos(state: SkyState): Boolean =
        sunLayerAlpha(state.sunOpacity) > 0 || moonHaloAlpha(state, wave = 1f) > 0

    internal fun hasVisibleClouds(state: SkyState, oledNight: Boolean): Boolean {
        state.clouds(celestial, enabled = true, oled = state.usesOledColors(oledNight), driftSeconds = 0.0) { _, _, _, _, _, _, alpha, _ ->
            if (cloudLayerAlpha(alpha) > 0) return true
        }
        return false
    }

    internal fun hasPulsingStars(state: SkyState, oledNight: Boolean): Boolean {
        if (state.starsOpacity <= MIN_LAYER_OPACITY) return false
        val lum = strip(state, 0f, state.usesOledColors(oledNight)).luminance
        for (i in 0 until celestial.stars.size) {
            if (starBaseAlpha(state, lum, i) * (1f + live.starAlpha) >= STAR_DRAW_OPACITY) return true
        }
        return false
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

    private data class StripKey(val a: String, val b: String, val mix: Float, val amp: Float, val oled: Boolean) {
        fun matches(state: SkyState, amplitude: Float, usesOled: Boolean): Boolean =
            a == state.a.id && b == state.b.id && mix == state.mix && amp == amplitude && oled == usesOled
    }

    private class Strip(val colors: LongArray, val noiseScales: LongArray?) {
        val luminance by lazy {
            FloatArray(colors.size) { i ->
                0.2126f * ColorMath.srgbToLinear(colors[i].red) +
                    0.7152f * ColorMath.srgbToLinear(colors[i].green) +
                    0.0722f * ColorMath.srgbToLinear(colors[i].blue)
            }
        }

        /** The ungrained colour at a height, interpolated between the shader's samples. */
        fun colorAt(y: Float): Int {
            val sample = y.coerceIn(0f, 1f) * colors.lastIndex
            val i = sample.toInt()
            val t = sample - i
            val a = colors[i]
            val b = colors[minOf(i + 1, colors.lastIndex)]
            return ColorMath.toArgb(
                a.red + (b.red - a.red) * t,
                a.green + (b.green - a.green) * t,
                a.blue + (b.blue - a.blue) * t,
            )
        }
    }

    private class Gradient(val width: Float, val height: Float, val strip: StripKey, val bitmap: Bitmap)

    internal fun cachedGradient(
        width: Float, height: Float, state: SkyState, options: RenderOptions,
        oled: Boolean = state.usesOledColors(options.oledNight),
    ): Bitmap = gradient(width, height, state, grainAmplitude(options), oled)

    private fun gradient(width: Float, height: Float, state: SkyState, amp: Float, oled: Boolean, paint: Paint? = null): Bitmap =
        synchronized(gradients) {
            for (i in gradients.lastIndex downTo 0) {
                val entry = gradients[i]
                if (entry.width == width && entry.height == height && entry.strip.matches(state, amp, oled)) {
                    if (i != gradients.lastIndex) gradients.add(gradients.removeAt(i))
                    return@synchronized entry.bitmap
                }
            }
            gradientBuilds++
            val bitmap = createBitmap(ceil(width).toInt(), ceil(height).toInt()).apply {
                density = Bitmap.DENSITY_NONE
                if (width == this.width.toFloat() && height == this.height.toFloat()) setHasAlpha(false)
                Canvas(this).drawRect(0f, 0f, width, height, paint ?: skyPaint(height, state, amp, oled))
            }
            if (liveGradientUsers > 0) {
                if (gradients.size == 3) gradients.removeAt(0)
                gradients.add(Gradient(width, height, stripKey(state, amp, oled), bitmap))
            }
            bitmap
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

    private fun skyPaint(h: Float, state: SkyState, amp: Float, oled: Boolean): Paint {
        val strip = strip(state, amp, oled)
        val gradient = LinearGradient(0f, 0f, 0f, h, strip.colors, samplePositions, Shader.TileMode.CLAMP)
        return Paint().apply {
            shader = if (amp > 0f) ComposeShader(gradient, noiseShader(amp, strip.noiseScales, h), BlendMode.PLUS) else gradient
        }
    }

    private fun starBaseAlpha(state: SkyState, lum: FloatArray, i: Int): Float {
        val stars = celestial.stars
        val f = stars.y[i] * (SAMPLES - 1)
        val k = f.toInt().coerceIn(0, SAMPLES - 2)
        val l = lum[k] + (lum[k + 1] - lum[k]) * (f - k)
        return stars.alpha[i] * state.starsOpacity * stars.survival(l)
    }

    /**
     * The fixed stars (table in celestial.json, no work per frame beyond one loop): each one is
     * faded by the night strength and by the brightness of the sky behind it, so none shines on a
     * bright horizon. Drawn before the sun and moon, which cover them.
     */
    private fun drawStars(canvas: Canvas, w: Float, h: Float, alphas: FloatArray, animT: Double?, paint: Paint) {
        val st = celestial.stars
        for (i in 0 until st.size) {
            val baseAlpha = alphas[i]
            val a = if (animT == null) baseAlpha else {
                val pulse = LiveSky.wave(animT, starPeriods[i], starPhases[i])
                (baseAlpha * (1f + live.starAlpha * pulse)).coerceAtMost(1f)
            }
            if (a < STAR_DRAW_OPACITY) continue
            paint.color = ((a * 255f + 0.5f).toInt() shl 24) or (st.color and 0xFFFFFF)
            canvas.drawCircle(st.x[i] * w, st.y[i] * h, maxOf(st.radiusW[i] * w, st.minRadiusPx), paint)
        }
    }

    /** Faint stars fade in moonlight, most close to the moon. Computed once per prepared sky, not per frame. */
    private fun moonSurvival(state: SkyState, i: Int, w: Float, h: Float): Float {
        if (state.moonlight <= 0f) return 1f
        val st = celestial.stars
        val dx = (st.x[i] - state.moonX) * w
        val dy = (st.y[i] - state.moonY) * h
        return celestial.moonlight.survival(state.moonlight, st.alpha[i], hypot(dx, dy) / w)
    }

    /** The horizon glow: the unit radial gradient stretched to an ellipse under the sun's x. */
    private fun drawGlow(canvas: Canvas, w: Float, h: Float, sunX: Float, alpha: Int, paint: Paint) {
        val g = celestial.glow
        val rx = g.radiusW * w
        val ry = g.radiusH * h
        val cx = sunX * w
        val cy = g.centerY * h
        paint.alpha = alpha
        canvas.save()
        canvas.translate(cx, cy)
        canvas.scale(rx, ry)
        canvas.drawRect(-1f, -1f, 1f, 1f, paint)
        canvas.restore()
    }

    private fun drawClouds(
        canvas: Canvas, w: Float, h: Float, state: SkyState, seconds: Double, tint: Int, painter: CloudPainter,
    ) {
        state.clouds(celestial, enabled = true, oled = false, driftSeconds = seconds) { _, x, y, width, height, seed, alpha, drift ->
            painter.draw(canvas, w, h, x, y, width, height / width, seed, alpha, tint, drift)
        }
    }

    private fun drawShootingStars(
        canvas: Canvas, w: Float, h: Float, stars: ShootingStarFrame, oled: Boolean, painter: MeteorPainter,
    ) {
        val style = eventAppearance?.meteor ?: return
        val diagonal = hypot(w, h)
        val referenceWidth = diagonal * METEOR_REFERENCE_WIDTH
        val length = style.lengthW * referenceWidth
        val stroke = maxOf(style.widthW * referenceWidth, style.minWidthPx)
        stars.forEach { star, progress ->
            val x = star.originX * w
            val y = star.originY * h
            val dx = star.directionX
            val dy = star.directionY
            val edgeX = distanceToEdge(x, dx, w)
            val edgeY = distanceToEdge(y, dy, h)
            val travel = minOf(diagonal * METEOR_TRAVEL, edgeX, edgeY)
            painter.draw(
                canvas, x, y, dx, dy, travel, length, progress, stroke,
                color = celestial.stars.color, alpha = style.headAlpha, glow = !oled,
            )
        }
    }

    private fun distanceToEdge(origin: Float, direction: Float, extent: Float): Float = when {
        direction > 0f -> (extent - origin) / direction
        direction < 0f -> -origin / direction
        else -> Float.POSITIVE_INFINITY
    }

    private fun drawSun(canvas: Canvas, w: Float, h: Float, x: Float, y: Float, opacity: Float, warm: ColorFilter?) {
        val radius = celestial.radiusW * w
        val cx = x * w
        val cy = y * h
        val reach = radius * REACH
        if (cy + reach < 0f || cy - reach > h) return
        val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = sunProfile.shader(cx, cy, reach)
            colorFilter = warm
        }
        bodyPaint.alpha = (opacity.coerceIn(0f, 1f) * 255f + 0.5f).toInt()
        canvas.drawRect(cx - reach, cy - reach, cx + reach, cy + reach, bodyPaint)
    }

    // At the pulse's peak the halo paint is fully opaque. The horizon layer controls its maximum alpha.
    private fun sunLayerAlpha(opacity: Float): Int =
        if (opacity > MIN_LAYER_OPACITY) (opacity.coerceAtMost(1f) * 255f + 0.5f).toInt() else 0

    private fun drawLiveSun(
        canvas: Canvas, h: Float, cx: Float, cy: Float, radius: Float, alpha: Int, animT: Double,
        paint: Paint, bounds: RectF, warm: ColorFilter?,
    ) {
        val pulse = LiveSky.wave(animT, live.sunPeriod)
        val haloRadius = radius * (1f + live.sunRadius * pulse)
        val reach = maxOf(haloRadius * sunHalo.radiusScale, radius * sunDisc.radiusScale)
        if (cy + reach < 0f || cy - reach > h) return
        // The disc and halo fade together at the horizon.
        val layer = if (alpha < 255) canvas.saveLayerAlpha(cx - reach, cy - reach, cx + reach, cy + reach, alpha) else 0
        try {
            paint.colorFilter = warm
            paint.alpha = ((1f + live.sunAlpha * pulse) / (1f + live.sunAlpha) * 255f + 0.5f).toInt()
            sunHalo.draw(canvas, cx, cy, haloRadius, paint, bounds)
            paint.alpha = 255
            sunDisc.draw(canvas, cx, cy, radius, paint, bounds)
        } finally {
            paint.colorFilter = null
            if (layer != 0) canvas.restoreToCount(layer)
        }
    }

    /**
     * The moon with its phase, three layers over the sky (the same recipe as tools/wallpapers):
     * the halo scaled by the lit fraction, the whole disc as faint earthshine (fading out as the
     * lit part grows), and the lit part of the disc cut by the terminator, its edge softened like
     * the sun's. A new moon is just the faint disc, without halo.
     */
    private fun drawMoon(canvas: Canvas, w: Float, h: Float, state: SkyState, warm: ColorFilter?) {
        val radius = celestial.radiusW * w
        val cx = state.moonX * w
        val cy = state.moonY * h
        val reach = radius * REACH
        if (cy + reach < 0f || cy - reach > h) return
        val k = state.moon.illumination.coerceIn(0f, 1f)
        val op = state.moonOpacity.coerceIn(0f, 1f)
        val eclipse = state.moon.eclipse.coerceIn(0f, 1f)
        val litRight = state.moon.litRight
        if (k >= NEW_MOON_ILLUMINATION) {
            val halo = Paint(Paint.ANTI_ALIAS_FLAG)
            halo.shader = moonHaloProfile.shader(cx, cy, reach)
            halo.colorFilter = warm
            halo.alpha = (op * k * moonHaloStrength(eclipse) * 255f + 0.5f).toInt()
            canvas.drawRect(cx - reach, cy - reach, cx + reach, cy + reach, halo)
        }
        val tilt = state.moon.tiltDegrees.finiteOrZero()
        canvas.save()
        // The terminator turns with the real moon; the halo is round and stays.
        if (tilt != 0f) canvas.rotate(tilt, cx, cy)
        drawMoonDisc(canvas, cx, cy, radius, k, litRight, op, moonColor(eclipse), warm)
        canvas.restore()
    }

    private class MoonDisc(
        val illumination: Float, val litRight: Boolean, val eclipse: Float, val opacity: Float, val sprite: BodySprite,
    )

    private fun moonHaloStrength(eclipse: Float): Float = if (eventAppearance == null) 1f else 1f - 0.8f * eclipse

    private fun moonHaloAlpha(state: SkyState, wave: Float): Int {
        val k = state.moon.illumination.coerceIn(0f, 1f)
        if (state.moonOpacity <= MIN_LAYER_OPACITY || k < NEW_MOON_ILLUMINATION) return 0
        val op = state.moonOpacity.coerceAtMost(1f)
        val strength = moonHaloStrength(state.moon.eclipse.coerceIn(0f, 1f))
        val pulse = (1f + live.moonAlpha * wave) / (1f + live.moonAlpha)
        return (op * k * strength * pulse * 255f + 0.5f).toInt()
    }

    private fun drawLiveMoon(
        canvas: Canvas, w: Float, h: Float, state: SkyState, animT: Double, paint: Paint, bounds: RectF,
        disc: BodySprite, warm: ColorFilter?,
    ) {
        val radius = celestial.radiusW * w
        val cx = state.moonX * w
        val cy = state.moonY * h
        val alpha = moonHaloAlpha(state, LiveSky.wave(animT, live.moonPeriod))
        paint.colorFilter = warm
        if (alpha > 0) {
            paint.alpha = alpha
            moonHalo.draw(canvas, cx, cy, radius, paint, bounds)
        }
        paint.alpha = 255
        // The cached disc is upright; the canvas turns it, so every tilt shares one sprite.
        val tilt = state.moon.tiltDegrees.finiteOrZero()
        if (tilt == 0f) {
            disc.draw(canvas, cx, cy, radius, paint, bounds)
        } else {
            canvas.save()
            canvas.rotate(tilt, cx, cy)
            disc.draw(canvas, cx, cy, radius, paint, bounds)
            canvas.restore()
        }
        paint.colorFilter = null
    }

    private fun moonColor(eclipse: Float): Int {
        val color = eventAppearance?.eclipseColor
        if (eclipse <= 0f || color == null) return celestial.moon.color
        val (r, g, b) = ColorMath.mixOklch(celestial.moon.color, color, 0.85f * eclipse)
        return ColorMath.toArgb(r, g, b)
    }

    private fun drawMoonDisc(
        canvas: Canvas, cx: Float, cy: Float, radius: Float, k: Float, litRight: Boolean, op: Float, moonColor: Int,
        warm: ColorFilter? = null,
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
            earth.colorFilter = warm
            canvas.drawCircle(cx, cy, radius, earth)
        }

        if (k >= NEW_MOON_ILLUMINATION) {
            val lit = Paint(Paint.ANTI_ALIAS_FLAG)
            lit.color = moonColor
            lit.alpha = (op * 255f + 0.5f).toInt()
            lit.maskFilter = blur
            lit.colorFilter = warm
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

        fun draw(canvas: Canvas, cx: Float, cy: Float, radius: Float, paint: Paint, bounds: RectF) {
            val half = radius * radiusScale
            bounds.set(cx - half, cy - half, cx + half, cy + half)
            canvas.drawBitmap(bitmap, null, bounds, paint)
        }
    }

    private companion object {
        const val SAMPLES = 64
        /** Below this mix (under one 8-bit level) a warm tint changes nothing. */
        const val WARM_MIN = 1f / 255f
        const val REACH = 14f
        const val SPRITE_RADIUS = 64f
        const val MAX_STRIPS = 32
        const val TERMINATOR_STEPS = 96
        // A 1080 x 2400 portrait screen is 41% as wide as its diagonal.
        const val METEOR_REFERENCE_WIDTH = 0.41f
        const val METEOR_TRAVEL = 0.18f
        val DEFAULT_STOPS = floatArrayOf(0f, 0.33f, 0.67f, 1f)

        /** Leans a body's colour towards [body]'s tint by [weight]; the alpha of the sprite or shader is kept. */
        fun warmFilter(body: WarmBody, weight: Float): ColorFilter? {
            if (!(weight >= WARM_MIN)) return null
            val alpha = (weight.coerceAtMost(1f) * 255f + 0.5f).toInt()
            return PorterDuffColorFilter((alpha shl 24) or (body.color and 0xFFFFFF), PorterDuff.Mode.SRC_ATOP)
        }

        fun Float.finiteOrZero(): Float = if (isFinite()) this else 0f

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
