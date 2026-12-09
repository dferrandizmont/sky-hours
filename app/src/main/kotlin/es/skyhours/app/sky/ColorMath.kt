package es.skyhours.app.sky

import kotlin.math.atan2
import kotlin.math.cbrt
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.sin

/**
 * sRGB <-> linear-light helpers. The vertical gradient of one sky is blended in linear light;
 * the fade from one sky to the next is blended in OKLCH ([mixOklch]).
 */
object ColorMath {
    fun srgbToLinear(c: Float): Float =
        if (c <= 0.04045f) c / 12.92f else ((c + 0.055f) / 1.055f).toDouble().pow(2.4).toFloat()

    fun linearToSrgb(c: Float): Float {
        val x = c.coerceIn(0f, 1f)
        return if (x <= 0.0031308f) x * 12.92f else (1.055 * x.toDouble().pow(1 / 2.4) - 0.055).toFloat()
    }

    fun red(c: Int) = ((c shr 16) and 0xFF) / 255f
    fun green(c: Int) = ((c shr 8) and 0xFF) / 255f
    fun blue(c: Int) = (c and 0xFF) / 255f

    internal fun toArgb(r: Float, g: Float, b: Float): Int {
        fun q(v: Float) = (v.coerceIn(0f, 1f) * 255f + 0.5f).toInt()
        return (0xFF shl 24) or (q(r) shl 16) or (q(g) shl 8) or q(b)
    }

    internal fun mixRgb(a: Int, b: Int, t: Float): Int = toArgb(
        red(a) + (red(b) - red(a)) * t,
        green(a) + (green(b) - green(a)) * t,
        blue(a) + (blue(b) - blue(a)) * t,
    )

    // ---- OKLab / OKLCH (Bjorn Ottosson) -----------------------------------------------------------

    /** (L, a, b) of linear-light sRGB. */
    private fun toOklab(r: Double, g: Double, b: Double): DoubleArray {
        val l = cbrt(0.4122214708 * r + 0.5363325363 * g + 0.0514459929 * b)
        val m = cbrt(0.2119034982 * r + 0.6806995451 * g + 0.1073969566 * b)
        val s = cbrt(0.0883024619 * r + 0.2817188376 * g + 0.6299787005 * b)
        return doubleArrayOf(
            0.2104542553 * l + 0.7936177850 * m - 0.0040720468 * s,
            1.9779984951 * l - 2.4285922050 * m + 0.4505937099 * s,
            0.0259040371 * l + 0.7827717662 * m - 0.8086757660 * s,
        )
    }

    /** Linear-light sRGB of (L, a, b); may fall outside 0..1. */
    private fun fromOklab(L: Double, a: Double, b: Double): DoubleArray {
        val l = (L + 0.3963377774 * a + 0.2158037573 * b).let { it * it * it }
        val m = (L - 0.1055613458 * a - 0.0638541728 * b).let { it * it * it }
        val s = (L - 0.0894841775 * a - 1.2914855480 * b).let { it * it * it }
        return doubleArrayOf(
            4.0767416621 * l - 3.3077115913 * m + 0.2309699292 * s,
            -1.2684380046 * l + 2.6097574011 * m - 0.3413193965 * s,
            -0.0041960863 * l - 0.7034186147 * m + 1.7076147010 * s,
        )
    }

    private fun inGamut(rgb: DoubleArray) = rgb.all { it >= -1e-6 && it <= 1.0 + 1e-6 }

    /**
     * Linear-light sRGB of (L, C, hue in radians). Out of gamut, the chroma is reduced (lightness
     * and hue kept) until the colour fits: never a clipped channel, which would shift the hue.
     */
    private fun fromOklch(L: Double, c: Double, h: Double): DoubleArray {
        val full = fromOklab(L, c * cos(h), c * sin(h))
        if (inGamut(full)) return full
        var lo = 0.0
        var hi = c
        repeat(24) {
            val mid = (lo + hi) / 2
            if (inGamut(fromOklab(L, mid * cos(h), mid * sin(h)))) lo = mid else hi = mid
        }
        return fromOklab(L, lo * cos(h), lo * sin(h))
    }

    /** Chroma (OKLCH) of an 0xFFRRGGBB colour. */
    internal fun chroma(c: Int): Float {
        val lab = toOklab(srgbToLinear(red(c)).toDouble(), srgbToLinear(green(c)).toDouble(), srgbToLinear(blue(c)).toDouble())
        return hypot(lab[1], lab[2]).toFloat()
    }

    /** Hue (OKLCH) in degrees 0..360 of an 0xFFRRGGBB colour. */
    internal fun hueDegrees(c: Int): Float {
        val lab = toOklab(srgbToLinear(red(c)).toDouble(), srgbToLinear(green(c)).toDouble(), srgbToLinear(blue(c)).toDouble())
        return ((Math.toDegrees(atan2(lab[2], lab[1])) + 360.0) % 360.0).toFloat()
    }

