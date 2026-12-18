package es.skyhours.app.wallpaper

import android.graphics.Canvas
import es.skyhours.app.sky.MIN_LAYER_OPACITY
import es.skyhours.app.sky.MotionFrame
import es.skyhours.app.sky.NEW_MOON_ILLUMINATION
import es.skyhours.app.sky.RenderOptions
import es.skyhours.app.sky.ShootingStarFrame
import es.skyhours.app.sky.SkyRenderer
import es.skyhours.app.sky.SkyState
import kotlin.math.abs

/** A published image can itself be the starting point of a later fade. */
internal sealed interface WallpaperFrame {
    fun withoutShootingStars(): WallpaperFrame

    sealed interface Source : WallpaperFrame {
        override fun withoutShootingStars(): Source
    }

    data class Still(val state: SkyState, val options: RenderOptions, val motion: MotionFrame = MotionFrame()) : Source {
        override fun withoutShootingStars(): Still = copy(motion = motion.copy(shootingStars = ShootingStarFrame.EMPTY))
    }

    data class Blend(val from: Source, val to: Still, val progress: Float) : WallpaperFrame {
        override fun withoutShootingStars(): Blend = copy(from = from.withoutShootingStars(), to = to.withoutShootingStars())
    }

    fun draw(
        renderer: SkyRenderer, canvas: Canvas, width: Float, height: Float,
        context: SkyRenderer.DrawContext? = null, cacheGradient: Boolean = false,
    ) {
        when (this) {
            is Still -> (context ?: renderer.threadContext).draw(
                canvas, width, height, state, options, motion.animT, motion.shootingStars, motion.cloudT, cacheGradient,
            )
            is Blend -> renderer.drawCrossfade(canvas, width, height, progress,
                from = { from.draw(renderer, canvas, width, height, context) },
                to = { to.draw(renderer, canvas, width, height, context) },
            )
        }
    }

    fun looksLike(other: Still): Boolean = when (this) {
        is Still -> UnlockFade.sameImage(this, other)
        is Blend -> to.looksLike(other) && from.looksLike(other)
    }

    fun flatten(): Source = when (this) {
        is Source -> this
        is Blend -> if (progress < 0.5f) from else to
    }

    companion object {
        fun blend(from: Source, to: Still, progress: Float): WallpaperFrame = when {
            progress * 255f < 0.5f -> from
            progress * 255f >= 254.5f -> to
            else -> Blend(from, to, progress)
        }
    }
}

/**
 * The fade when the screen is unlocked: if the last frame is more than a minute old, the sky it
 * showed melts into the current one in about a second instead of jumping. The rules live here,
 * free of Android, so they can be tested on the JVM.
 */
internal object UnlockFade {
    const val DURATION_MS = 1000L

    /** A frame younger than this needs no fade (the sky has hardly moved). */
    const val MIN_AGE_MS = 60_000L

    /** At most one drawn frame per this many ms: ~60 frames in the second whatever the refresh rate. */
    const val MIN_FRAME_MS = 16L

    /**
     * Fade if movement is allowed, the last frame is old and the two skies look different.
     * Skip a drop over 0.25 in mean sRGB luminance: noon to midnight jumps, while
     * nearby dusk and night palettes still fade. A blend uses its visible weighted brightness.
     */
    fun worthFading(allowed: Boolean, lastFrameAgeMs: Long, previous: WallpaperFrame, current: WallpaperFrame.Still): Boolean =
        allowed && lastFrameAgeMs > MIN_AGE_MS && !previous.looksLike(current) &&
            brightness(previous) - brightness(current) <= 0.25f

    /**
     * Back on screen after more than a minute with a visibly different sky and no fade to show it
     * (a drop over 0.25, the switch off, system animations off, Battery Saver...): the old image must
     * not be seen at all, so the current sky is drawn at once, before the engine is told it is visible.
     */
    fun jumpsOnWake(fadeAllowed: Boolean, lastFrameAgeMs: Long, previous: WallpaperFrame, current: WallpaperFrame.Still): Boolean =
        lastFrameAgeMs > MIN_AGE_MS && !previous.looksLike(current) && !worthFading(fadeAllowed, lastFrameAgeMs, previous, current)

    internal fun brightness(frame: WallpaperFrame): Float = when (frame) {
        is WallpaperFrame.Still -> {
            val stops = frame.state.stops(frame.options.oledNight)
            stops.asList().chunked(3).map { (r, g, b) -> 0.2126f * r + 0.7152f * g + 0.0722f * b }.average().toFloat()
        }
        is WallpaperFrame.Blend -> brightness(frame.from) * (1f - frame.progress) + brightness(frame.to) * frame.progress
    }

