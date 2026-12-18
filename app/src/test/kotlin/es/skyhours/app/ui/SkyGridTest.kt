package es.skyhours.app.ui

import es.skyhours.app.data.AppSettings
import es.skyhours.app.sky.MoonPhase
import es.skyhours.app.sky.ScheduleKind
import es.skyhours.app.sky.Sky
import es.skyhours.app.sky.SkySchedule
import es.skyhours.app.sky.SkyState
import es.skyhours.app.sky.TestData
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class SkyGridTest {
    private val palette = TestData.palette
    private val celestial = TestData.celestial
    private val madrid = AppSettings(
        schedule = ScheduleKind.SUN, latitude = 40.4168, longitude = -3.7038,
        placeName = "Madrid, Spain", placeZone = "Europe/Madrid",
    )
    private val now = ZonedDateTime.parse("2026-12-05T12:00+01:00[Europe/Madrid]")
    private val cache = SkyGridCache(palette, celestial) { settings, instant, zone, sky ->
        SkySchedule.resolveAt(palette, celestial, settings.toConfig(), instant, zone, pureSky = sky)
    }

    @Test fun madridShowsAllTenPureSkiesAtTheirSolarAnchors() {
        val config = madrid.toConfig()
        val grid = cache.get(madrid, now)
        val anchors = SkySchedule.anchors(palette, config, now)
        assertEquals(10, grid.tiles.size)
        assertEquals(10, anchors.size)
        for (anchor in anchors) {
            val sky = anchor.sky
            val tile = grid.tiles.getValue(sky.id)
            val epoch = requireNotNull(anchor.epochMinutes)
            val instant = Instant.ofEpochMilli(Math.round(epoch * 60_000.0))
            val wallpaper = SkySchedule.resolveAt(palette, celestial, config, instant, now.zone)
            assertEquals(datedTime(epoch, now.zone), tile.time)
            assertMatchesWallpaper(sky, tile, wallpaper)
            assertEquals(MoonPhase.lookAt(instant), tile.state.moon.copy(tiltDegrees = 0f))
            assertEquals(tile.state.moon.tiltDegrees, wallpaper.moon.tiltDegrees, 0f)
        }
        assertTrue(grid.tiles.getValue("sky-0647").state.sunX < grid.tiles.getValue("sky-1822").state.sunX)
    }

    @Test fun dayMoonOnTheNoonCardUsesTheAnchorRatherThanTheCurrentInstant() {
        val afternoon = now.withHour(17)
        val tile = cache.get(madrid, afternoon).tiles.getValue("sky-1204")
        val anchor = SkySchedule.anchors(palette, madrid.toConfig(), afternoon).single { it.sky.id == "sky-1204" }
        val instant = Instant.ofEpochMilli(Math.round(requireNotNull(anchor.epochMinutes) * 60_000.0))
        val atAnchor = SkySchedule.resolveAt(palette, celestial, madrid.toConfig(), instant, afternoon.zone)
        val atCurrentTime = SkySchedule.resolveAt(palette, celestial, madrid.toConfig(), afternoon.toInstant(), afternoon.zone)
        assertEquals(requireNotNull(atAnchor.dayMoon), tile.state.dayMoon)
        assertNotEquals(atCurrentTime.dayMoon, tile.state.dayMoon)
        assertNull(cache.get(madrid.copy(moonReal = false), afternoon).tiles.getValue("sky-1204").state.dayMoon)
    }

    @Test fun midnightHasStarsAndKeepsTheRealPhaseEvenWithTheMoonBelowTheHorizon() {
        val midnightAnchor = SkySchedule.anchors(palette, madrid.toConfig(), now).last()
        assertEquals("sky-2330", midnightAnchor.sky.id)
        val midnight = Instant.ofEpochMilli(Math.round(requireNotNull(midnightAnchor.epochMinutes) * 60_000.0))
        assertTrue(MoonPhase.position(midnight, madrid.latitude!!, madrid.longitude!!).altitude < 0.0)

        val tile = cache.get(madrid, now).tiles.getValue(midnightAnchor.sky.id)
        assertEquals(0f, tile.state.moonOpacity, 0f)
        assertTrue(tile.state.starsOpacity > 0f)
        assertFalse(tile.state.moon.waxing)
        assertNotEquals(celestial.moonStaticIllumination, tile.state.moon.illumination)

        val staticPath = cache.get(madrid.copy(moonReal = false), now).tiles.getValue(midnightAnchor.sky.id)
        assertEquals(tile.state.moon.copy(tiltDegrees = 0f), staticPath.state.moon)
        assertEquals(0f, staticPath.state.moon.tiltDegrees, 0f)
        assertTrue(staticPath.state.moonOpacity > 0f)
        assertEquals(celestial.moonX, staticPath.state.moonX, 0f)
    }

    @Test fun onlyTheActiveTileUsesItsOccurrenceFromThePreviousSolarDay() {
        val beforeDawn = ZonedDateTime.parse("2026-12-06T03:24+01:00[Europe/Madrid]")
        val atNoon = beforeDawn.withHour(12).withMinute(0)
        val midnight = "sky-2330"
        val current = cache.get(madrid, beforeDawn)
        assertEquals(DatedTime(65, beforeDawn.toLocalDate()), current.tiles.getValue(midnight).time)
        assertSame(current, cache.get(madrid, beforeDawn.plusMinutes(1)))

        val scheduled = cache.get(madrid, atNoon)
        val anchor = SkySchedule.anchors(palette, madrid.toConfig(), atNoon).single { it.sky.id == midnight }
        assertEquals(datedTime(requireNotNull(anchor.epochMinutes), atNoon.zone), scheduled.tiles.getValue(midnight).time)
        assertEquals(scheduled.tiles - midnight, current.tiles - midnight)
    }

    @Test fun polarNightUsesTheGenericStateForSkippedSkies() {
        val place = madrid.copy(
            latitude = 78.2232, longitude = 15.6469, placeName = "Longyearbyen, Svalbard", placeZone = "Arctic/Longyearbyen",
        )
        val config = place.toConfig()
        val anchors = SkySchedule.anchors(palette, config, now).associateBy { it.sky.id }
        assertEquals(setOf("sky-0458", "sky-2330"), anchors.keys)

        val grid = cache.get(place, now)
        assertEquals(10, grid.tiles.size)
        for (sky in palette.skies) {
            val tile = grid.tiles.getValue(sky.id)
            val anchor = anchors[sky.id]
            if (anchor == null) {
                assertEquals(sky.id, SkyTilePreview(SkySchedule.fixedState(celestial, sky), null), tile)
            } else {
                val epoch = requireNotNull(anchor.epochMinutes)
                val instant = Instant.ofEpochMilli(Math.round(epoch * 60_000.0))
                assertEquals(sky.id, datedTime(epoch, now.zone), tile.time)
                assertMatchesWallpaper(sky, tile, SkySchedule.resolveAt(palette, celestial, config, instant, now.zone))
            }
        }
    }

    @Test fun customAnchorInTheSpringDstGapFallsBackToTheGenericState() {
        val spring = ZonedDateTime.parse("2026-03-29T12:00+02:00[Europe/Madrid]")
        val dawn = palette.require("sky-0458")
        val blueHour = palette.require("sky-0612")
        val settings = madrid.copy(
            schedule = ScheduleKind.CUSTOM, customMinutes = mapOf(dawn.id to 150, blueHour.id to 210),
        )
        val grid = cache.get(settings, spring)
        val dawnTile = grid.tiles.getValue(dawn.id)
        assertNull(dawnTile.time)
        assertTrue(dawnTile.clockGap)
        assertEquals(SkySchedule.fixedState(celestial, dawn), dawnTile.state)

        val blueHourTile = grid.tiles.getValue(blueHour.id)
        val instant = spring.withHour(3).withMinute(30).toInstant()
        val wallpaper = SkySchedule.resolveAt(palette, celestial, settings.toConfig(), instant, spring.zone)
        assertEquals(DatedTime(210, spring.toLocalDate()), blueHourTile.time)
        assertFalse(blueHourTile.clockGap)
        assertMatchesWallpaper(blueHour, blueHourTile, wallpaper)
    }

    @Test fun aSkyInTheClockGapIsFlaggedAsSuchWhileItIsAlreadyShowing() {
        val earlySpring = ZonedDateTime.parse("2026-03-29T01:45+01:00[Europe/Madrid]")
        val dawn = palette.require("sky-0458")
        val settings = madrid.copy(
            schedule = ScheduleKind.CUSTOM, customMinutes = mapOf(dawn.id to 150, "sky-0612" to 210),
        )
        val wallpaper = SkySchedule.resolveAt(palette, celestial, settings.toConfig(), earlySpring.toInstant(), earlySpring.zone)
        // At 01:45 the wallpaper is already moving towards (or showing) this sky, and its tile has no time.
        assertTrue(wallpaper.a === dawn || wallpaper.b === dawn)
        val tile = cache.get(settings, earlySpring).tiles.getValue(dawn.id)
        assertNull(tile.time)
        assertTrue(tile.clockGap)
    }

    @Test fun polarSkippedSkiesAreNotClockGaps() {
        val place = madrid.copy(
            latitude = 78.2232, longitude = 15.6469, placeName = "Longyearbyen, Svalbard", placeZone = "Arctic/Longyearbyen",
        )
        val tile = cache.get(place, now).tiles.getValue("sky-0612")
        assertNull(tile.time)
        assertFalse(tile.clockGap)
    }

    private fun assertMatchesWallpaper(sky: Sky, tile: SkyTilePreview, wallpaper: SkyState) {
        assertSame(sky, wallpaper.dominant)
        assertSame(sky, tile.state.a)
        assertSame(sky, tile.state.b)
        assertEquals(0f, tile.state.mix, 0f)
        assertEquals(wallpaper.sunX, tile.state.sunX, 0f)
        assertEquals(wallpaper.moonX, tile.state.moonX, 0f)
        assertEquals(wallpaper.moonY, tile.state.moonY, 0f)
        assertEquals(wallpaper.moonOpacity, tile.state.moonOpacity, 1e-5f)
        assertEquals(wallpaper.starsOpacity, tile.state.starsOpacity, 0f)
        assertEquals(wallpaper.moon, tile.state.moon)
    }

    @Test fun tilesRefreshWhenMadridReachesMidnightEvenIfThePhoneDateHasNotChanged() {
        val phoneZone = ZoneId.of("America/Los_Angeles")
        val before = Instant.parse("2026-12-05T22:59:00Z").atZone(phoneZone)
        val after = before.plusMinutes(1)
        val yesterday = cache.get(madrid, before)
        val today = cache.get(madrid, after)
        assertEquals(before.toLocalDate(), after.toLocalDate())
        assertTrue(today.showToday)
        assertNotSame(yesterday, today)
        assertSame(today, cache.get(madrid, after.plusMinutes(1)))
        val noonYesterday = yesterday.tiles.getValue("sky-1204")
        val noonToday = today.tiles.getValue("sky-1204")
        assertEquals(noonYesterday.time!!.date.plusDays(1), noonToday.time!!.date)
        assertNotEquals(noonYesterday.state.moon, noonToday.state.moon)
    }

    @Test fun withoutAPlaceCivilSchedulesUseTheDateAndPinnedModeFallsBackToGeneric() {
        val original = AppSettings()
        val custom = original.copy(schedule = ScheduleKind.CUSTOM, customMinutes = mapOf("sky-2330" to 23 * 60))
        for ((settings, minutes) in listOf(original to 23 * 60 + 30, custom to 23 * 60)) {
            val grid = cache.get(settings, now)
            assertEquals(10, grid.tiles.values.count { it.time != null })
            val tile = grid.tiles.getValue("sky-2330")
            val time = now.toLocalDate().atStartOfDay(now.zone).plusMinutes(minutes.toLong()).toInstant()
            assertEquals(DatedTime(minutes, now.toLocalDate()), tile.time)
            assertEquals(MoonPhase.lookAt(time), tile.state.moon)
            assertEquals(celestial.moonX, tile.state.moonX, 0f)
            assertTrue(tile.state.moonOpacity > 0f)
        }
        val pinned = cache.get(original.copy(fixed = true), now)
        for (sky in palette.skies) {
            assertEquals(SkyTilePreview(SkySchedule.fixedState(celestial, sky), null), pinned.tiles.getValue(sky.id))
        }
    }

    @Test fun placeScheduleAndRenderSettingsInvalidateTheGrid() {
        val grid = cache.get(madrid, now)
        assertSame(grid, cache.get(madrid.copy(lockSkyId = "sky-1204"), now.plusMinutes(3)))
        for (settings in listOf(
            madrid.copy(longitude = -4.0),
            madrid.copy(schedule = ScheduleKind.ORIGINAL),
            madrid.copy(sunArc = false),
            madrid.copy(moonReal = false),
            madrid.copy(stars = false),
            madrid.copy(oledNight = true),
        )) {
            assertNotSame(cache.get(madrid, now), cache.get(settings, now))
        }
    }
}
