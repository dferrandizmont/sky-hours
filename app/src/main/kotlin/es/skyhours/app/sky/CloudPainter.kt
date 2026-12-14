package es.skyhours.app.sky

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.util.LruCache
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.random.Random

internal fun cloudLayerAlpha(alpha: Float): Int = (alpha.coerceIn(0f, 1f) * 255f + 0.5f).toInt()

/**
 * Draws one thin, translucent cirrus/stratus cloud: a string of flattened soft puffs along a slightly bent
 * spine, thicker in the middle and thinner at the ends, with feathered edges.
 *
 * The puffs are drawn opaque into one layer and the layer is composited with the cloud's alpha, so overlapping
 * puffs never build up blotches. Not thread safe (one instance per drawing thread / renderer); nothing is
 * allocated per frame while the tint and the cloud shape stay the same. Cost: one small layer and ~8 gradient circles.
 *
 * Integration:
 * ```
 * val painter = CloudPainter()
 * painter.draw(canvas, w, h, CloudPainter.Cloud(x = 0.25f, y = 0.30f, widthW = 0.7f, seed = 1), alpha = 0.07f,
 *     tint = skyTint, drift = minutesSinceStart * 0.04f)
 * ```
 */
class CloudPainter {
    /**
     * One cloud. [x] and [y] are the centre as fractions of the canvas width and height, before the drift;
     * [widthW] its length as a fraction of the canvas width; [aspect] its thickness over its length (0.12 to 0.2
     * reads as a fine cloud); [seed] fixes the shape (same seed, same cloud, always).
     */
    data class Cloud(val x: Float, val y: Float, val widthW: Float, val aspect: Float = 0.16f, val seed: Int = 0)

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val bounds = RectF()
    // One filter per end of a crossfade. Primitive keys avoid boxing in the draw loop.
    private val tintKeys = IntArray(2)
    private val tintFilters = arrayOfNulls<PorterDuffColorFilter>(tintKeys.size)
    private var nextTint = 0
    internal var tintFilterBuilds = 0
        private set
    private val shapes = LruCache<Int, FloatArray>(6)

    private val unitPuff: Shader = RadialGradient(
        0f, 0f, 1f,
        intArrayOf(
            Color.argb(255, 255, 255, 255), Color.argb(218, 255, 255, 255), Color.argb(128, 255, 255, 255),
            Color.argb(46, 255, 255, 255), Color.argb(10, 255, 255, 255), Color.argb(0, 255, 255, 255),
        ),
        floatArrayOf(0f, 0.2f, 0.45f, 0.7f, 0.9f, 1f),
        Shader.TileMode.CLAMP,
    )

    /**
     * Draws [cloud] on a canvas of [w] x [h] pixels. [alpha] is the opacity of the whole cloud (0.04 to 0.12 is the
     * design range; 0 or less draws nothing), [tint] the cloud colour (opaque, from the sky palette: a light
     * version of the horizon colour), and [drift] a horizontal offset in canvas widths. The cloud wraps around:
     * it leaves one side while fully out of view and comes back on the other, with no pop.
     */
    fun draw(canvas: Canvas, w: Float, h: Float, cloud: Cloud, alpha: Float, tint: Int, drift: Float = 0f) =
        draw(canvas, w, h, cloud.x, cloud.y, cloud.widthW, cloud.aspect, cloud.seed, alpha, tint, drift)

