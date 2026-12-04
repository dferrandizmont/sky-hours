package es.skyhours.app.wallpaper

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.RectF
import es.skyhours.app.sky.MIN_LAYER_OPACITY
import es.skyhours.app.sky.NEW_MOON_ILLUMINATION
import es.skyhours.app.sky.RenderOptions
import es.skyhours.app.sky.SkyRenderer
import es.skyhours.app.sky.SkyState
import kotlin.math.abs

/** A published image can itself be the starting point of a later fade. */
internal sealed interface WallpaperFrame {
    sealed interface Source : WallpaperFrame
    data class Still(val state: SkyState, val options: RenderOptions) : Source
    class Snapshot(private val bitmap: Bitmap) : Source {
        fun draw(canvas: Canvas, width: Float, height: Float) {
            canvas.drawBitmap(bitmap, null, RectF(0f, 0f, width, height), null)
        }
    }

    data class Blend(val from: Source, val to: Still, val progress: Float) : WallpaperFrame

    fun draw(renderer: SkyRenderer, canvas: Canvas, width: Float, height: Float) {
        when (this) {
            is Still -> renderer.draw(canvas, width, height, state, options)
            is Snapshot -> draw(canvas, width, height)
            is Blend -> renderer.drawCrossfade(canvas, width, height, progress,
                from = { from.draw(renderer, canvas, width, height) },
                to = { to.draw(renderer, canvas, width, height) },
            )
        }
    }

    fun looksLike(other: Still): Boolean = when (this) {
        is Still -> UnlockFade.sameImage(this, other)
        is Snapshot -> false
        is Blend -> to.looksLike(other) && from.looksLike(other)
    }

    /** Rasterize a partial blend once before it becomes the source of another fade. */
    fun flatten(renderer: SkyRenderer, width: Int, height: Int): Source = when (this) {
        is Source -> this
        is Blend -> {
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            draw(renderer, Canvas(bitmap), width.toFloat(), height.toFloat())
            Snapshot(bitmap)
        }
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
     * Fade only if the setting is on, the system animations are on ("Remove animations" turns them
     * off), the last frame is older than [MIN_AGE_MS] and the two skies really look different.
     */
    fun worthFading(enabled: Boolean, animationsOn: Boolean, lastFrameAgeMs: Long, previous: WallpaperFrame?, current: WallpaperFrame.Still): Boolean =
        enabled && animationsOn && previous != null && lastFrameAgeMs > MIN_AGE_MS && !previous.looksLike(current)

    /** Eased progress 0..1 after [elapsedMs]. */
    fun progress(elapsedMs: Long): Float {
        val t = (elapsedMs.toFloat() / DURATION_MS).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    fun sameImage(left: WallpaperFrame.Still, right: WallpaperFrame.Still): Boolean {
        val a = left.state
        val b = right.state
        val leftStops = a.stops()
        val rightStops = b.stops()
        if (leftStops.indices.any { abs(leftStops[it] - rightStops[it]) > 1f / 255 }) return false
        val leftGrain = if (left.options.grain) left.options.grainSigma else 0f
        val rightGrain = if (right.options.grain) right.options.grainSigma else 0f
        if (leftGrain != rightGrain) return false

        return sameLayer(visible(a.starsOpacity, left.options.stars), visible(b.starsOpacity, right.options.stars)) { true } &&
            sameLayer(visible(a.sunOpacity, left.options.sunMoon), visible(b.sunOpacity, right.options.sunMoon)) {
                abs(a.sunElevation - b.sunElevation) < 0.25f
            } &&
            sameLayer(visible(a.moonOpacity, left.options.sunMoon), visible(b.moonOpacity, right.options.sunMoon)) {
                val aLit = a.moon.illumination >= NEW_MOON_ILLUMINATION
                val bLit = b.moon.illumination >= NEW_MOON_ILLUMINATION
                abs(a.moon.illumination - b.moon.illumination) < 0.01f &&
                    aLit == bLit && (!aLit || a.moon.litRight == b.moon.litRight)
            }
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

    private val onFrame: (Long) -> Unit = { frameMs -> frame(frameMs) }

    fun start(nowMs: Long) {
        if (running) cancelFrame()
        running = true
        startMs = nowMs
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
        if (elapsed >= durationMs) {
            running = false
            onFinished()
            return
        }
        if (lastDrawMs == Long.MIN_VALUE || frameMs - lastDrawMs >= minFrameMs) {
            if (drawFrame(UnlockFade.progress(elapsed.coerceAtLeast(0L)))) lastDrawMs = frameMs
        }
        postFrame(onFrame)
    }
}
