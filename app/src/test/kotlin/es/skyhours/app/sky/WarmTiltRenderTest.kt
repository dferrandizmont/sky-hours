package es.skyhours.app.sky

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The warm horizon tint and the moon's tilt, rendered by the real [SkyRenderer] (still and live paths). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class WarmTiltRenderTest {
    private val palette = TestData.palette
    private val celestial = TestData.celestial
    private val renderer = SkyRenderer(celestial, palette.stops, TestData.skyEvents.appearance)
    private val midnight = SkySchedule.fixedState(celestial, palette.require("sky-2330"))
    private val sunrise = SkySchedule.fixedState(celestial, palette.require("sky-0647"))
    private val w = 360
    private val h = 800
    private val plain = RenderOptions(grain = false)
    private val bare = RenderOptions(grain = false, sunMoon = false)

    private fun render(state: SkyState, options: RenderOptions = plain, animT: Double? = null): Bitmap {
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        renderer.draw(Canvas(bmp), w.toFloat(), h.toFloat(), state, options, animT)
        return bmp
    }

    private fun luma(c: Int) = 0.2126 * Color.red(c) + 0.7152 * Color.green(c) + 0.0722 * Color.blue(c)

    private val radius = celestial.radiusW * w

    // ---- warm sun --------------------------------------------------------------------------------------------

    private fun sunCentre(state: SkyState, animT: Double?): Int {
        val y = state.sunY ?: celestial.sunY(state.sunElevation)
        val bmp = render(state, animT = animT)
        return bmp.getPixel((state.sunX * w).toInt(), (y * h).toInt())
    }

    @Test fun warmSunLeansTowardsAmberOnBothPaths() {
        for (animT in listOf<Double?>(null, 1.5)) {
            val cold = sunCentre(sunrise, animT)
            val warm = sunCentre(sunrise.copy(sunWarmth = 0.5f), animT)
            assertTrue("blue falls: $animT", Color.blue(warm) < Color.blue(cold) - 40)
            assertTrue("green falls a little: $animT", Color.green(warm) < Color.green(cold) - 10)
            assertTrue("red stays: $animT", Color.red(warm) >= Color.red(cold) - 4)
            val none = sunCentre(sunrise.copy(sunWarmth = 0f), animT)
            assertEquals(cold, none)
        }
    }

    private fun oklabL(c: Int): Double {
        fun lin(v: Int): Double = (v / 255.0).let { if (it <= 0.04045) it / 12.92 else Math.pow((it + 0.055) / 1.055, 2.4) }
        val r = lin(Color.red(c)); val g = lin(Color.green(c)); val b = lin(Color.blue(c))
        val l = Math.cbrt(0.4122214708 * r + 0.5363325363 * g + 0.0514459929 * b)
        val m = Math.cbrt(0.2119034982 * r + 0.6806995451 * g + 0.1073969566 * b)
        val s = Math.cbrt(0.0883024619 * r + 0.2817188376 * g + 0.6299787005 * b)
        return 100.0 * (0.2104542553 * l + 0.7936177850 * m - 0.0040720468 * s)
    }

    /** OKLab L (x100) of the sun disc minus the mean L of the ring at 1.2-1.5 radii, halo included. */
    private fun discLift(state: SkyState): Double {
        val bmp = render(state)
        val cx = state.sunX * w
        val cy = (state.sunY ?: celestial.sunY(state.sunElevation)) * h
        val disc = oklabL(bmp.getPixel(cx.toInt(), cy.toInt()))
        var sum = 0.0
        var n = 0
        for (rr in listOf(1.2f, 1.35f, 1.5f)) for (a in 0 until 360 step 10) {
            val x = (cx + rr * radius * Math.cos(Math.toRadians(a.toDouble()))).toInt()
            val y = (cy + rr * radius * Math.sin(Math.toRadians(a.toDouble()))).toInt()
            if (x in 0 until w && y in 0 until h) { sum += oklabL(bmp.getPixel(x, y)); n++ }
        }
        return disc - sum / n
    }

    @Test fun theGoldSunIsClearlyLighterThanItsSurroundings() {
        val madrid = ZoneId.of("Europe/Madrid")
        val sydney = ZoneId.of("Australia/Sydney")
        val madridConfig = ScheduleConfig(mode = SkyMode.Auto(ScheduleKind.SUN), latitude = 40.4168, longitude = -3.7038, cityZone = madrid)
        val sydneyConfig = ScheduleConfig(mode = SkyMode.Auto(ScheduleKind.SUN), latitude = -33.8688, longitude = 151.2093, cityZone = sydney)
        val dec21 = Solar.day(LocalDate.of(2026, 12, 21), 40.4168, -3.7038, madrid)
        val dec11 = LocalDate.of(2026, 12, 11)
        val scenes = listOf(
            Triple("sunrise", madridConfig to madrid, SkySchedule.civilInstant(LocalDate.of(2026, 12, 21), madrid, dec21.sunrise!!)),
            Triple("sunrise+25", madridConfig to madrid, SkySchedule.civilInstant(LocalDate.of(2026, 12, 21), madrid, dec21.sunrise!! + 25.0)),
            Triple("sunset-25", madridConfig to madrid, SkySchedule.civilInstant(LocalDate.of(2026, 12, 21), madrid, dec21.sunset!! - 25.0)),
            Triple("sunset", madridConfig to madrid, SkySchedule.civilInstant(LocalDate.of(2026, 12, 21), madrid, dec21.sunset!!)),
            Triple("crescent-day", madridConfig to madrid,
                SkySchedule.civilInstant(dec11, madrid, Solar.day(dec11, 40.4168, -3.7038, madrid).sunset!! - 12.0)),
            Triple("sydney", sydneyConfig to sydney,
                SkySchedule.civilInstant(dec11, sydney, Solar.day(dec11, -33.8688, 151.2093, sydney).sunset!! - 5.0)),
        )
        for ((name, place, instant) in scenes) {
            val warm = SkySchedule.resolveAt(palette, celestial, place.first, instant, place.second)
            assertTrue("$name is warm", warm.sunWarmth > 0.05f)
            val lift = discLift(warm)
            println("DELTA_L $name ${"%.1f".format(lift)} (white ${"%.1f".format(discLift(warm.copy(sunWarmth = 0f)))})")
            assertTrue("$name: the disc is only $lift lighter than its surroundings", lift >= 6.0)
        }
    }

    @Test fun warmSunHaloIsTintedToo() {
        val y = celestial.sunY(sunrise.sunElevation)
        val px = (sunrise.sunX * w + radius * 1.6f).toInt()
        val py = (y * h).toInt()
        val bareSky = render(sunrise, bare).getPixel(px, py)
        val cold = render(sunrise).getPixel(px, py)
        val warm = render(sunrise.copy(sunWarmth = 0.5f)).getPixel(px, py)
        assertTrue("the halo lightens the sky", luma(cold) > luma(bareSky))
        assertTrue("and warms it", Color.blue(warm) < Color.blue(cold))
    }

    // ---- warm moon -------------------------------------------------------------------------------------------

    @Test fun warmMoonLeansTowardsGold() {
        val look = MoonLook(0.9f, waxing = true)
        val cx = (celestial.moonX * w).toInt()
        val cy = (celestial.moonY * h).toInt()
        for (animT in listOf<Double?>(null, 2.0)) {
            val cold = render(midnight.withMoon(look), animT = animT).getPixel(cx, cy)
            val warm = render(midnight.withMoon(look).copy(moonWarmth = 0.55f), animT = animT).getPixel(cx, cy)
            assertTrue("blue falls: $animT", Color.blue(warm) < Color.blue(cold) - 20)
            assertTrue("red rises: $animT", Color.red(warm) > Color.red(cold))
        }
    }

    @Test fun oledTopStaysPureBlackWithWarmBodies() {
        val oled = RenderOptions(grain = false, oledNight = true)
        val state = midnight.copy(moonWarmth = 0.55f, sunWarmth = 0.5f, horizonGlow = 1f)
        for (animT in listOf<Double?>(null, 0.0)) {
            val bmp = render(state, oled, animT)
            for (x in listOf(0, w / 2, w - 1)) assertEquals(Color.BLACK, bmp.getPixel(x, 0))
        }
    }

    // ---- moon tilt: where the lit part lies -------------------------------------------------------------------

    /** Degrees clockwise from up of the lit part of the moon, from the pixels. */
    private fun litDirection(state: SkyState, animT: Double?): Double {
        val with = render(state, plain, animT)
        val without = render(state, bare, animT)
        val cx = (state.moonX * w).toInt()
        val cy = (state.moonY * h).toInt()
        var sx = 0.0
        var sy = 0.0
        val r = radius.toInt() + 2
        for (dy in -r..r) for (dx in -r..r) {
            if (hypot(dx.toDouble(), dy.toDouble()) > radius) continue
            val d = luma(with.getPixel(cx + dx, cy + dy)) - luma(without.getPixel(cx + dx, cy + dy))
            if (d <= 0) continue
            sx += dx * d
            sy += dy * d
        }
        return Math.toDegrees(atan2(sx, -sy))
    }

    private fun wrap(deg: Double) = ((deg + 180.0).mod(360.0)) - 180.0

    @Test fun tiltTurnsTheLitPartLikeTheCanvas() {
        for (animT in listOf<Double?>(null, 3.0)) {
            val crescent = midnight.withMoon(MoonLook(0.4f, waxing = true))
            val upright = litDirection(crescent, animT)
            assertEquals("upright, lit on the right ($animT)", 90.0, upright, 3.0)
            for (tilt in listOf(-135f, -60f, 25f, 90f, 170f)) {
                val turned = litDirection(crescent.withMoon(crescent.moon.copy(tiltDegrees = tilt)), animT)
                assertEquals("tilt $tilt ($animT)", 0.0, wrap(upright + tilt - turned), 6.0)
            }
            val waning = midnight.withMoon(MoonLook(0.4f, waxing = false))
            assertEquals(-90.0, litDirection(waning, animT), 3.0)
            assertEquals(0.0, wrap(-90.0 + 40.0 - litDirection(waning.withMoon(waning.moon.copy(tiltDegrees = 40f)), animT)), 4.0)
        }
    }

    @Test fun anEarthshineOnlyNewMoonDoesNotMoveWithTheTilt() {
        val look = MoonLook(0.0f, waxing = true)
        val a = render(midnight.withMoon(look))
        val b = render(midnight.withMoon(look.copy(tiltDegrees = 77f)))
        var worst = 0
        for (y in 0 until h) for (x in 0 until w) {
            val p = a.getPixel(x, y)
            val q = b.getPixel(x, y)
            worst = maxOf(worst, abs(Color.red(p) - Color.red(q)), abs(Color.green(p) - Color.green(q)), abs(Color.blue(p) - Color.blue(q)))
        }
        assertTrue("a round disc turned is the same disc (worst $worst)", worst <= 6)
    }

    @Test fun realMoonAtDuskInMadridIsRotatedComparedWithFixedState() {
        val zone = ZoneId.of("Europe/Madrid")
        val config = ScheduleConfig(
            mode = SkyMode.Auto(ScheduleKind.SUN), latitude = 40.4168, longitude = -3.7038, cityZone = zone,
        )
        val instant = SkySchedule.civilInstant(LocalDate.of(2026, 12, 13), zone, 19 * 60.0)
        val real = SkySchedule.resolveAt(palette, celestial, config, instant, zone)
        assertTrue("the moon is up", real.moonOpacity > 0.9f)
        val tilt = real.moon.tiltDegrees
        assertTrue("tilted: $tilt", abs(tilt) > 20f)
        val upright = SkySchedule.fixedState(celestial, palette.require("sky-2330")).copy(
            moon = real.moon.copy(tiltDegrees = 0f), moonX = real.moonX, moonY = real.moonY, moonOpacity = real.moonOpacity,
        )
        for (animT in listOf<Double?>(null, 1.0)) {
            val flat = litDirection(upright, animT)
            val turned = litDirection(upright.copy(moon = real.moon), animT)
            assertEquals("direction after the tilt ($animT)", 0.0, wrap(flat + tilt - turned), 4.0)
            assertTrue("really rotated ($animT)", abs(wrap(turned - flat)) > 15.0)
        }
        // And fixedState keeps the vertical look: the lit part is exactly to one side.
        val still = SkySchedule.fixedState(celestial, palette.require("sky-2330"))
        assertEquals(90.0, litDirection(still, null), 3.0)
    }

    @Test fun dayMoonFollowsTheTilt() {
        val noon = SkySchedule.fixedState(celestial, palette.require("sky-1204"))
        fun day(tilt: Float) = noon.copy(dayMoon = DayMoonState(0.4f, 0.4f, 0.18f, MoonLook(0.5f, waxing = true, tiltDegrees = tilt)))
        val a = render(day(0f))
        val b = render(day(90f))
        assertTrue("the rotated day moon looks different", !a.sameAs(b))
        // Lit on the right turned 180 degrees equals lit on the left, up to the soft maria.
        val flipped = render(noon.copy(dayMoon = DayMoonState(0.4f, 0.4f, 0.18f, MoonLook(0.5f, waxing = false))))
        val turned = render(day(180f))
        var worst = 0
        for (y in 0 until h step 3) for (x in 0 until w step 3) {
            val p = flipped.getPixel(x, y)
            val q = turned.getPixel(x, y)
            worst = maxOf(worst, abs(Color.red(p) - Color.red(q)), abs(Color.blue(p) - Color.blue(q)))
        }
        assertTrue("worst channel difference $worst", worst <= 40)
    }

    // ---- no extra work for a tilt ------------------------------------------------------------------------------

    @Test fun tiltAndWarmthAddNoSpritesOrBitmaps() {
        val base = midnight.withMoon(MoonLook(0.4f, waxing = true))
        val context = renderer.threadContext
        renderer.acquireLiveGradients() // as the wallpaper does: the sky gradient is cached while it is live
        render(base, animT = 0.0)
        val before = context.bodyBuilds
        val gradients = renderer.gradientBuilds
        for (tilt in listOf(10f, 55f, -80f, 130f)) {
            render(base.withMoon(base.moon.copy(tiltDegrees = tilt)).copy(moonWarmth = tilt.coerceAtLeast(0f) / 200f), animT = 0.0)
        }
        assertEquals("one sprite serves every angle", before, context.bodyBuilds)
        assertEquals("the sky gradient is not rebuilt", gradients, renderer.gradientBuilds)
        renderer.releaseLiveGradients()
    }
}
