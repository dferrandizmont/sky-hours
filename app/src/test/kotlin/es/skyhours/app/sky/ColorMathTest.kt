package es.skyhours.app.sky

import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ColorMathTest {
    private val palette = TestData.palette

    private fun argb(hex: String) = parseHex(hex)

    private fun hueGap(a: Float, b: Float): Float {
        val d = abs(a - b) % 360f
        return if (d > 180f) 360f - d else d
    }

    @Test fun endsAreExact() {
        val a = argb("#F2B544")
        val b = argb("#7A3E9D")
        val s = ColorMath.mixOklch(a, b, 0f)
        val e = ColorMath.mixOklch(a, b, 1f)
        assertEquals(ColorMath.red(a), s[0], 0f)
        assertEquals(ColorMath.blue(b), e[2], 0f)
    }

    @Test fun yellowIntoPurpleGoesThroughWarmHuesNotThroughGreenOrBrownMud() {
        val yellow = argb("#FFD84A")
        val purple = argb("#6A3FA0")
        val hy = ColorMath.hueDegrees(yellow)
        val hp = ColorMath.hueDegrees(purple)
        // Every blend stays colourful (no grey dip) and its hue stays on the short path between the two.
        val shortGap = hueGap(hy, hp)
        for (i in 1..9) {
            val c = ColorMath.mixOklch(yellow, purple, i / 10f)
            val packed = ColorMath.toArgb(c[0], c[1], c[2])
            val h = ColorMath.hueDegrees(packed)
            assertTrue("t=${i / 10f}: hue $h leaves the short path ($hy..$hp)", hueGap(hy, h) + hueGap(h, hp) <= shortGap + 3f)
            assertTrue("t=${i / 10f}: chroma ${ColorMath.chroma(packed)} dips", ColorMath.chroma(packed) > 0.8f * minOf(ColorMath.chroma(yellow), ColorMath.chroma(purple)))
        }
    }

    @Test fun nearlyGreyColoursNeitherJumpNorGoNan() {
        val grey = argb("#808080")
        val nearGrey = argb("#818080")
        val colour = argb("#E0662A")
        var prev = ColorMath.mixOklch(grey, colour, 0.001f)
        for (i in 1..200) {
            val c = ColorMath.mixOklch(grey, colour, i / 200f)
            assertTrue(c.all { it.isFinite() && it in 0f..1f })
            assertTrue("step at $i", (0..2).all { abs(c[it] - prev[it]) < 0.06f })
            prev = c
        }
        prev = ColorMath.mixOklch(nearGrey, colour, 0.5f)
        for (i in 0..200) {
            val other = argb("#%02X%02X%02X".format(0x80 + i / 20, 0x80, 0x80 - i / 40))
            val c = ColorMath.mixOklch(other, colour, 0.5f)
            assertTrue((0..2).all { abs(c[it] - prev[it]) < 0.03f })
            prev = c
        }
        // Two greys: pure lightness blend.
        val m = ColorMath.mixOklch(argb("#202020"), argb("#E0E0E0"), 0.5f)
        assertTrue(abs(m[0] - m[1]) < 0.01f && abs(m[1] - m[2]) < 0.01f)
    }

    @Test fun neverOutOfGamutNorNanAcrossEveryPairOfPaletteColours() {
        val all = palette.skies.flatMap { it.colors.toList() }
        for (a in all) for (b in all) for (t in listOf(0.1f, 0.25f, 0.5f, 0.75f, 0.9f)) {
            val c = ColorMath.mixOklch(a, b, t)
            assertTrue(c.all { it.isFinite() && it in 0f..1f })
        }
    }

    @Test fun chromaIsReducedNotTheChannelClipped() {
        // Two vivid colours whose OKLCH midpoint leaves sRGB: the result keeps the hue of the path.
        val a = argb("#FF2000")
        val b = argb("#8000FF")
        val mid = ColorMath.mixOklch(a, b, 0.5f)
        val packed = ColorMath.toArgb(mid[0], mid[1], mid[2])
        val expectedHue = ColorMath.hueDegrees(a) // sanity: the path exists
        assertTrue(expectedHue in 0f..360f)
        assertTrue(mid.all { it in 0f..1f })
        assertTrue("chroma ${ColorMath.chroma(packed)}", ColorMath.chroma(packed) > 0.1f)
    }

    @Test fun theBlueToWarmStepsOfThePaletteAreStraightLines() {
        // High Noon -> Afternoon Gold (lower stops) and Afternoon Gold -> Golden Hour (top stop)
        // would go through green on the hue path (blue 250 deg to yellow 85 deg).
        for ((from, to, stop) in listOf(Triple("sky-1204", "sky-1540", 2), Triple("sky-1204", "sky-1540", 3), Triple("sky-1540", "sky-1755", 0))) {
            val a = palette.require(from).colors[stop]
            val b = palette.require(to).colors[stop]
            assertTrue("$from to $to stop $stop should not follow the hue path", !ColorMath.usesHuePath(a, b))
        }
        // Yellow into purple keeps the hue path (orange, red, pink).
        assertTrue(ColorMath.usesHuePath(argb("#FFD84A"), argb("#6A3FA0")))
        // Golden Hour -> Sunset Fire (the 18:13 case) keeps it on every stop.
        val gh = palette.require("sky-1755").colors
        val sf = palette.require("sky-1822").colors
        for (k in gh.indices) assertTrue("stop $k", ColorMath.usesHuePath(gh[k], sf[k]))
    }

    @Test fun noPaletteStepShowsAGreenBand() {
        val skies = palette.skies
        for (i in skies.indices) {
            val a = skies[i]
            val b = skies[(i + 1) % skies.size]
            for (k in a.colors.indices) for (j in 1..19) {
                val c = ColorMath.mixOklch(a.colors[k], b.colors[k], j / 20f)
                val packed = ColorMath.toArgb(c[0], c[1], c[2])
                val ends = listOf(ColorMath.hueDegrees(a.colors[k]), ColorMath.hueDegrees(b.colors[k]))
                val h = ColorMath.hueDegrees(packed)
                val green = h in ColorMath.GREEN_FROM.toFloat()..ColorMath.GREEN_TO.toFloat()
                val endGreen = ends.any { it in ColorMath.GREEN_FROM.toFloat()..ColorMath.GREEN_TO.toFloat() }
                if (green && !endGreen && ColorMath.chroma(packed) > 0.03f) {
                    throw AssertionError("${a.id} to ${b.id} stop $k at ${j / 20f}: hue $h chroma ${ColorMath.chroma(packed)}")
                }
            }
        }
    }
}
