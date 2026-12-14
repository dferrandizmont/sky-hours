package es.skyhours.app.sky

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure logic of 1.3.0: seasonal sun height, moonlight on the stars, horizon glow and the daily cloud layout. */
class Render130LogicTest {
    private val celestial = TestData.celestial
    private val palette = TestData.palette
    private val madrid = ZoneId.of("Europe/Madrid")
    private val config = ScheduleConfig(
        mode = SkyMode.Auto(ScheduleKind.SUN), latitude = 40.4168, longitude = -3.7038, cityZone = madrid,
    )

    // ---- Seasonal sun height ----------------------------------------------------------------

    @Test fun seasonalHeightMatchesNominalAtAndBelowTheHorizon() {
        for (e in listOf(-20f, -6f, -1f, 0f)) assertEquals(celestial.sunY(e), celestial.seasonalSunY(e), 1e-6f)
        // Just above the horizon it follows the golden-hour slope of the reference captures.
        assertEquals(celestial.sunY0 - celestial.seasonalSun.perDegree, celestial.seasonalSunY(1f), 0.001f)
    }

    @Test fun seasonalHeightClimbsMonotonicallyAndNeverLeavesThePicture() {
        var previous = celestial.seasonalSunY(0f)
        var e = 0.5f
        while (e <= 90f) {
            val y = celestial.seasonalSunY(e)
            assertTrue("y($e)=$y must not go back down", y <= previous + 1e-6f)
            assertTrue("y($e)=$y off the top", y >= celestial.seasonalSun.top - 1e-4f)
            previous = y
            e += 0.5f
        }
        // Zenith in the tropics: still inside, with room for the halo.
        assertTrue(celestial.seasonalSunY(90f) in 0.06f..0.1f)
    }

    @Test fun madridFollowsTheSeasons() {
        fun noonY(date: LocalDate): Float {
            val day = Solar.day(date, config.latitude!!, config.longitude!!, madrid)
            val instant = SkySchedule.civilInstant(date, madrid, day.noonMinutes)
            return SkySchedule.resolveAt(palette, celestial, config, instant, madrid).sunY!!
        }
        val summer = noonY(LocalDate.of(2026, 6, 21))
        val equinox = noonY(LocalDate.of(2026, 3, 20))
        val winter = noonY(LocalDate.of(2026, 12, 21))
        assertTrue("summer $summer < equinox $equinox", summer < equinox - 0.03f)
        assertTrue("equinox $equinox < winter $winter", equinox < winter - 0.15f)
        assertTrue(equinox in 0.10f..0.22f) // the reference look at mid latitudes
        assertTrue(summer >= celestial.seasonalSun.top)
    }

    @Test fun highLatitudeWinterSunStaysVisible() {
        // Tromso (69.65 N) at the winter solstice: no sun. Oslo (59.9 N): the sun skims the horizon at noon.
        val oslo = config.copy(latitude = 59.9, longitude = 10.75, cityZone = ZoneId.of("Europe/Oslo"))
        val zone = ZoneId.of("Europe/Oslo")
        val date = LocalDate.of(2026, 12, 21)
        val day = Solar.day(date, 59.9, 10.75, zone)
        val state = SkySchedule.resolveAt(palette, celestial, oslo, SkySchedule.civilInstant(date, zone, day.noonMinutes), zone)
        assertTrue(state.sunOpacity > 0.9f)
        assertTrue("noon sun at ${state.sunY}", state.sunY!! in 0.65f..0.82f)
    }

    @Test fun equatorAtTheZenithStaysInside() {
        val equator = config.copy(latitude = 0.0, longitude = 0.0, cityZone = ZoneId.of("UTC"))
        val date = LocalDate.of(2026, 3, 20)
        val day = Solar.day(date, 0.0, 0.0, ZoneId.of("UTC"))
        val state = SkySchedule.resolveAt(palette, celestial, equator, SkySchedule.civilInstant(date, ZoneId.of("UTC"), day.noonMinutes), ZoneId.of("UTC"))
        assertTrue(state.sunY!! >= celestial.seasonalSun.top - 1e-3f)
    }