    /** OKLCH hues (degrees) of the green band: a fade whose short hue path crosses it is blended in OKLab instead. */
    const val GREEN_FROM = 110.0
    const val GREEN_TO = 200.0

    /** True when the short hue path from hue [ha] by [dh] (radians) passes through the green band. */
    private fun crossesGreen(ha: Double, dh: Double): Boolean {
        for (i in 0..48) {
            val deg = ((Math.toDegrees(ha + dh * i / 48.0) % 360.0) + 360.0) % 360.0
            if (deg in GREEN_FROM..GREEN_TO) return true
        }
        return false
    }

    /**
     * Whether the fade of [c1] into [c2] keeps the OKLCH hue path (false: it is a straight OKLab
     * line because the short hue path would cross the green band). It depends only on the pair of
     * colours, never on the position in the fade, so a fade never switches halfway.
     */
    internal fun usesHuePath(c1: Int, c2: Int): Boolean {
        val a = toOklab(srgbToLinear(red(c1)).toDouble(), srgbToLinear(green(c1)).toDouble(), srgbToLinear(blue(c1)).toDouble())
        val b = toOklab(srgbToLinear(red(c2)).toDouble(), srgbToLinear(green(c2)).toDouble(), srgbToLinear(blue(c2)).toDouble())
        val ha = atan2(a[2], a[1])
        var dh = atan2(b[2], b[1]) - ha
        while (dh > Math.PI) dh -= 2 * Math.PI
        while (dh <= -Math.PI) dh += 2 * Math.PI
        return !crossesGreen(ha, dh)
    }

    private const val GRAY_FROM = 0.01
    private const val GRAY_TO = 0.04

    /**
     * Fade of colour [c1] into [c2] by [t] (0..1) in OKLCH along the shortest hue path (or, if that
     * path crosses the green band, a straight OKLab line: see [usesHuePath]), as sRGB
     * [r, g, b] in 0..1. Lightness and chroma are blended linearly. When either colour is nearly
     * grey its hue is meaningless, so the blend moves smoothly to a straight OKLab line (the
     * weight depends on the lower chroma, so there is no jump). t = 0 and t = 1 give the colours
     * themselves, exactly.
     */
    fun mixOklch(c1: Int, c2: Int, t: Float): FloatArray {
        if (t <= 0f || c1 == c2) return floatArrayOf(red(c1), green(c1), blue(c1))
        if (t >= 1f) return floatArrayOf(red(c2), green(c2), blue(c2))
        val a = toOklab(srgbToLinear(red(c1)).toDouble(), srgbToLinear(green(c1)).toDouble(), srgbToLinear(blue(c1)).toDouble())
        val b = toOklab(srgbToLinear(red(c2)).toDouble(), srgbToLinear(green(c2)).toDouble(), srgbToLinear(blue(c2)).toDouble())
        val u = t.toDouble()
        val chromaA = hypot(a[1], a[2])
        val chromaB = hypot(b[1], b[2])
        val L = a[0] + (b[0] - a[0]) * u
        // Straight line in OKLab (no hue involved).
        val labA = a[1] + (b[1] - a[1]) * u
        val labB = a[2] + (b[2] - a[2]) * u
        val ha = atan2(a[2], a[1])
        var dh = atan2(b[2], b[1]) - ha
        while (dh > Math.PI) dh -= 2 * Math.PI
        while (dh <= -Math.PI) dh += 2 * Math.PI
        val k = if (crossesGreen(ha, dh)) 0.0
        else smoothstep(GRAY_FROM.toFloat(), GRAY_TO.toFloat(), minOf(chromaA, chromaB).toFloat()).toDouble()
        val rgb: DoubleArray
        if (k <= 0.0) {
            rgb = fromOklch(L, hypot(labA, labB), atan2(labB, labA))
        } else {
            val h = ha + dh * u
            val chroma = chromaA + (chromaB - chromaA) * u
            // Blend the hue-path colour with the straight OKLab one by k.
            val ax = chroma * cos(h) * k + labA * (1 - k)
            val bx = chroma * sin(h) * k + labB * (1 - k)
            rgb = fromOklch(L, hypot(ax, bx), atan2(bx, ax))
        }
        return floatArrayOf(
            linearToSrgb(rgb[0].coerceIn(0.0, 1.0).toFloat()),
            linearToSrgb(rgb[1].coerceIn(0.0, 1.0).toFloat()),
            linearToSrgb(rgb[2].coerceIn(0.0, 1.0).toFloat()),
        )
    }

    fun smoothstep(edge0: Float, edge1: Float, x: Float): Float {
        val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }
}
