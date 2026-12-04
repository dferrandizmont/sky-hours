package es.skyhours.app.sky

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.hypot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class StarsTest {
    private val palette = TestData.palette
    private val celestial = TestData.celestial
    private val stars = celestial.stars
    private val renderer = SkyRenderer(celestial)
    private val w = 540
    private val h = 1200

    private fun render(state: SkyState, options: RenderOptions, renderer: SkyRenderer = this.renderer): Bitmap {
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        renderer.draw(Canvas(bmp), w.toFloat(), h.toFloat(), state, options)
        return bmp
    }

    private fun fixed(id: String) = SkySchedule.fixedState(celestial, palette.require(id))

    /** Number of pixels that differ between two bitmaps within rows [y0, y1). */
    private fun differing(a: Bitmap, b: Bitmap, y0: Int = 0, y1: Int = h): Int {
        var n = 0
        for (y in y0 until y1) for (x in 0 until w) if (a.getPixel(x, y) != b.getPixel(x, y)) n++
        return n
    }

    // ---- the table -------------------------------------------------------------------------------

    @Test fun theFieldIsDiscreteDeterministicAndKeepsAwayFromTheMoon() {
        assertEquals(120, stars.size)
        val cx = celestial.moonX
        val cy = celestial.moonY
        for (i in 0 until stars.size) {
            assertTrue(stars.x[i] in 0f..1f && stars.y[i] in 0f..1f)
            assertTrue(stars.alpha[i] in 0.3f..1f)
            // distances in pixels of a 1280 x 2856 frame
            val d = hypot((stars.x[i] - cx) * 1280.0, (stars.y[i] - cy) * 2856.0)
            assertTrue("star $i inside the moon's halo", d > 3.0 * celestial.radiusW * 1280)
        }
        // the same file always gives the same field (no random numbers at run time)
        val again = Celestial.parse(File("src/main/assets/celestial.json").readText()).stars
        assertTrue(again.x.contentEquals(stars.x) && again.y.contentEquals(stars.y) && again.alpha.contentEquals(stars.alpha))
        // a few are brighter and bigger than the rest
        val big = (0 until stars.size).count { stars.radiusW[it] > 0.0011f }
        assertTrue("some bigger stars: $big", big in 3..30)
    }

    @Test fun theStrengthFollowsTheSunBelowMinusSix() {
        assertEquals(0f, stars.strength(0f), 0f)
        assertEquals(0f, stars.strength(-6f), 1e-6f)
        assertEquals(1f, stars.strength(-12f), 1e-6f)
        assertEquals(1f, stars.strength(-50f), 0f)
        var last = 0f
        var e = -6f
        while (e >= -12f) { val s = stars.strength(e); assertTrue(s >= last); last = s; e -= 0.25f }
        assertTrue(stars.strength(-9f) in 0.3f..0.7f)
    }

    @Test fun skiesGetTheirStarsFromTheirSunElevation() {
        assertEquals(1f, fixed("sky-2330").starsOpacity, 0f)
        assertEquals(1f, fixed("sky-0458").starsOpacity, 0f)
        assertEquals(0f, fixed("sky-0612").starsOpacity, 1e-6f)
        for (id in listOf("sky-1204", "sky-0830", "sky-1540", "sky-1755", "sky-0647", "sky-1822")) assertEquals(id, 0f, fixed(id).starsOpacity, 0f)
        assertTrue(fixed("sky-1848").starsOpacity in 0.05f..0.6f)
        // appear gradually after Dusk Violet and are complete before midnight; gone again by Blue Hour (06:12)
        fun at(h: Int, m: Int) = SkySchedule.resolve(palette, celestial, ScheduleConfig(), LocalDate.of(2026, 6, 1), ZoneId.of("Europe/Madrid"), h * 60.0 + m)
        var last = -1f
        for (min in 18 * 60 + 48..23 * 60 + 30 step 15) {
            val s = SkySchedule.resolve(palette, celestial, ScheduleConfig(), LocalDate.of(2026, 6, 1), ZoneId.of("Europe/Madrid"), min.toDouble()).starsOpacity
            assertTrue("stars never go out while it gets darker ($min): $s < $last", s >= last - 1e-6f)
            last = s
        }
        assertEquals(1f, at(23, 30).starsOpacity, 0f)
        assertEquals(0f, at(12, 0).starsOpacity, 0f)
        assertEquals(0f, at(6, 12).starsOpacity, 1e-6f)
    }

    // ---- the render ------------------------------------------------------------------------------

    @Test fun nightShowsStarsAndDayShowsNone() {
        val night = fixed("sky-2330")
        val withStars = render(night, RenderOptions(grain = false, sunMoon = false))
        val without = render(night, RenderOptions(grain = false, sunMoon = false, stars = false))
        val n = differing(withStars, without)
        println("stars: ${stars.size} in the table, $n pixels differ at night (${w}x$h)")
        assertTrue("stars drawn: $n pixels", n in 100..3000)
        val noon = fixed("sky-1204")
        assertEquals(0, differing(render(noon, RenderOptions(grain = false)), render(noon, RenderOptions(grain = false, stars = false))))
    }

    @Test fun starsDoNotTwinkleAndAreTheSameEveryFrame() {
        val night = fixed("sky-2330")
        val a = render(night, RenderOptions())
        val b = render(night, RenderOptions())
        assertTrue(a.sameAs(b))
    }

    @Test fun noStarOnABrightHorizon() {
        // Dusk Violet: dark violet on top, a bright peach horizon below. Stars only in the dark part.
        val dusk = SkyState(palette.require("sky-1848"), palette.require("sky-1848"), 0f, -52f, 0f, 0f, MoonLook.CRESCENT, 1f)
        val on = render(dusk, RenderOptions(grain = false, sunMoon = false))
        val off = render(dusk, RenderOptions(grain = false, sunMoon = false, stars = false))
        assertEquals("nothing in the bottom fifth", 0, differing(on, off, h * 4 / 5, h))
        assertTrue("something in the top third", differing(on, off, 0, h / 3) > 20)
    }

    @Test fun theMoonAndItsHaloCoverTheStars() {
        val configuration = JSONObject(File("src/main/assets/celestial.json").readText())
        val haloX = celestial.moonX + 1.5f * celestial.radiusW
        configuration.getJSONObject("stars").apply {
            put("color", "#FFFFFF")
            put("list", JSONArray().apply {
                for (x in listOf(celestial.moonX, haloX)) {
                    put(JSONArray(listOf(x, celestial.moonY, 0.006, 1.0)))
                }
            })
        }
        val rendererWithStars = SkyRenderer(Celestial.parse(configuration.toString()))
        val night = fixed("sky-2330").withMoon(MoonLook(1f, true))
        val both = render(night, RenderOptions(grain = false), rendererWithStars)
        val moonOnly = render(night, RenderOptions(grain = false, stars = false), rendererWithStars)
        val starsOnly = render(night, RenderOptions(grain = false, sunMoon = false), rendererWithStars)
        val cx = (celestial.moonX * w).toInt()
        val cy = (celestial.moonY * h).toInt()
        val hx = (haloX * w).toInt()
        assertEquals(Color.WHITE, starsOnly.getPixel(cx, cy))
        assertEquals(Color.WHITE, starsOnly.getPixel(hx, cy))
        assertEquals(moonOnly.getPixel(cx, cy), both.getPixel(cx, cy))
        val haloStar = Color.red(both.getPixel(hx, cy))
        assertTrue("halo dims the star but leaves it visible", haloStar in (Color.red(moonOnly.getPixel(hx, cy)) + 1)..254)
    }

    @Test fun writesNightPreviews() {
        val out = File("build/preview/stars").apply { mkdirs() }
        for (id in listOf("sky-0458", "sky-1848", "sky-2330")) {
            val bmp = render(fixed(id), RenderOptions())
            File(out, "$id.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }
}
