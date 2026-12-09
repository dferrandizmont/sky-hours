package es.skyhours.app.sky

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.RadialGradient
import android.graphics.Shader
import kotlin.math.atan2
import kotlin.math.hypot

/**
 * Draws one shooting star: a bright head and a tapered trail that thins and fades behind it, easing in and out so
 * it appears and disappears without a pop. Not thread safe; nothing is allocated per frame (the trail is a unit
 * shape scaled by the canvas, and the tint filter is cached).
 *
 * Pixels it touches: the trail (a thin tapered quad of at most [widthPx] x [length]) and the head dot. With
 * `glow = false` (OLED night) nothing else is painted, so the black stays black. With `glow = true` a small soft
 * glow around the head is added.
 *
 * Integration, from a trace with origin (ox, oy), unit direction (dx, dy) and `travel` pixels to cross:
 * ```
 * MeteorPainter().draw(canvas, ox, oy, dx, dy, travel, length = 0.14f * w, progress = p, widthPx = 2.5f, color = starColor, glow = !oled)
 * ```
 */
class MeteorPainter {
    private val trailPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val headPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var filter: ColorFilter? = null
    private var filterColor = 0

    /** Unit trail in a frame where the head is at the origin and the tail at x = 1: wide at the head, a point at the tail. */
    private val trail = Path().apply {
        moveTo(0f, -0.5f)
        quadTo(0.32f, -0.2f, 1f, 0f)
        quadTo(0.32f, 0.2f, 0f, 0.5f)
        close()
    }

    private val trailShader: Shader = LinearGradient(
        0f, 0f, 1f, 0f,
        intArrayOf(
            Color.argb(255, 255, 255, 255), Color.argb(150, 255, 255, 255), Color.argb(52, 255, 255, 255),
            Color.argb(10, 255, 255, 255), Color.argb(0, 255, 255, 255),
        ),
        floatArrayOf(0f, 0.18f, 0.5f, 0.82f, 1f),
        Shader.TileMode.CLAMP,
    )

    private val glowShader: Shader = RadialGradient(
        0f, 0f, 1f,
        intArrayOf(Color.argb(255, 255, 255, 255), Color.argb(60, 255, 255, 255), Color.argb(0, 255, 255, 255)),
        floatArrayOf(0f, 0.35f, 1f),
        Shader.TileMode.CLAMP,
    )

    /**
     * Draws the meteor that starts at ([originX], [originY]), moves along the unit direction ([dirX], [dirY]) and
     * crosses [travel] pixels while [progress] goes from 0 to 1 (progress outside 0-1, or an alpha of 0, draws
     * nothing). [length] is the trail length at its fullest, [widthPx] the width of the trail at the head (and the
     * diameter of the head dot), [color] the star colour (opaque) and [alpha] the peak opacity. The trail grows over
     * the first fifth of the path and shortens over the last third while the opacity eases in and out.
     */
    fun draw(
        canvas: Canvas, originX: Float, originY: Float, dirX: Float, dirY: Float, travel: Float, length: Float,
        progress: Float, widthPx: Float, color: Int = Color.WHITE, alpha: Float = 1f, glow: Boolean = false,
    ) {
        if (progress <= 0f || progress >= 1f || alpha <= 0f || length <= 0f || travel <= 0f) return
        val norm = hypot(dirX, dirY)
        if (norm <= 1e-6f) return
        val ux = dirX / norm
        val uy = dirY / norm

        val fadeIn = smooth(progress / 0.16f)
        val fadeOut = 1f - smooth((progress - 0.55f) / 0.45f)
        val envelope = alpha.coerceIn(0f, 1f) * fadeIn * fadeOut
        if (envelope <= 0.002f) return
        val grow = smooth(progress / 0.22f)
        val shrink = 1f - 0.45f * smooth((progress - 0.65f) / 0.35f)
        val headDistance = travel * progress
        val len = minOf(length * grow * shrink, headDistance).coerceAtLeast(widthPx)
        val hx = originX + ux * headDistance
        val hy = originY + uy * headDistance

        val rgb = color or 0xFF000000.toInt()
        if (filter == null || rgb != filterColor) {
            filter = PorterDuffColorFilter(rgb, PorterDuff.Mode.SRC_IN)
            filterColor = rgb
        }

        if (glow) {
            glowPaint.shader = glowShader
            glowPaint.colorFilter = filter
            glowPaint.alpha = (envelope * 0.35f * 255f + 0.5f).toInt()
            canvas.save()
            canvas.translate(hx, hy)
            canvas.scale(widthPx * 4f, widthPx * 4f)
            canvas.drawCircle(0f, 0f, 1f, glowPaint)
            canvas.restore()
        }

        trailPaint.shader = trailShader
        trailPaint.colorFilter = filter
        trailPaint.alpha = (envelope * 255f + 0.5f).toInt()
        canvas.save()
        canvas.translate(hx, hy)
        // The unit trail points to +x; turn it so +x is the direction opposite to the motion.
        canvas.rotate(Math.toDegrees(atan2(-uy, -ux).toDouble()).toFloat())
        canvas.scale(len, widthPx)
        canvas.drawPath(trail, trailPaint)
        canvas.restore()

        headPaint.colorFilter = null
        headPaint.color = rgb
        headPaint.alpha = (envelope * 255f + 0.5f).toInt()
        canvas.drawCircle(hx, hy, widthPx * 0.6f, headPaint)
    }

    private fun smooth(t: Float): Float {
        val c = t.coerceIn(0f, 1f)
        return c * c * (3f - 2f * c)
    }
}
