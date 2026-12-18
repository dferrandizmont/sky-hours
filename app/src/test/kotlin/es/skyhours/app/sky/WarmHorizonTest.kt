package es.skyhours.app.sky

import java.time.Instant
import kotlin.math.abs
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The warm sun and moon near the horizon (celestial.json "warm_horizon"). */
class WarmHorizonTest {
    private val palette = TestData.palette
    private val celestial = TestData.celestial
    private val warm = celestial.warm
    private val madrid = ZoneId.of("Europe/Madrid")
    private val sunConfig = ScheduleConfig(
        mode = SkyMode.Auto(ScheduleKind.SUN), latitude = 40.4168, longitude = -3.7038, cityZone = madrid,
    )

    private fun at(date: LocalDate, minutes: Double, config: ScheduleConfig = sunConfig, events: SkyEvents.Day? = null) =
        SkySchedule.resolveAt(palette, celestial, config, SkySchedule.civilInstant(date, madrid, minutes), madrid, events)

    // ---- the curve ---------------------------------------------------------------------------------------

    @Test fun curveIsFullAtTheHorizonAndGoneHighUp() {
        for (body in listOf(warm.sun, warm.moon)) {
            assertEquals(body.strength, body.weight(-10f), 1e-6f)
            assertEquals(body.strength, body.weight(0f), 1e-6f)
            assertEquals(body.strength, body.weight(body.fullBelow), 1e-6f)
            assertEquals(0f, body.weight(body.noneAbove), 1e-6f)
            assertEquals(0f, body.weight(45f), 0f)
            assertEquals(0f, body.weight(90f), 0f)
            assertEquals(0f, body.weight(Float.NaN), 0f)
            var last = Float.MAX_VALUE
            var a = -10f
            while (a <= 90f) {
                val w = body.weight(a)
                assertTrue("monotonic at $a", w <= last + 1e-6f)
                assertTrue(w in 0f..1f)
                last = w
                a += 0.25f
            }
        }
    }

    @Test fun sunIsLuminousGoldWithAShortRamp() {
        assertEquals(0.60f, warm.sun.strength, 1e-6f)
        assertEquals(0f, warm.sun.fullBelow, 0f)
        assertEquals(7f, warm.sun.noneAbove, 0f)
        assertTrue(warm.moon.strength <= 0.6f && warm.moon.noneAbove in 8f..14f)
        fun disc(altitude: Float) = ColorMath.mixRgb(celestial.sun.color, warm.sun.color, warm.sun.weight(altitude))
        fun rgb(c: Int) = Triple((ColorMath.red(c) * 255f + 0.5f).toInt(), (ColorMath.green(c) * 255f + 0.5f).toInt(), (ColorMath.blue(c) * 255f + 0.5f).toInt())
        fun near(a: Triple<Int, Int, Int>, r: Int, g: Int, b: Int) =
            abs(a.first - r) <= 3 && abs(a.second - g) <= 4 && abs(a.third - b) <= 4
        assertTrue("0 deg ${rgb(disc(0f))}", near(rgb(disc(0f)), 255, 228, 144))
        assertTrue("3 deg ${rgb(disc(3f))}", near(rgb(disc(3f)), 255, 237, 182))
        assertTrue("6 deg ${rgb(disc(6f))}", near(rgb(disc(6f)), 255, 250, 235))
        assertEquals(rgb(celestial.sun.color), rgb(disc(10f)))
    }

    // ---- the real-sun schedule ----------------------------------------------------------------------------

    @Test fun sunIsWarmAtSunriseAndSunsetAndPlainAtNoon() {
        for (date in listOf(LocalDate.of(2026, 12, 21), LocalDate.of(2026, 6, 21))) {
            val day = Solar.day(date, sunConfig.latitude!!, sunConfig.longitude!!, madrid)
            for (minutes in listOf(day.sunrise!!, day.sunset!!)) {
                assertEquals("horizon $date", warm.sun.strength, at(date, minutes).sunWarmth, 0.02f)
            }
            assertEquals(0f, at(date, day.noonMinutes).sunWarmth, 0f)
        }
    }

    @Test fun sunWarmthFollowsTheRealElevationAndFadesAsItRises() {
        val date = LocalDate.of(2026, 12, 21)
        val day = Solar.day(date, sunConfig.latitude!!, sunConfig.longitude!!, madrid)
        var last = Float.MAX_VALUE
        for (step in 0..80) {
            val state = at(date, day.sunrise!! + step * 3.0)
            assertTrue("never rises again", state.sunWarmth <= last + 1e-6f)
            last = state.sunWarmth
        }
        assertEquals(0f, last, 0f)
    }