    /** Same as above with the cloud's numbers loose, so a renderer can draw a varying layout without allocating. */
    fun draw(
        canvas: Canvas, w: Float, h: Float, x: Float, y: Float, widthW: Float, aspect: Float, seed: Int,
        alpha: Float, tint: Int, drift: Float = 0f,
    ) {
        val layerAlpha = cloudLayerAlpha(alpha)
        if (layerAlpha == 0 || w <= 0f || h <= 0f) return
        val length = widthW * w
        val thick = length * aspect
        val halfLen = length * 0.5f
        // The wrap span is the canvas plus the layer on both sides, so the jump happens fully out of view.
        val reach = halfLen * 1.3f
        val span = w + 2f * reach
        val raw = (x + drift) * w + reach
        val cx = raw - floor(raw / span) * span - reach
        val cy = y * h
        bounds.set(cx - reach, cy - thick * 2.4f, cx + reach, cy + thick * 2.4f)
        if (bounds.right < 0f || bounds.left > w || bounds.bottom < 0f || bounds.top > h) return
        val puffs = shapes[seed] ?: shape(seed).also { shapes.put(seed, it) }

        paint.colorFilter = filterForTint(tint or OPAQUE)
        paint.shader = unitPuff
        paint.alpha = 255
        val layer = canvas.saveLayerAlpha(bounds, layerAlpha)
        for (i in 0 until PUFFS) {
            val px = puffs[i * STRIDE]
            val py = puffs[i * STRIDE + 1]
            val rx = puffs[i * STRIDE + 2]
            val ry = puffs[i * STRIDE + 3]
            paint.alpha = (puffs[i * STRIDE + 4] * 255f + 0.5f).toInt()
            canvas.save()
            canvas.translate(cx + px * halfLen, cy + py * thick)
            canvas.scale(rx * halfLen, max(ry * thick, 1f))
            canvas.drawCircle(0f, 0f, 1f, paint)
            canvas.restore()
        }
        canvas.restoreToCount(layer)
    }

    private fun filterForTint(tint: Int): PorterDuffColorFilter {
        val index = tintKeys.indexOf(tint)
        if (index >= 0) {
            nextTint = 1 - index
            return checkNotNull(tintFilters[index])
        }
        val filter = PorterDuffColorFilter(tint, PorterDuff.Mode.SRC_IN)
        tintFilterBuilds++
        tintKeys[nextTint] = tint
        tintFilters[nextTint] = filter
        nextTint = 1 - nextTint
        return filter
    }

    /**
     * Fills [puffs] for [seed], five numbers each: x along the spine (-1..1 of the half length), y in thicknesses,
     * the two radii (half lengths, thicknesses) and the strength. The first [BODY] puffs are the body of the cloud
     * (fat in the middle, thin at the ends); the rest are fainter streaks above and below it, like cirrus.
     */
    private fun shape(seed: Int): FloatArray {
        val puffs = FloatArray(PUFFS * STRIDE)
        fun set(i: Int, x: Float, y: Float, rx: Float, ry: Float, strength: Float) {
            puffs[i * STRIDE] = x
            puffs[i * STRIDE + 1] = y
            puffs[i * STRIDE + 2] = rx
            puffs[i * STRIDE + 3] = ry
            puffs[i * STRIDE + 4] = strength
        }
        val random = Random(seed * 7919L + 13)
        val bend = (random.nextFloat() - 0.5f) * 0.7f
        for (i in 0 until BODY) {
            val t = (i + 0.5f) / BODY * 2f - 1f
            val body = 1f - abs(t) * 0.78f
            set(
                i, t * 0.82f + (random.nextFloat() - 0.5f) * 0.1f,
                bend * (1f - t * t) + (random.nextFloat() - 0.5f) * 0.5f,
                (0.34f + random.nextFloat() * 0.2f) * (0.55f + 0.45f * body),
                (0.55f + random.nextFloat() * 0.35f) * body,
                0.85f + random.nextFloat() * 0.15f,
            )
        }
        for (j in 0 until PUFFS - BODY) {
            val side = if (j % 2 == 0) -1f else 1f
            set(
                BODY + j, (random.nextFloat() - 0.5f) * 0.9f + bend * 0.2f,
                side * (0.9f + random.nextFloat() * 0.7f), 0.3f + random.nextFloat() * 0.28f, 0.16f + random.nextFloat() * 0.1f,
                0.4f + random.nextFloat() * 0.25f,
            )
        }
        return puffs
    }

    private companion object {
        const val BODY = 8
        const val PUFFS = BODY + 3
        const val STRIDE = 5
        const val OPAQUE = 0xFF000000.toInt()
    }
}
