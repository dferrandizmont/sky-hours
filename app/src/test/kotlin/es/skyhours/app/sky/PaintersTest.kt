package es.skyhours.app.sky

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import java.io.File
import kotlin.math.abs
import kotlin.math.hypot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The 1.2 painters on their own: [CloudPainter], [DayMoonPainter] and [MeteorPainter]. Besides the assertions, it
 * writes sample PNGs to app/build/preview/visuals (clouds over three skies, the day moon, a meteor) to look at.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class PaintersTest {
    private val palette = TestData.palette
    private val celestial = TestData.celestial
    private val renderer = SkyRenderer(celestial, palette.stops, TestData.skyEvents.appearance)
    private val out = File("build/preview/visuals").apply { mkdirs() }
    private val w = 360
    private val h = 800

    private fun sky(id: String): Bitmap {
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        renderer.draw(
            Canvas(bmp), w.toFloat(), h.toFloat(), SkySchedule.fixedState(celestial, palette.require(id)),
            RenderOptions(grain = false, sunMoon = false, stars = false),
        )
        return bmp
    }

    private fun black(): Bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { Canvas(it).drawColor(Color.BLACK) }

    /** A light tint from the sky's horizon colour, as the integration would derive it. */
    private fun tint(id: String): Int {
        val c = palette.require(id).colors.last()
        fun mix(v: Int) = (v + (255 - v) * 0.62f).toInt()
        return Color.rgb(mix(Color.red(c)), mix(Color.green(c)), mix(Color.blue(c)))
    }

    private val cloudsDay = listOf(
        CloudPainter.Cloud(0.30f, 0.20f, 0.85f, 0.15f, seed = 3),
        CloudPainter.Cloud(0.78f, 0.38f, 0.65f, 0.13f, seed = 9),
        CloudPainter.Cloud(0.20f, 0.62f, 0.55f, 0.14f, seed = 21),
    )

    private fun clouds(bmp: Bitmap, alphas: List<Float>, tint: Int, drift: Float = 0f) {
        val canvas = Canvas(bmp)
        val painter = CloudPainter()
        cloudsDay.forEachIndexed { i, c -> painter.draw(canvas, w.toFloat(), h.toFloat(), c, alphas[i], tint, drift) }
    }

    private fun save(bmp: Bitmap, name: String) = File(out, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }

    private fun contactSheet(vararg parts: Bitmap): Bitmap {
        val sheet = Bitmap.createBitmap(parts.sumOf { it.width } + 8 * (parts.size - 1), parts[0].height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(sheet)
        canvas.drawColor(Color.DKGRAY)
        var x = 0f
        for (p in parts) { canvas.drawBitmap(p, x, 0f, null); x += p.width + 8 }
        return sheet
    }

    // --- clouds ---

    @Test fun cloudAtAlphaZeroDrawsNothing() {
        val bare = sky("sky-1204")
        val withCloud = sky("sky-1204")
        clouds(withCloud, listOf(0f, 0f, 0f), Color.WHITE)
        assertTrue(bare.sameAs(withCloud))
    }

    @Test fun cloudsAreDeterministic() {
        val a = sky("sky-1204").also { clouds(it, listOf(0.07f, 0.06f, 0.05f), Color.WHITE, drift = 0.1f) }
        val b = sky("sky-1204").also { clouds(it, listOf(0.07f, 0.06f, 0.05f), Color.WHITE, drift = 0.1f) }
        assertTrue(a.sameAs(b))
        assertFalse(a.sameAs(sky("sky-1204")))
    }

    @Test fun cloudStaysFaint() {
        val bare = sky("sky-1204")
        val withCloud = sky("sky-1204").also { clouds(it, listOf(0.12f, 0.12f, 0.12f), Color.WHITE) }
        var maxDelta = 0
        for (y in 0 until h step 2) for (x in 0 until w step 2) {
            val p = bare.getPixel(x, y)
            val q = withCloud.getPixel(x, y)
            maxDelta = maxOf(maxDelta, abs(Color.red(p) - Color.red(q)), abs(Color.green(p) - Color.green(q)), abs(Color.blue(p) - Color.blue(q)))
        }
        assertTrue("a 12 % cloud changes a pixel by at most ~12 % of the range (was $maxDelta)", maxDelta in 1..40)
    }

    @Test fun cloudWrapsWithoutPopping() {
        // Fully off screen on the way out (drift just past the span) and back: no pixel changes on the frame it wraps.
        val painter = CloudPainter()
        val cloud = CloudPainter.Cloud(0.5f, 0.3f, 0.5f, 0.15f, seed = 1)
        fun frame(drift: Float) = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also {
            painter.draw(Canvas(it), w.toFloat(), h.toFloat(), cloud, 0.1f, Color.WHITE, drift)
        }
        // The layer reaches 0.325 w each side of the centre; the span is 1 + 0.65 = 1.65 w. Centre at 1.33 w: out; one span back: out.
        val a = frame(0.83f)
        val b = frame(0.83f - 1.65f)
        assertTrue(a.sameAs(b))
        assertTrue("both empty", (0 until h step 3).all { y -> (0 until w step 3).all { x -> a.getPixel(x, y) == 0 } })
    }

    // --- day moon ---

    private fun moon(
        bmp: Bitmap, k: Float, right: Boolean, alpha: Float, tilt: Float = 0f, r: Float = 30f, skyColor: Int = 0,
        painter: DayMoonPainter = DayMoonPainter(),
    ) = painter.draw(Canvas(bmp), w / 2f, h / 3f, r, k, right, alpha, tilt, skyColor = skyColor)

    /** Draws the moon over the sky colour found behind its centre, as the integration does. */
    private fun moonOnSky(bmp: Bitmap, x: Float, y: Float, r: Float, k: Float, right: Boolean, tilt: Float = 0f) =
        DayMoonPainter().draw(
            Canvas(bmp), x, y, r, k, right, DayMoonPainter.MAX_ALPHA, tilt, skyColor = bmp.getPixel(x.toInt(), y.toInt()),
        )

    private fun channels(c: Int) = intArrayOf(Color.red(c), Color.green(c), Color.blue(c))

    @Test fun dayMoonAtAlphaZeroOrNewDrawsNothing() {
        val bare = sky("sky-1204")
        val a = sky("sky-1204").also { moon(it, 0.5f, true, 0f) }
        val b = sky("sky-1204").also { moon(it, 0f, true, 0.18f) }
        assertTrue(bare.sameAs(a))
        assertTrue(bare.sameAs(b))
    }

    @Test fun dayMoonIsFaintDeterministicAndOnlyLitSide() {
        val bare = sky("sky-1204")
        val a = sky("sky-1204").also { moon(it, 0.5f, true, 1f) } // alpha clamps to 0.18
        val b = sky("sky-1204").also { moon(it, 0.5f, true, 1f) }
        assertTrue(a.sameAs(b))
        val cx = w / 2
        val cy = h / 3
        // First quarter: the right half changes, the left half and everything outside the disc do not.
        assertTrue(a.getPixel(cx + 15, cy) != bare.getPixel(cx + 15, cy))
        assertEquals(bare.getPixel(cx - 15, cy), a.getPixel(cx - 15, cy))
        assertEquals(bare.getPixel(cx + 36, cy), a.getPixel(cx + 36, cy)) // no halo
        // Never brighter than the 18 % blend, anywhere.
        val top = channels(DayMoonPainter.COLOR)
        for (y in cy - 34..cy + 34) for (x in cx - 34..cx + 34) {
            val base = channels(bare.getPixel(x, y))
            val got = channels(a.getPixel(x, y))
            for (i in 0..2) assertTrue(got[i] <= base[i] + (top[i] - base[i]).coerceAtLeast(0) * 0.19f + 1.5f)
        }
        // Tilt 180 moves the lit side to the left.
        val flipped = sky("sky-1204").also { moon(it, 0.5f, true, 1f, tilt = 180f) }
        assertEquals(bare.getPixel(cx + 15, cy), flipped.getPixel(cx + 15, cy))
        assertTrue(flipped.getPixel(cx - 15, cy) != bare.getPixel(cx - 15, cy))
    }

    @Test fun dayMoonHasACrispLimbAndASoftTerminator() {
        val bare = sky("sky-1204")
        val a = sky("sky-1204").also { moon(it, 0.5f, true, 1f, r = 60f) }
        val cx = w / 2
        val cy = h / 3
        fun lift(x: Int) = Color.red(a.getPixel(x, cy)) - Color.red(bare.getPixel(x, cy))
        // The light grows gradually from the terminator (the centre, at quarter) towards the limb...
        assertEquals(0, lift(cx - 2))
        assertTrue(lift(cx + 8) > 0)
        assertTrue(lift(cx + 8) < lift(cx + 20))
        assertTrue(lift(cx + 20) <= lift(cx + 52))
        // ...and stops within a few pixels at the limb.
        assertTrue(lift(cx + 55) > 0)
        assertEquals(0, lift(cx + 64))
    }

    @Test fun dayMoonMaskFollowsThePhaseAndLeansToTheSky() {
        // One painter reused across phases draws the same as a fresh one (the cached mask is rebuilt).
        val reused = DayMoonPainter()
        sky("sky-1204").also { moon(it, 0.3f, false, 0.18f, painter = reused) }
        val a = sky("sky-1204").also { moon(it, 0.8f, true, 0.18f, painter = reused) }
        val b = sky("sky-1204").also { moon(it, 0.8f, true, 0.18f) }
        assertTrue(a.sameAs(b))
        // Full moon: lit on both sides, with darker maria inside (the centre-left is fainter than the bright south).
        val bare = sky("sky-1204")
        val full = sky("sky-1204").also { moon(it, 1f, true, 0.18f) }
        val cx = w / 2
        val cy = h / 3
        fun lift(x: Int, y: Int) = Color.red(full.getPixel(x, y)) - Color.red(bare.getPixel(x, y))
        assertTrue(lift(cx - 20, cy) > 0 && lift(cx + 20, cy) > 0)
        assertTrue(lift(cx - 8, cy - 14) < lift(cx + 6, cy + 22))
        // Over a red sky the moon is warmer when it is told the sky colour.
        val red = 0xFFE04848.toInt()
        fun onRed(skyColor: Int) = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also {
            Canvas(it).drawColor(red)
            moon(it, 1f, true, 0.18f, skyColor = skyColor)
        }.getPixel(cx + 6, cy + 22)
        assertTrue(Color.blue(onRed(red)) < Color.blue(onRed(0)))
    }

    // --- meteor ---

    private val meteorArgs = floatArrayOf(60f, 100f, 0.8f, 0.6f) // origin, direction

    private fun meteor(bmp: Bitmap, p: Float, glow: Boolean) = MeteorPainter().draw(
        Canvas(bmp), meteorArgs[0], meteorArgs[1], meteorArgs[2], meteorArgs[3], travel = 400f, length = 110f,
        progress = p, widthPx = 3f, color = 0xFFFFF4E0.toInt(), alpha = 1f, glow = glow,
    )

    @Test fun meteorOutsideItsLifeDrawsNothing() {
        for (p in listOf(0f, 1f, -0.2f, 1.3f)) {
            val bmp = black().also { meteor(it, p, glow = false) }
            assertTrue(bmp.sameAs(black()))
        }
    }

    @Test fun meteorIsDeterministic() {
        val a = black().also { meteor(it, 0.4f, glow = false) }
        val b = black().also { meteor(it, 0.4f, glow = false) }
        assertTrue(a.sameAs(b))
        assertFalse(a.sameAs(black()))
    }

    @Test fun meteorOnOledLeavesEverythingOutsideTheTrailBlack() {
        for (p in listOf(0.1f, 0.3f, 0.5f, 0.8f, 0.95f)) {
            val bmp = black().also { meteor(it, p, glow = false) }
            val head = 400f * p
            val hx = meteorArgs[0] + meteorArgs[2] * head
            val hy = meteorArgs[1] + meteorArgs[3] * head
            var lit = 0
            for (y in 0 until h) for (x in 0 until w) {
                if (bmp.getPixel(x, y) == Color.BLACK) continue
                lit++
                // Distance from the pixel to the segment between the head and the farthest tail point.
                val tx = hx - meteorArgs[2] * 110f
                val ty = hy - meteorArgs[3] * 110f
                val t = (((x - tx) * (hx - tx) + (y - ty) * (hy - ty)) / (110f * 110f)).coerceIn(0f, 1f)
                val d = hypot(x - (tx + (hx - tx) * t), y - (ty + (hy - ty) * t))
                assertTrue("p=$p lit pixel ($x,$y) is $d px from the trail", d <= 3f * 0.6f + 3f)
            }
            assertTrue("p=$p draws something", lit > 4)
        }
    }

    // --- sample sheets for the eyes ---

    @Test fun writePreviews() {
        val ids = listOf("sky-0647", "sky-1204", "sky-1822")
        val cloudSheets = ids.map { id -> sky(id).also { clouds(it, listOf(0.10f, 0.07f, 0.09f), tint(id)) } }
        save(contactSheet(*cloudSheets.toTypedArray()), "clouds-three-skies")
        val noon = ids.map { id -> sky(id).also { clouds(it, listOf(0.12f, 0.12f, 0.12f), tint(id)) } }
        save(contactSheet(*noon.toTypedArray()), "clouds-max-alpha")

        val moons = ids.map { id ->
            sky(id).also {
                moonOnSky(it, 110f, 200f, 34f, 0.5f, true, tilt = 20f)
                moonOnSky(it, 250f, 420f, 34f, 0.18f, false, tilt = -30f)
                moonOnSky(it, 120f, 640f, 34f, 0.8f, true)
            }
        }
        save(contactSheet(*moons.toTypedArray()), "day-moon-three-skies")
        // Crescent, quarter, gibbous and full over the three skies, at phone size and enlarged.
        val phases = listOf(0.18f, 0.5f, 0.82f, 1f)
        val strips = ids.map { id ->
            sky(id).also { phases.forEachIndexed { i, k -> moonOnSky(it, 180f, 110f + i * 150f, 34f, k, true, tilt = 18f) } }
        }
        save(contactSheet(*strips.toTypedArray()), "day-moon-phases")
        val large = ids.map { id ->
            sky(id).also { phases.forEachIndexed { i, k -> moonOnSky(it, 180f, 110f + i * 190f, 84f, k, true, tilt = 18f) } }
        }
        save(contactSheet(*large.toTypedArray()), "day-moon-phases-large")

        val night = listOf(false to "sky-2330", true to "oled")
        val meteors = night.map { (oled, id) ->
            val base = if (id == "oled") black() else sky(id)
            val canvas = Canvas(base)
            val painter = MeteorPainter()
            listOf(0.12f, 0.3f, 0.5f, 0.7f, 0.9f).forEachIndexed { i, p ->
                painter.draw(canvas, 20f + i * 12f, 60f + i * 130f, 0.84f, 0.54f, 400f, 120f, p, 3f, 0xFFFFF4E0.toInt(), 1f, glow = !oled)
            }
            base
        }
        save(contactSheet(*meteors.toTypedArray()), "meteor-frames")
    }
}