    @Test fun originalAndCustomSchedulesUseThePaletteElevation() {
        val original = ScheduleConfig()
        val sunrise = SkySchedule.resolve(palette, celestial, original, LocalDate.of(2026, 3, 20), madrid, 6 * 60 + 47.0)
        assertEquals(warm.sun.weight(sunrise.sunElevation), sunrise.sunWarmth, 1e-6f)
        assertTrue(sunrise.sunWarmth > 0.2f)
        val noon = SkySchedule.resolve(palette, celestial, original, LocalDate.of(2026, 3, 20), madrid, 12 * 60 + 4.0)
        assertEquals(0f, noon.sunWarmth, 0f)
    }

    // ---- no warmth in a fixed sky, a still image or without a real place -----------------------------------

    @Test fun fixedSkiesAndStillImagesAreNeverWarm() {
        for (sky in palette.skies) {
            val state = SkySchedule.fixedState(celestial, sky)
            assertEquals(sky.id, 0f, state.sunWarmth, 0f)
            assertEquals(sky.id, 0f, state.moonWarmth, 0f)
            assertEquals(0f, state.moon.tiltDegrees, 0f)
        }
        val fixed = sunConfig.copy(mode = SkyMode.Fixed("sky-0647"))
        val date = LocalDate.of(2026, 12, 21)
        val day = Solar.day(date, sunConfig.latitude!!, sunConfig.longitude!!, madrid)
        for (minutes in listOf(day.sunrise!!, day.sunset!!, 22 * 60.0)) {
            val state = at(date, minutes, fixed)
            assertEquals(0f, state.sunWarmth, 0f)
            assertEquals(0f, state.moonWarmth, 0f)
            assertEquals(0f, state.moon.tiltDegrees, 0f)
        }
    }

    @Test fun moonIsOnlyWarmWithTheRealMoon() {
        val rise = firstMoonrise(sunConfig, LocalDate.of(2026, 12, 20))
        val real = SkySchedule.resolveAt(palette, celestial, sunConfig, rise.plusSeconds(120), madrid)
        assertTrue(real.moonWarmth > 0.4f)
        val off = SkySchedule.resolveAt(palette, celestial, sunConfig.copy(moonReal = false), rise.plusSeconds(120), madrid)
        assertEquals(0f, off.moonWarmth, 0f)
        assertEquals(0f, off.moon.tiltDegrees, 0f)
    }

    // ---- the moon ---------------------------------------------------------------------------------------------

    @Test fun moonIsWarmNearTheHorizonAndPlainWhenHigh() {
        val rise = firstMoonrise(sunConfig, LocalDate.of(2026, 12, 20))
        var last = Float.MAX_VALUE
        var step = 0
        while (step <= 8 * 3600) {
            val state = SkySchedule.resolveAt(palette, celestial, sunConfig, rise.plusSeconds(step.toLong()), madrid)
            assertTrue(state.moonWarmth <= last + 1e-6f || step == 0)
            last = state.moonWarmth
            step += 600
        }
        assertEquals(0f, last, 0f)
        val atRise = SkySchedule.resolveAt(palette, celestial, sunConfig, rise.plusSeconds(60), madrid)
        assertEquals(warm.moon.strength, atRise.moonWarmth, 0.03f)
    }

    @Test fun eclipseColourWinsOverTheWarmTint() {
        val rise = firstMoonrise(sunConfig, LocalDate.of(2026, 12, 20))
        val moment = rise.plusSeconds(300)
        val plain = SkySchedule.resolveAt(palette, celestial, sunConfig, moment, madrid)
        assertTrue(plain.moonWarmth > 0.3f)
        // A total eclipse at its maximum while the moon is still low.
        val total = SkyEvents.LunarEclipse(maximum = moment, total = true, partialMinutes = 200.0, totalMinutes = 80.0, magnitude = 1.3)
        val day = SkyEvents.Day(listOf(total), emptyList())
        val eclipsed = SkySchedule.resolveAt(palette, celestial, sunConfig, moment, madrid, day)
        assertEquals(1f, eclipsed.moon.eclipse, 1e-3f)
        assertEquals(0f, eclipsed.moonWarmth, 1e-3f)
        // Half way into the umbra the warm tint has already receded by the same share.
        val partial = SkyEvents.LunarEclipse(maximum = moment.plusSeconds(80 * 60), total = true, partialMinutes = 200.0, totalMinutes = 80.0, magnitude = 1.3)
        val half = SkySchedule.resolveAt(palette, celestial, sunConfig, moment, madrid, SkyEvents.Day(listOf(partial), emptyList()))
        assertTrue(half.moon.eclipse in 0.01f..0.99f)
        assertEquals(plain.moonWarmth * (1f - half.moon.eclipse), half.moonWarmth, 0.02f)
    }

    private fun firstMoonrise(config: ScheduleConfig, from: LocalDate): Instant {
        val start = from.atStartOfDay(madrid).toInstant()
        var t = start
        repeat(20) {
            val event = MoonPhase.nextEvent(t, config.latitude!!, config.longitude!!)!!
            if (event.rising) return event.at
            t = event.at.plusSeconds(60)
        }
        error("no moonrise")
    }
}