    /** Eased progress 0..1 after [elapsedMs]. */
    fun progress(elapsedMs: Long): Float {
        val t = (elapsedMs.toFloat() / DURATION_MS).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    fun sameImage(left: WallpaperFrame.Still, right: WallpaperFrame.Still): Boolean {
        val a = left.state
        val b = right.state
        if (left.options.oledNight != right.options.oledNight) return false
        val leftStops = a.stops(left.options.oledNight)
        val rightStops = b.stops(right.options.oledNight)
        if (leftStops.indices.any { abs(leftStops[it] - rightStops[it]) > 1f / 255 }) return false
        val leftGrain = if (left.options.grain) left.options.grainSigma else 0f
        val rightGrain = if (right.options.grain) right.options.grainSigma else 0f
        if (leftGrain != rightGrain || (leftGrain > 0f &&
                a.usesOledColors(left.options.oledNight) != b.usesOledColors(right.options.oledNight))
        ) return false

        return left.motion.shootingStars == right.motion.shootingStars &&
            left.options.clouds == right.options.clouds &&
            left.motion.cloudT == right.motion.cloudT &&
            sameDayMoon(left, right) &&
            sameLayer(visible(a.starsOpacity, left.options.stars), visible(b.starsOpacity, right.options.stars)) {
                left.motion.animT == right.motion.animT
            } &&
            sameLayer(visible(a.sunOpacity, left.options.sunMoon), visible(b.sunOpacity, right.options.sunMoon)) {
                left.motion.animT == right.motion.animT &&
                    abs(a.sunElevation - b.sunElevation) < 0.25f && abs(a.sunX - b.sunX) < 0.002f &&
                    abs(a.sunWarmth - b.sunWarmth) < WARMTH_STEP
            } &&
            sameLayer(visible(a.moonOpacity, left.options.sunMoon), visible(b.moonOpacity, right.options.sunMoon)) {
                val aLit = a.moon.illumination >= NEW_MOON_ILLUMINATION
                val bLit = b.moon.illumination >= NEW_MOON_ILLUMINATION
                abs(a.moon.illumination - b.moon.illumination) < 0.01f &&
                    abs(a.moon.eclipse - b.moon.eclipse) < 0.01f &&
                    abs(a.moonX - b.moonX) < 0.002f && abs(a.moonY - b.moonY) < 0.002f &&
                    abs(a.moonWarmth - b.moonWarmth) < WARMTH_STEP &&
                    aLit == bLit && (!aLit || a.moon.litRight == b.moon.litRight &&
                        sameTilt(a.moon.tiltDegrees, b.moon.tiltDegrees) && left.motion.animT == right.motion.animT)
            }
    }

    private fun sameDayMoon(left: WallpaperFrame.Still, right: WallpaperFrame.Still): Boolean {
        val a = left.state.dayMoon?.takeIf { left.options.sunMoon && it.look.illumination >= NEW_MOON_ILLUMINATION }
        val b = right.state.dayMoon?.takeIf { right.options.sunMoon && it.look.illumination >= NEW_MOON_ILLUMINATION }
        return sameLayer(visible(a?.alpha ?: 0f, true), visible(b?.alpha ?: 0f, true)) {
            a != null && b != null && a.look.litRight == b.look.litRight &&
                sameTilt(a.look.tiltDegrees, b.look.tiltDegrees) &&
                abs(left.state.moonWarmth - right.state.moonWarmth) < WARMTH_STEP &&
                abs(a.look.illumination - b.look.illumination) < 0.01f &&
                abs(a.x - b.x) < 0.002f && abs(a.y - b.y) < 0.002f
        }
    }

    /** Warm tints and the moon's turn change slowly: below these steps the eye cannot tell the two frames apart. */
    private const val WARMTH_STEP = 0.02f
    private const val TILT_STEP_DEGREES = 1f

    private fun sameTilt(a: Float, b: Float): Boolean {
        val turn = ((a - b + 180f).mod(360f)) - 180f
        return abs(turn) < TILT_STEP_DEGREES
    }

    private fun visible(opacity: Float, enabled: Boolean) =
        if (enabled && opacity > MIN_LAYER_OPACITY) opacity else 0f

    private inline fun sameLayer(a: Float, b: Float, sameShape: () -> Boolean): Boolean {
        if (a == 0f || b == 0f) return a == b
        return abs(a - b) < 0.01f && sameShape()
    }
}

/**
 * Runs the unlock fade: asks for one frame callback at a time (Choreographer in the engine),
 * draws the eased progress at most every [UnlockFade.MIN_FRAME_MS], and tells when it is over.
 * [cancel] stops it for good (the screen went off, the surface is gone): nothing more is drawn
 * and [onFinished] is not called.
 */
internal class FadeRunner(
    /** Asks for one callback with the frame time in ms. */
    private val postFrame: ((Long) -> Unit) -> Unit,
    private val cancelFrame: () -> Unit,
    /** Draws one frame at progress 0..1; false when it could not (the next frame tries again). */
    private val drawFrame: (Float) -> Boolean,
    private val onFinished: () -> Unit,
    private val durationMs: Long = UnlockFade.DURATION_MS,
    private val minFrameMs: Long = UnlockFade.MIN_FRAME_MS,
) {
    var running = false
        private set
    private var startMs = 0L
    private var lastDrawMs = Long.MIN_VALUE
    private var frameIntervalMs = minFrameMs

    private val onFrame: (Long) -> Unit = { frameMs -> frame(frameMs) }

    fun start(nowMs: Long, frameIntervalMs: Long = minFrameMs) {
        if (running) cancelFrame()
        running = true
        startMs = nowMs
        this.frameIntervalMs = frameIntervalMs
        lastDrawMs = Long.MIN_VALUE
        postFrame(onFrame)
    }

    fun cancel() {
        if (!running) return
        running = false
        cancelFrame()
    }

    private fun frame(frameMs: Long) {
        if (!running) return
        val elapsed = frameMs - startMs
        val frameDue = lastDrawMs == Long.MIN_VALUE || frameMs - lastDrawMs >= frameIntervalMs
        if (elapsed >= durationMs) {
            if (!frameDue && frameIntervalMs > minFrameMs) {
                postFrame(onFrame)
                return
            }
            running = false
            onFinished()
            return
        }
        if (frameDue) {
            if (drawFrame(UnlockFade.progress(elapsed.coerceAtLeast(0L)))) lastDrawMs = frameMs
        }
        postFrame(onFrame)
    }
}