    @Test fun customFixedAndOriginalSchedulesKeepTheNominalHeight() {
        val instant = SkySchedule.civilInstant(LocalDate.of(2026, 6, 21), madrid, 12 * 60.0)
        for (mode in listOf(SkyMode.Auto(ScheduleKind.ORIGINAL), SkyMode.Auto(ScheduleKind.CUSTOM), SkyMode.Fixed("sky-1204"))) {
            val state = SkySchedule.resolveAt(palette, celestial, config.copy(mode = mode), instant, madrid)
            assertEquals(null, state.sunY)
        }
    }

    // ---- Moonlight on the stars -------------------------------------------------------------

    @Test fun moonlightStrength() {
        val m = celestial.moonlight
        assertEquals(0f, m.strength(0.02f, 40f, 0f), 1e-6f)  // new moon
        assertEquals(0f, m.strength(1f, -5f, 0f), 1e-6f)     // below the horizon
        assertEquals(0f, m.strength(1f, 60f, 1f), 1e-6f)     // total eclipse
        assertEquals(1f, m.strength(1f, 60f, 0f), 1e-6f)
        assertTrue(m.strength(0.5f, 60f, 0f) in 0.3f..0.8f)
    }

    @Test fun faintStarsFadeBrightOnesStayAndNearIsStronger() {
        val m = celestial.moonlight
        assertEquals(1f, m.survival(0f, 0.5f, 0.05f), 1e-6f)
        assertEquals(1f, m.survival(1f, 0.95f, 0.05f), 1e-6f)  // bright
        val faintNear = m.survival(1f, 0.5f, 0.05f)
        val faintFar = m.survival(1f, 0.5f, 1.5f)
        assertTrue(faintNear < faintFar && faintFar < 1f)
        assertEquals(1f - m.maxDim, faintNear, 1e-4f)
        // The night never looks empty: even the dimmest keeps a visible share.
        assertTrue(0.5f * faintNear >= 0.12f)
        assertTrue(m.survival(1f, 0.8f, 0.05f) in faintNear..1f)
    }

    @Test fun realMoonSetsMoonlightOnlyWhenItIsUpAndBright() {
        val zone = ZoneId.of("Europe/Madrid")
        fun at(date: LocalDate, minutes: Double, cfg: ScheduleConfig = config) =
            SkySchedule.resolveAt(palette, celestial, cfg, SkySchedule.civilInstant(date, zone, minutes), zone)
        val full = at(LocalDate.of(2026, 12, 24), 30.0)
        assertTrue("full ${full.moon.illumination}", full.moon.illumination > 0.97f)
        assertTrue(full.moonlight > 0.9f)
        val fresh = at(LocalDate.of(2026, 12, 9), 60.0)
        assertTrue(fresh.moonlight < 0.05f)
        assertEquals(0f, at(LocalDate.of(2026, 12, 24), 30.0, config.copy(moonReal = false)).moonlight, 0f)
        assertEquals(0f, at(LocalDate.of(2026, 12, 24), 12 * 60.0).moonlight, 0.3f) // moon down around noon
    }

    // ---- Horizon glow -----------------------------------------------------------------------

    @Test fun glowOnlyInTwilightWindow() {
        val g = celestial.glow
        assertEquals(0f, g.intensity(-30f), 0f)
        assertEquals(0f, g.intensity(-12f), 0f)
        assertEquals(0f, g.intensity(20f), 0f)
        assertEquals(0f, g.intensity(62f), 0f)
        assertEquals(1f, g.intensity(0f), 1e-6f)
        assertTrue(g.intensity(-6f) in 0.2f..0.8f)
        assertTrue(g.intensity(8f) in 0.1f..0.8f)
        // smooth: no step anywhere
        var prev = g.intensity(-15f)
        var e = -14.9f
        while (e < 25f) { val v = g.intensity(e); assertTrue(Math.abs(v - prev) < 0.05f); prev = v; e += 0.1f }
    }

    @Test fun glowFollowsTheScheduleNotTheStills() {
        val date = LocalDate.of(2026, 3, 20)
        val sunset = SkySchedule.resolve(palette, celestial, ScheduleConfig(), date, madrid, 18 * 60 + 22.0)
        assertTrue(sunset.horizonGlow > 0.9f)
        val noon = SkySchedule.resolve(palette, celestial, ScheduleConfig(), date, madrid, 12 * 60.0)
        assertEquals(0f, noon.horizonGlow, 0f)
        assertEquals(0f, SkySchedule.fixedState(celestial, palette.require("sky-1822")).horizonGlow, 0f)
        val fixed = SkySchedule.resolve(palette, celestial, ScheduleConfig(mode = SkyMode.Fixed("sky-1822")), date, madrid, 0.0)
        assertEquals(0f, fixed.horizonGlow, 0f)
    }

