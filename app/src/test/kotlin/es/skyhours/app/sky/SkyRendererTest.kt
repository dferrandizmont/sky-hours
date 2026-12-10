package es.skyhours.app.sky

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import javax.imageio.ImageIO
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Renders the real [SkyRenderer] on the JVM (Robolectric native graphics: real Skia, no device),
 * writes PNGs to app/build/preview and compares the ten skies with the Python wallpapers.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class SkyRendererTest {
    private val palette = TestData.palette
    private val celestial = TestData.celestial
    private val renderer = SkyRenderer(celestial, palette.stops)
    private val out = File("build/preview").apply { mkdirs() }

    private fun render(state: SkyState, w: Int, h: Int, options: RenderOptions = RenderOptions()): Bitmap {
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        renderer.draw(Canvas(bmp), w.toFloat(), h.toFloat(), state, options)
        return bmp
    }

    private fun save(bmp: Bitmap, name: String) {
        File(out, name).outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun at(hour: Int, minute: Int) = SkySchedule.resolve(
        palette, celestial, ScheduleConfig(), LocalDate.of(2026, 3, 20), ZoneId.of("Europe/Madrid"), hour * 60.0 + minute,
    )

    @Test fun rendersSixMomentsOfTheDay() {
        val times = listOf(5 to 30, 6 to 30, 12 to 0, 17 to 0, 18 to 35, 23 to 0)
        val w = 360
        val h = 800
        val sheet = Bitmap.createBitmap(w * times.size + 10 * (times.size + 1), h + 20, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(sheet)
        canvas.drawColor(Color.rgb(18, 18, 20))
        times.forEachIndexed { i, (hh, mm) ->
            val bmp = render(at(hh, mm), w, h)
            save(bmp, "%02d%02d.png".format(hh, mm))
            canvas.drawBitmap(bmp, (10 + i * (w + 10)).toFloat(), 10f, null)
        }
        save(sheet, "moments.png")
        // 12:00 is nearly High Noon: top is blue, sun near the top.
        val noon = render(at(12, 0), w, h, RenderOptions(grain = false))
        val top = noon.getPixel(5, 2)
        assertTrue("top of noon is blue: ${Integer.toHexString(top)}", Color.blue(top) > Color.red(top) + 60)
    }

    @Test fun grainIsMonochromeAndZeroMean() {
        val s = SkySchedule.fixedState(celestial, palette.require("sky-0830"))
        val flat = render(s, 256, 256, RenderOptions(grain = false, sunMoon = false))
        val grainy = render(s, 256, 256, RenderOptions(grain = true, sunMoon = false))
        var sum = 0.0
        var sum2 = 0.0
        var chroma = 0.0
        var n = 0
        for (y in 100 until 140) for (x in 0 until 256) {
            val a = flat.getPixel(x, y)
            val b = grainy.getPixel(x, y)
            val dr = Color.red(b) - Color.red(a)
            val dg = Color.green(b) - Color.green(a)
            val db = Color.blue(b) - Color.blue(a)
            sum += (dr + dg + db) / 3.0
            sum2 += (dr * dr + dg * dg + db * db) / 3.0
            chroma += abs(dr - dg) + abs(dg - db)
            n++
        }
        val mean = sum / n
        val rms = Math.sqrt(sum2 / n)
        println("grain: mean=$mean rms=$rms chroma=${chroma / n}")
        assertEquals("mean shift in levels", 0.0, mean, 0.35)
        assertTrue("grain rms $rms", rms in 0.9..1.9)
        // Same noise on the three channels (monochrome), apart from 8-bit rounding.
        assertTrue("chroma ${chroma / n}", chroma / n < 1.3)
    }

    @Test fun sunSinkingAcrossTheBottomEdgeIsStillDrawn() {
        val sky = palette.require("sky-1822")
        val w = 360
        val h = 800
        val straddling = SkySchedule.fixedState(celestial, sky).copy(sunElevation = -4f, sunOpacity = 1f)
        val on = render(straddling, w, h, RenderOptions(grain = false))
        val off = render(straddling, w, h, RenderOptions(sunMoon = false, grain = false))
        val x = (celestial.sunX * w).toInt()
        fun lift(px: Int, py: Int): Int {
            val p = on.getPixel(px, py)
            val q = off.getPixel(px, py)
            return abs(Color.red(p) - Color.red(q)) + abs(Color.green(p) - Color.green(q)) + abs(Color.blue(p) - Color.blue(q))
        }
        assertTrue("disc visible at the bottom edge: ${lift(x, h - 2)}", lift(x, h - 2) > 12)
        assertTrue("and nothing far from it: ${lift(8, h - 2)}", lift(8, h - 2) < 4)
        // Gone at Blue Hour: the sun is below the picture and not lit at all.
        val gone = SkySchedule.fixedState(celestial, palette.require("sky-0612")).copy(starsOpacity = 0f)
        val a = render(gone, w, h, RenderOptions(grain = false))
        val b = render(gone, w, h, RenderOptions(sunMoon = false, grain = false))
        assertTrue(a.sameAs(b))
    }

    @Test fun sunDiscIsCenteredOnTheStatesHorizontalPosition() {
        val w = 360
        val h = 800
        val state = SkySchedule.fixedState(celestial, palette.require("sky-1204"))
            .copy(sunX = celestial.sunArc.xRise.toFloat())
        val on = render(state, w, h, RenderOptions(grain = false))
        val off = render(state, w, h, RenderOptions(sunMoon = false, grain = false))
        val y = (celestial.sunY(state.sunElevation) * h).toInt()
        val x = (state.sunX * w).toInt()
        val referenceX = (celestial.sunX * w).toInt()
        assertTrue(Color.red(on.getPixel(x, y)) > Color.red(off.getPixel(x, y)) + 50)
        assertEquals(off.getPixel(referenceX, y), on.getPixel(referenceX, y))
    }

    @Test fun drawingFromSeveralThreadsGivesTheSameImage() {
        val state = at(18, 35)
        val w = 240
        val h = 520
        val reference = render(state, w, h)
        val results = java.util.concurrent.ConcurrentLinkedQueue<Bitmap>()
        val threads = List(4) {
            Thread { repeat(3) { results += render(at(18, 35), w, h) } }.also { it.start() }
        }
        threads.forEach { it.join() }
        assertEquals(12, results.size)
        for (bmp in results) assertTrue("concurrent render differs", bmp.sameAs(reference))
    }

    @Test fun reusedStripsDoNotChangeTheImage() {
        val state = at(7, 20)
        val first = render(state, 200, 400)
        val second = render(state, 200, 400) // second one comes from the strip cache
        assertTrue(first.sameAs(second))
    }

    @Test fun interpolatesTheMixedStopsDuringATransition() {
        val state = SkySchedule.fixedState(celestial, palette.require("sky-0612"))
            .copy(b = palette.require("sky-0647"), mix = 0.5f)
        val gradient = render(state, 8, 1000, RenderOptions(sunMoon = false, grain = false, stars = false))
        // Reference from the review's monotone cubic applied to the four mixed stops.
        val pixel = gradient.getPixel(4, 450)
        assertTrue("mixed gradient at row 450: ${Integer.toHexString(pixel)}",
            abs(Color.red(pixel) - 150) <= 1 && abs(Color.green(pixel) - 130) <= 1 && abs(Color.blue(pixel) - 188) <= 1)
    }

    /** The ten skies, rendered at the Pixel 10 Pro size, against the PNGs of tools/wallpapers. */
    @Test fun matchesTheGeneratorPngs() {
        val dir = File("../tools/wallpapers/output") // python tools/wallpapers/make_wallpapers.py
        if (!dir.isDirectory) println("Skipping PNG comparison: reference PNGs not on this machine ($dir)")
        assumeTrue("reference PNGs not on this machine", dir.isDirectory)
        val w = 1280
        val h = 2856
        val failures = mutableListOf<String>()
        for (sky in palette.skies) {
            val name = "%02d-%s-%s.png".format(sky.order, sky.time().replace(":", ""), sky.name.lowercase().replace(" ", "-"))
            val ref = ImageIO.read(File(dir, name))
            val mine = render(SkySchedule.fixedState(celestial, sky), w, h, RenderOptions(clouds = false))
            if (sky.id in setOf("sky-1204", "sky-1822", "sky-2330")) save(mine, "fixed-$name")
            var sum = 0.0
            var signed = 0.0
            var worstRegion = 0.0
            val px = IntArray(w)
            val rowDiff = DoubleArray(h)
            for (y in 0 until h) {
                mine.getPixels(px, 0, w, 0, y, w, 1)
                var rd = 0.0
                for (x in 0 until w) {
                    val r = ref.getRGB(x, y)
                    val m = px[x]
                    signed += (Color.red(m) + Color.green(m) + Color.blue(m) - ((r shr 16) and 255) - ((r shr 8) and 255) - (r and 255)) / 3.0
                    rd += (abs(Color.red(m) - ((r shr 16) and 255)) + abs(Color.green(m) - ((r shr 8) and 255)) + abs(Color.blue(m) - (r and 255))) / 3.0
                }
                rowDiff[y] = rd / w
                sum += rd
            }
            val mean = sum / (w.toDouble() * h)
            // Worst band of 100 rows (sun/moon are the likely culprits).
            for (y in 0 until h - 100 step 50) worstRegion = maxOf(worstRegion, rowDiff.slice(y until y + 100).average())
            println("png[$name]: mean abs diff = ${"%.2f".format(mean)} levels, signed = ${"%.2f".format(signed / (w.toDouble() * h))}, worst 100-row band = ${"%.2f".format(worstRegion)}")
            if (!(mean < 2.0)) failures += "$name mean diff $mean"
            if (!(worstRegion < 3.5)) failures += "$name worst band $worstRegion"
        }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    private fun Sky.time() = formatMinutes(minutes)
}
