package es.skyhours.app.sky

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import java.io.File
import kotlin.math.abs
import kotlin.math.hypot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The moon with its phase, rendered by the real [SkyRenderer] over Midnight; PNGs in app/build/preview/moon. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class MoonRenderTest {
    private val palette = TestData.palette
    private val celestial = TestData.celestial
    private val renderer = SkyRenderer(celestial, palette.stops, TestData.skyEvents.appearance)
    private val out = File("build/preview/moon").apply { mkdirs() }
    private val midnight = SkySchedule.fixedState(celestial, palette.require("sky-2330"))
    private val w = 360
    private val h = 800
    private val cx = celestial.moonX * w
    private val cy = celestial.moonY * h
    private val radius = celestial.radiusW * w

    /** The whole frame (only for the PNGs). */
    private fun render(
        look: MoonLook, options: RenderOptions = RenderOptions(grain = false), state: SkyState = midnight,
    ): Bitmap {
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        renderer.draw(Canvas(bmp), w.toFloat(), h.toFloat(), state.withMoon(look), options)
        return bmp
    }

    // The measurements only need the moon's surroundings: a small bitmap with the canvas moved to
    // the moon, so each render is cheap (the frame is the same, just clipped).
    private val half = (radius * 6).toInt()
    private val mx = half.toDouble()
    private val my = half.toDouble()

    private fun crop(look: MoonLook, options: RenderOptions = RenderOptions(grain = false)): Bitmap {
        val bmp = Bitmap.createBitmap(2 * half, 2 * half, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.translate(half - cx, half - cy)
        renderer.draw(canvas, w.toFloat(), h.toFloat(), midnight.withMoon(look), options)
        return bmp
    }

    private fun luma(c: Int) = 0.2126 * Color.red(c) + 0.7152 * Color.green(c) + 0.0722 * Color.blue(c)

    /** Sum over the disc of how far each pixel is from the bare sky, split left and right of the centre. */
    private fun lit(bmp: Bitmap, bare: Bitmap): Pair<Double, Double> = try {
        litOf(bmp, bare)
    } finally {
        bmp.recycle()
    }

    private fun litOf(bmp: Bitmap, bare: Bitmap): Pair<Double, Double> {
        var left = 0.0
        var right = 0.0
        val r = radius.toInt() + 2
        for (y in -r..r) for (x in -r..r) {
            if (hypot(x.toDouble(), y.toDouble()) > radius) continue
            val px = half + x
            val py = half + y
            val d = luma(bmp.getPixel(px, py)) - luma(bare.getPixel(px, py))
            if (x < 0) left += d else right += d
        }
        return left to right
    }

    private val bare by lazy { crop(MoonLook(0f, true), RenderOptions(sunMoon = false, grain = false)) }

    @Test fun writesThePhasesToPreviewMoon() {
        val looks = listOf(
            "new" to MoonLook(0.0f, true),
            "thin-crescent" to MoonLook(0.06f, true),
            "first-quarter" to MoonLook(0.5f, true),
            "gibbous" to MoonLook(0.82f, true),
            "full" to MoonLook(1.0f, true),
            "waning" to MoonLook(0.35f, false),
        )
        val tw = w
        val th = h
        val sheet = Bitmap.createBitmap(tw * looks.size + 10 * (looks.size + 1), th + 20, Bitmap.Config.ARGB_8888)
        val sc = Canvas(sheet)
        sc.drawColor(Color.rgb(18, 18, 20))
        looks.forEachIndexed { i, (name, look) ->
            val bmp = render(look, RenderOptions(grain = true))
            File(out, "midnight-$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            // a crop of the moon, enlarged, next to the full frame scaled down
            val zoom = crop(look, RenderOptions(grain = true))
            File(out, "crop-$name.png").outputStream().use { zoom.compress(Bitmap.CompressFormat.PNG, 100, it) }
            sc.drawBitmap(bmp, null, android.graphics.Rect(10 + i * (tw + 10), 10, 10 + i * (tw + 10) + tw, 10 + th), null)
            zoom.recycle()
            bmp.recycle()
        }
        File(out, "phases.png").outputStream().use { sheet.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun newMoonIsOnlyAFaintDiscWithoutHalo() {
        val bmp = crop(MoonLook(0.0299f, true))
        // beyond the disc the sky is untouched: no halo at 1.5 R and 3 R
        for (f in listOf(1.5, 3.0)) {
            val px = (half + f * radius).toInt()
            val py = half
            val diff = abs(luma(bmp.getPixel(px, py)) - luma(bare.getPixel(px, py)))
            assertTrue("halo at ${f}R: $diff", diff < 0.6)
        }
        // inside, a faint disc: brighter than the sky but nowhere near the lit moon
        val inside = luma(bmp.getPixel(half, half)) - luma(bare.getPixel(half, half))
        val full = crop(MoonLook(1f, true))
        val fullInside = luma(full.getPixel(half, half)) - luma(bare.getPixel(half, half))
        println("moon: new-moon disc +${"%.1f".format(inside)} levels, full-moon disc +${"%.1f".format(fullInside)}")
        assertTrue("faint disc visible: $inside", inside in 4.0..30.0)
        assertTrue("much fainter than the full moon", inside < fullInside * 0.2)
        assertTrue("earthshine has no lit side", bmp.sameAs(crop(MoonLook(0.0299f, false))))
    }

    @Test fun theLitPartAndHaloStartAtThreePercent() {
        val below = crop(MoonLook(0.0299f, true))
        val boundary = crop(MoonLook(0.03f, true))
        assertTrue("the terminator has a lit side", !boundary.sameAs(crop(MoonLook(0.03f, false))))
        val x = (half + 1.25 * radius).toInt()
        assertTrue("the halo begins at the boundary", luma(boundary.getPixel(x, half)) > luma(below.getPixel(x, half)))
    }

    @Test fun fullMoonHasHaloAndAllTheDiscLit() {
        val bmp = crop(MoonLook(1f, true))
        val halo = luma(bmp.getPixel((half + 2 * radius).toInt(), half)) - luma(bare.getPixel((half + 2 * radius).toInt(), half))
        assertTrue("halo at 2R: $halo", halo > 3.0)
        val (l, r) = lit(bmp, bare)
        assertTrue("both halves lit: $l $r", l > 0 && r > 0 && abs(l - r) / (l + r) < 0.03)
    }

    @Test fun eclipseMakesTheDiscDarkerAndRedderAndDimsItsHalo() {
        val full = MoonLook(1f, true)
        val normal = crop(full)
        val eclipsed = crop(full.copy(eclipse = 1f))
        val centre = normal.getPixel(half, half)
        val copper = eclipsed.getPixel(half, half)
        assertTrue(luma(copper) < luma(centre))
        assertTrue(Color.red(copper) - Color.blue(copper) > Color.red(centre) - Color.blue(centre))
        val haloX = (half + 2 * radius).toInt()
        assertTrue(luma(eclipsed.getPixel(haloX, half)) < luma(normal.getPixel(haloX, half)))
        normal.recycle()
        eclipsed.recycle()
    }

    @Test fun meteorIsDeterministicAndLeavesTheBottomHalfUnchanged() {
        val look = midnight.moon
        val seed = midnight.copy(meteorSeed = 1234)
        val a = render(look, state = seed)
        val b = render(look, state = seed)
        val still = render(look)
        assertTrue(a.sameAs(b))
        assertTrue(!a.sameAs(still))
        for (y in h / 2 until h) for (x in 0 until w) {
            assertEquals(still.getPixel(x, y), a.getPixel(x, y))
        }
        val starsOff = RenderOptions(stars = false, grain = false)
        val disabled = render(look, options = starsOff, state = seed)
        val disabledStill = render(look, options = starsOff)
        assertTrue(disabled.sameAs(disabledStill))
        listOf(a, b, still, disabled, disabledStill).forEach { it.recycle() }
    }

    @Test fun waxingIsLitOnTheRightWaningOnTheLeftAndTheSouthMirrors() {
        val waxing = lit(crop(MoonLook(0.3f, waxing = true, north = true)), bare)
        assertTrue("north waxing lights the right: $waxing", waxing.second > waxing.first * 3)
        val waning = lit(crop(MoonLook(0.3f, waxing = false, north = true)), bare)
        assertTrue("north waning lights the left: $waning", waning.first > waning.second * 3)
        val southWaxing = lit(crop(MoonLook(0.3f, waxing = true, north = false)), bare)
        assertTrue("south waxing lights the left: $southWaxing", southWaxing.first > southWaxing.second * 3)
        val southWaning = lit(crop(MoonLook(0.3f, waxing = false, north = false)), bare)
        assertTrue("south waning lights the right: $southWaning", southWaning.second > southWaning.first * 3)
    }

    @Test fun litAreaFollowsTheIlluminationAndIsContinuous() {
        // brightness added over the disc, as a fraction of the full moon's
        val fullBmp = crop(MoonLook(1f, true))
        val (fl, fr) = lit(fullBmp, bare)
        val fullSum = fl + fr
        var last = -1.0
        var maxStep = 0.0
        var k = 0.0f
        while (k <= 1.0001f) {
            val (a, b) = lit(crop(MoonLook(k.coerceAtMost(1f), true)), bare)
            val sum = a + b
            if (last >= 0) maxStep = maxOf(maxStep, abs(sum - last) / fullSum)
            if (abs(k - 0.5f) < 0.001f || abs(k - 0.25f) < 0.001f || abs(k - 0.75f) < 0.001f) {
                val frac = sum / fullSum
                println("moon: illumination $k lights ${"%.3f".format(frac)} of the full-moon disc")
                // the lit part plus the earthshine floor on the whole disc: k + (1 - k) * earthshine
                assertEquals("lit area at $k", k + (1.0 - k) * celestial.earthshineAlpha, frac, 0.04)
            }
            last = sum
            k += 0.05f
        }
        println("moon: largest jump of the lit area between illumination steps of 0.05 = ${"%.3f".format(maxStep)} of the full disc")
        assertTrue("continuous: $maxStep", maxStep < 0.08)
    }

    @Test fun noSunMoonOptionDrawsNoMoon() {
        val bmp = crop(MoonLook(1f, true), RenderOptions(sunMoon = false, grain = false))
        for (dx in -2..2) assertEquals(bare.getPixel(half + dx, half), bmp.getPixel(half + dx, half))
    }

    @Test fun theDiscCenterFollowsThePositionInTheState() {
        val state = midnight.copy(moonX = 0.33f, moonY = 0.5f)
        val look = MoonLook(1f, true)
        val withoutMoon = render(look, RenderOptions(sunMoon = false, grain = false), state)
        val frame = render(look, state = state)
        assertEquals(celestial.moon.color, frame.getPixel((state.moonX * w).toInt(), (state.moonY * h).toInt()))
        assertEquals(withoutMoon.getPixel(cx.toInt(), cy.toInt()), frame.getPixel(cx.toInt(), cy.toInt()))
    }
}
