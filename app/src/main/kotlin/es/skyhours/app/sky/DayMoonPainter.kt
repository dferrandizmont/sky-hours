package es.skyhours.app.sky

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import java.nio.ByteBuffer
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.sqrt

/**
 * Draws the moon as seen in daylight: a pale, translucent presence the sky shows through, not a white shape on
 * top of it. Only the lit part is drawn (no dark disc, no earthshine, no halo), at an opacity of at most
 * [MAX_ALPHA]:
 * - the lit limb is crisp (a thin feather, like the night moon's edge) and the terminator is a soft, curved
 *   gradient along the same ellipse as `SkyRenderer.litPath`, so it is the same moon by night and by day;
 * - the light falls off gently from the limb to the terminator, which gives the disc some volume;
 * - a few fixed, soft darker patches (the maria) let more sky through; they are part of the cached mask, never
 *   per-frame noise;
 * - the colour leans towards the sky behind it when [draw] gets a `skyColor`, so it sits in a pink dawn, a blue
 *   noon or a red dusk instead of reading as a grey sticker.
 *
 * The two most recent alpha masks (one byte per pixel) cover both ends of a crossfade;
 * drawing a frame allocates nothing. Not thread safe.
 *
 * Integration:
 * ```
 * DayMoonPainter().draw(
 *     canvas, cx, cy, radius, illumination = 0.4f, litRight = true, alpha = 0.18f * fade,
 *     tiltDegrees = 25f, skyColor = skyColourBehindTheMoon,
 * )
 * ```
 */
class DayMoonPainter {
    private class Mask(val k: Float, val litRight: Boolean, val radius: Float, val bitmap: Bitmap) {
        fun matches(phase: Float, right: Boolean, r: Float) = k == phase && litRight == right && radius == r
    }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private var recent: Mask? = null
    private var previous: Mask? = null
    private var bytes = ByteArray(0)
    internal var maskBuilds = 0
        private set

    /**
     * Draws the lit part centred on ([cx], [cy]) with disc [radius] pixels. [illumination] is the lit fraction of
     * the disc, 0 (new) to 1 (full), and [litRight] says which side is lit before the tilt. [tiltDegrees] rotates the
     * whole moon clockwise around the centre (the lit limb pointing at the sun). [alpha] is the opacity of the
     * brightest point (the lit limb), clamped to [MAX_ALPHA]; use it for the fade with the lunar altitude: the rest
     * of the lit part is fainter. [color] is the (opaque) moon colour. [skyColor] is the (opaque) colour of the sky
     * behind the moon, towards which the moon colour leans ([SKY_TINT]); 0 (the default) means unknown and
     * leaves [color] as it is. Nothing is drawn at alpha 0 or in new moon.
     */
    fun draw(
        canvas: Canvas, cx: Float, cy: Float, radius: Float, illumination: Float, litRight: Boolean, alpha: Float,
        tiltDegrees: Float = 0f, color: Int = COLOR, skyColor: Int = 0,
    ) {
        val a = alpha.coerceIn(0f, MAX_ALPHA)
        val k = illumination.coerceIn(0f, 1f)
        if (a <= 0.001f || k < NEW_MOON_ILLUMINATION || radius <= 0f) return
        val current = recent
        val mask = if (current != null && current.matches(k, litRight, radius)) {
            current
        } else {
            val next = previous?.takeIf { it.matches(k, litRight, radius) } ?: buildMask(k, litRight, radius)
            previous = current
            recent = next
            next
        }
        val half = mask.bitmap.width / 2f
        paint.color = if (skyColor == 0) color or OPAQUE_MASK else tinted(color, skyColor)
        paint.alpha = (a * 255f + 0.5f).toInt()
        canvas.save()
        canvas.translate(cx, cy)
        canvas.rotate(tiltDegrees)
        canvas.drawBitmap(mask.bitmap, -half, -half, paint)
        canvas.restore()
    }

    private fun tinted(color: Int, sky: Int): Int {
        fun mix(shift: Int): Int {
            val c = (color shr shift) and 0xFF
            val s = (sky shr shift) and 0xFF
            return (c + (s - c) * SKY_TINT + 0.5f).toInt() shl shift
        }
        return OPAQUE_MASK or mix(16) or mix(8) or mix(0)
    }