    // ---- Daily clouds -----------------------------------------------------------------------

    @Test fun cloudSeedIsStableThroughTheDayAndDiffersBetweenDays() {
        val date = LocalDate.of(2026, 6, 21)
        val seeds = listOf(0.0, 5 * 60.0, 12 * 60.0, 23 * 60.0 + 59).map {
            SkySchedule.resolveAt(palette, celestial, ScheduleConfig(), SkySchedule.civilInstant(date, madrid, it), madrid).cloudSeed
        }
        assertEquals(1, seeds.toSet().size)
        assertNotEquals(0, seeds[0])
        val next = SkySchedule.resolveAt(palette, celestial, ScheduleConfig(), SkySchedule.civilInstant(date.plusDays(1), madrid, 600.0), madrid).cloudSeed
        assertNotEquals(seeds[0], next)
        // Same for the wallpaper and the in-app preview: both come from the date alone.
        assertEquals(SkySchedule.cloudSeedOf(date), seeds[0])
    }

    @Test fun cloudSeedIsDeterministicAndNeverZero() {
        var d = LocalDate.of(2020, 1, 1)
        val seen = HashSet<Int>()
        repeat(2000) { seen += SkySchedule.cloudSeedOf(d).also { s -> assertNotEquals(0, s); assertEquals(s, SkySchedule.cloudSeedOf(d)) }; d = d.plusDays(1) }
        assertTrue(seen.size > 1990)
    }

    @Test fun cloudShapesAreBoundedAndGeometryStaysOnScreen() {
        val v = celestial.clouds.variation
        val shapes = HashSet<Int>()
        var d = LocalDate.of(2026, 1, 1)
        repeat(1500) {
            val seed = SkySchedule.cloudSeedOf(d)
            for (i in celestial.clouds.shapes.indices) {
                shapes += v.painterSeed(seed, i)
                assertTrue(Math.abs(v.dx(seed, i)) <= v.shiftX + 1e-6f)
                assertTrue(Math.abs(v.dy(seed, i)) <= v.shiftY + 1e-6f)
                assertTrue(v.widthFactor(seed, i) in (1f - v.widthScale - 1e-6f)..(1f + v.widthScale + 1e-6f))
            }
            d = d.plusDays(1)
        }
        assertTrue("at most ${v.variants} shapes per cloud, got ${shapes.size}", shapes.size <= v.variants * celestial.clouds.shapes.size)
        assertTrue(shapes.size > celestial.clouds.shapes.size) // and they do vary
    }

    @Test fun seedZeroIsTheReferenceLayout() {
        val base = SkyState(palette.require("sky-1204"), palette.require("sky-1204"), 0f, 62f, 1f, 0f, sunX = 0.64f, moonX = 0.64f, moonY = 0.2f)
        val reference = base.clouds(celestial, enabled = true)
        assertEquals(celestial.clouds.shapes[0].x, reference[0].x, 1e-6f)
        val changed = base.copy(cloudSeed = SkySchedule.cloudSeedOf(LocalDate.of(2026, 6, 21))).clouds(celestial, enabled = true)
        assertNotEquals(reference, changed)
    }

    @Test fun polarDayDoesNotChangeTheCloudsAtMidnight() {
        // Tromso, midsummer: the sun is up at midnight, so the layout stays the reference one.
        val tromso = config.copy(latitude = 69.65, longitude = 18.96, cityZone = ZoneId.of("Europe/Oslo"))
        val zone = ZoneId.of("Europe/Oslo")
        val seeds = (20..24).map { SkySchedule.cloudSeed(celestial, tromso, SkySchedule.civilInstant(LocalDate.of(2026, 6, it), zone, 30.0), zone) }
        assertEquals(setOf(0), seeds.toSet())
        // And an ordinary latitude gets a dated seed.
        assertNotEquals(0, SkySchedule.cloudSeed(celestial, config, Instant.parse("2026-06-21T10:00:00Z"), madrid))
    }
}