    /**
     * The mask, 0 to 255, of how much moon there is at each pixel. In disc radii, with x towards the lit side: the
     * terminator is at x = -(2k - 1) sqrt(1 - y^2) and the limb at x = sqrt(1 - y^2).
     */
    private fun buildMask(k: Float, litRight: Boolean, r: Float): Mask {
        val feather = maxOf(r * LIMB_FEATHER, 1.2f)
        val pad = ceil(feather).toInt() + 1
        val size = 2 * (ceil(r).toInt() + pad)
        val half = size / 2f
        if (bytes.size != size * size) bytes = ByteArray(size * size)
        val side = if (litRight) 1f else -1f
        val cosI = 2f * k - 1f
        val sinI = 2f * sqrt(k * (1f - k))
        // The terminator's gradient: wide when seen side-on (quarter), gone at full, never wider than a thin crescent.
        val soft = maxOf(minOf(TERMINATOR_SOFT * sinI, 1.3f * k) + 0.02f, minOf(2.5f * feather / r, 1.3f * k))
        for (py in 0 until size) {
            val y = (py + 0.5f - half) / r
            val wy = sqrt(maxOf(1f - y * y, 0f))
            val terminator = -cosI * wy
            for (px in 0 until size) {
                val x = (px + 0.5f - half) / r
                val limb = ((1f - sqrt(x * x + y * y)) * r / feather + 0.5f).coerceIn(0f, 1f)
                var v = 0f
                if (limb > 0f) {
                    val into = x * side - terminator // how far into the lit part, 0 at the terminator
                    if (into > 0f) {
                        val span = maxOf(wy - terminator, 1e-3f)
                        val falloff = 1f - LIMB_TO_TERMINATOR * (1f - (into / span).coerceIn(0f, 1f))
                        v = limb * smooth(into / soft) * falloff * (1f - MARIA_DEPTH * maria(x, y))
                    }
                }
                bytes[py * size + px] = (v * 255f + 0.5f).toInt().toByte()
            }
        }
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ALPHA_8)
        bmp.copyPixelsFromBuffer(ByteBuffer.wrap(bytes))
        maskBuilds++
        return Mask(k, litRight, r, bmp)
    }

    private fun smooth(t: Float): Float {
        val c = t.coerceIn(0f, 1f)
        return c * c * (3f - 2f * c)
    }

    /** How much mare there is at a point of the disc (in radii, y down), 0 to 1: a handful of soft fixed patches. */
    private fun maria(x: Float, y: Float): Float {
        var m = 0f
        var i = 0
        while (i < MARIA.size) {
            val dx = (x - MARIA[i]) / MARIA[i + 2]
            val dy = (y - MARIA[i + 1]) / MARIA[i + 3]
            m += MARIA[i + 4] * exp(-(dx * dx + dy * dy))
            i += 5
        }
        return minOf(m, 1f)
    }

    companion object {
        /** The most opaque the daytime moon gets (at its lit limb). */
        const val MAX_ALPHA = 0.18f

        /** Cool, whitish; reads on light blue without turning grey or yellow. */
        const val COLOR = 0xFFEAF1FA.toInt()

        /** How far the moon colour leans towards the sky behind it. */
        const val SKY_TINT = 0.22f
        private const val OPAQUE_MASK = 0xFF000000.toInt()

        /** Feather of the lit limb, in disc radii (about the night moon's edge sigma). */
        private const val LIMB_FEATHER = 0.04f

        /** Width of the terminator's gradient at quarter, in disc radii. */
        private const val TERMINATOR_SOFT = 0.55f

        /** How much fainter the lit part is by the terminator than at the limb. */
        private const val LIMB_TO_TERMINATOR = 0.22f

        /** How much of the moon the darkest mare takes away. */
        private const val MARIA_DEPTH = 0.42f

        /** x, y, radius x, radius y, weight of each patch, as the moon is seen from mid northern latitudes. */
        private val MARIA = floatArrayOf(
            -0.56f, -0.06f, 0.24f, 0.38f, 0.85f, // Oceanus Procellarum
            -0.26f, -0.48f, 0.25f, 0.21f, 1.00f, // Mare Imbrium
            0.18f, -0.38f, 0.15f, 0.15f, 0.90f, // Mare Serenitatis
            0.38f, -0.08f, 0.20f, 0.17f, 0.95f, // Mare Tranquillitatis
            0.68f, -0.22f, 0.09f, 0.11f, 0.80f, // Mare Crisium
            0.56f, 0.18f, 0.11f, 0.16f, 0.70f, // Mare Fecunditatis
            -0.18f, 0.42f, 0.20f, 0.15f, 0.75f, // Mare Nubium
            -0.48f, 0.40f, 0.10f, 0.10f, 0.70f, // Mare Humorum
        )
    }
}
