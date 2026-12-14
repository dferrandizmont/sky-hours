package es.skyhours.app.sky

import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SkyEventsTest {
    private val events = TestData.skyEvents
    private val utc = ZoneOffset.UTC
    private val madrid = ZoneId.of("Europe/Madrid")
    private val latitude = 40.4168
    private val longitude = -3.7038

    @Test fun seasonsAgreeWithUsnoWithinTwentyMinutes() {
        // USNO Earth Seasons, in Universal Time, https://aa.usno.navy.mil/data/Earth_Seasons
        val reference = mapOf(
            2027 to listOf("03-20T20:25", "06-21T14:10", "09-23T06:02", "12-22T02:42"),
            2028 to listOf("03-20T02:17", "06-20T20:02", "09-22T11:45", "12-21T08:19"),
        )
        for ((year, times) in reference) {
            for ((season, time) in SkyEvents.Season.entries.zip(times)) {
                val actual = season.instant(year)
                val expected = Instant.parse("$year-$time:00Z")
                assertTrue("$season $year: $actual vs $expected", Duration.between(expected, actual).abs() <= Duration.ofMinutes(20))
            }
        }
    }

    @Test fun showerPeaksMatchImoDaysAndRadiantsFilterByLocation() {
        val dates = mapOf(
            "quadrantids" to "01-03", "lyrids" to "04-22", "eta_aquariids" to "05-06",
            "southern_delta_aquariids" to "07-30", "perseids" to "08-12", "orionids" to "10-21",
            "leonids" to "11-17", "geminids" to "12-14", "ursids" to "12-22",
        )
        for (shower in events.showers) {
            val date = LocalDate.parse("2027-${dates.getValue(shower.id)}")
            val actual = shower.peak(2027).atOffset(utc).toLocalDate()
            assertTrue("${shower.id}: $actual", actual in date.minusDays(1)..date.plusDays(1))
            assertTrue("${shower.id} in Madrid", shower.visibleAt(latitude))
        }
        assertNull(events.upcoming(Instant.parse("2027-08-11T00:00:00Z"), zone = ZoneId.of("Australia/Sydney"),
            lat = -33.87, lon = 151.21))
        assertNull(events.upcoming(Instant.parse("2027-12-22T06:00:00Z"), zone = ZoneId.of("America/Argentina/Buenos_Aires"),
            lat = -34.60, lon = -58.38))
        assertFalse(events.showers.single { it.id == "ursids" }.visibleAt(null))
        assertTrue(events.showers.single { it.id == "perseids" }.visibleAt(null))
    }

    @Test fun lyridsAreOmittedDuringTheMidnightSunInAlert() {
        val lat = 82.50
        val lon = -62.35
        val zone = ZoneId.of("America/Iqaluit")
        val date = LocalDate.of(2027, 4, 22)
        val from = date.minusDays(1).atStartOfDay(zone).toInstant()
        assertTrue(events.showers.single { it.id == "lyrids" }.visibleAt(lat))
        assertTrue(Solar.day(date, lat, lon, zone).isPolarDay())
        assertEquals("shower_lyrids", events.upcoming(from, zone = zone)?.nameKey)
        assertNull(events.upcoming(from, zone = zone, lat = lat, lon = lon))
        assertFalse(events.forDay(date, zone, lat, lon).isShowerNight(date.atTime(23, 0).atZone(zone).toInstant()))
    }

    @Test fun totalEclipseSpansMidnightAndReachesTotalityWhenVisible() {
        val maximum = Instant.parse("2029-12-20T22:42:00Z")
        val date = maximum.atZone(madrid).toLocalDate()
        val day = events.forDay(date, madrid, latitude, longitude)
        val eclipse = day.eclipses.single()
        assertEquals(maximum, eclipse.maximum)
        assertEquals(0f, day.eclipseDepth(eclipse.firstContact.minusSeconds(1)), 0f)
        assertEquals(1f, day.eclipseDepth(eclipse.totalStart!!), 0f)
        assertEquals(1f, day.eclipseDepth(maximum), 0f)
        assertEquals(1f, day.eclipseDepth(eclipse.totalEnd!!), 0f)
        assertEquals(0f, day.eclipseDepth(eclipse.lastContact.plusSeconds(1)), 0f)
        assertEquals(eclipse.depth(maximum.minusSeconds(3600)), eclipse.depth(maximum.plusSeconds(3600)), 0f)
        val nextDay = events.forDay(date.plusDays(1), madrid, latitude, longitude)
        assertTrue(nextDay.eclipseDepth(eclipse.lastContact.minusSeconds(900)) > 0f)

        assertTrue(events.forDay(date, madrid, null, null).eclipses.isEmpty())
        val sydney = ZoneId.of("Australia/Sydney")
        assertTrue(events.forDay(maximum.atZone(sydney).toLocalDate(), sydney, -33.87, 151.21).eclipses.isEmpty())
        assertNull(events.upcoming(maximum.minusSeconds(7200), zone = sydney, lat = -33.87, lon = 151.21, days = 0))
        assertNull(events.upcoming(maximum.minusSeconds(7200), zone = madrid, days = 0))

        val config = ScheduleConfig(latitude = latitude, longitude = longitude)
        assertEquals(1f, state(config, maximum, day).moon.eclipse, 0f)
        assertEquals(0f, state(config.copy(skyEvents = false), maximum, day).moon.eclipse, 0f)
        assertEquals(0f, state(config.copy(moonReal = false), maximum, day).moon.eclipse, 0f)
        assertEquals(0f, state(config.copy(latitude = -33.87, longitude = 151.21), maximum, day).moon.eclipse, 0f)
    }

    @Test fun partialEclipseRampsToItsUmbralMagnitude() {
        val eclipse = events.eclipses.first { !it.total }
        assertEquals(0f, eclipse.depth(eclipse.firstContact), 0f)
        val halfway = eclipse.firstContact.plusMillis(Duration.between(eclipse.firstContact, eclipse.maximum).toMillis() / 2)
        assertEquals(eclipse.magnitude.toFloat() / 2, eclipse.depth(halfway), 1e-5f)
        assertEquals(eclipse.magnitude.toFloat(), eclipse.depth(eclipse.maximum), 0f)
        assertEquals(0f, eclipse.depth(eclipse.lastContact), 0f)
    }

    @Test fun upcomingUsesLocalCalendarDaysAndHemisphereAndExpires() {
        val solstice = SkyEvents.Season.JUNE.instant(2027)
        val from = Instant.parse("2027-06-18T00:00:00Z")
        assertNull(events.upcoming(from.minusSeconds(1), zone = utc))
        assertEquals(SkyEvents.Upcoming(SkyEvents.Type.SOLSTICE, "event_solstice_june", 3, null, false),
            events.upcoming(from, zone = utc))
        assertEquals("event_solstice_summer", events.upcoming(from, zone = madrid, lat = latitude, lon = longitude)?.nameKey)
        assertEquals("event_solstice_winter", events.upcoming(from, zone = utc, lat = -34.60, lon = -58.38)?.nameKey)
        assertEquals(SkyEvents.Upcoming(SkyEvents.Type.SOLSTICE, "event_solstice_june", 0, null, false),
            events.upcoming(solstice.minusSeconds(60), zone = utc))
        assertNull(events.upcoming(solstice.plusSeconds(1), zone = utc))
        assertNull(events.upcoming(from, zone = utc, enabled = false))
    }

    @Test fun upcomingKeepsTheNextEventAcrossTheNewYearAndUsesNightWording() {
        val before = Instant.parse("2028-12-31T12:00:00Z")
        val lookup = events.upcomingForDay(before.atZone(madrid).toLocalDate(), zone = madrid, lat = latitude, lon = longitude)
        val eclipse = lookup(before)
        assertEquals(SkyEvents.Upcoming(SkyEvents.Type.LUNAR_ECLIPSE, "event_lunar_total", 0, null, false), eclipse?.copy(visibleStart = null, visibleEnd = null))
        assertEquals(LocalTime.of(17, 52),
            events.upcoming(before, zone = ZoneId.of("Europe/Rome"), lat = 41.90, lon = 12.49)?.time)
        val after = Instant.parse("2028-12-31T22:00:00Z")
        assertEquals("shower_quadrantids", lookup(after)?.nameKey)
        val evening = Instant.parse("2029-06-25T18:00:00Z")
        assertEquals(SkyEvents.Upcoming(
            SkyEvents.Type.LUNAR_ECLIPSE, "event_lunar_total", 0, LocalTime.of(5, 23), true, LocalDate.parse("2029-06-26"),
        ),
            events.upcoming(evening, days = 0, zone = madrid, lat = latitude, lon = longitude)?.copy(visibleStart = null, visibleEnd = null))
    }

    @Test fun theSameEclipseMovesFromTonightToTodayAfterLocalMidnight() {
        fun upcoming(at: String) = events.upcoming(Instant.parse(at), days = 0, zone = madrid, lat = latitude, lon = longitude)
        val before = upcoming("2029-06-25T21:59:00Z")!!
        assertEquals(SkyEvents.Upcoming(
            SkyEvents.Type.LUNAR_ECLIPSE, "event_lunar_total", 0, LocalTime.of(5, 23), true, LocalDate.parse("2029-06-26"),
        ), before.copy(visibleStart = null, visibleEnd = null))
        assertEquals(before.copy(tonight = false, peakDate = null), upcoming("2029-06-25T23:00:00Z"))
    }

    @Test fun aTotalEclipseIsAnnouncedAsPartialOnlyWhenTheMoonRisesAfterTotality() {
        val before = Instant.parse("2028-12-31T12:00:00Z")
        val eclipse = events.eclipses.single { it.maximum == Instant.parse("2028-12-31T16:52:00Z") }
        val lat = 28.46
        val lon = -16.25
        assertTrue(eclipse.total)
        val visible = eclipse.visibleIntervals(lat, lon).single()
        assertTrue(visible.start >= eclipse.totalEnd!!)
        val upcoming = events.upcoming(before, days = 0, zone = ZoneId.of("Atlantic/Canary"), lat = lat, lon = lon)
        assertEquals("event_lunar_partial_only", upcoming?.nameKey)
        assertNull(upcoming?.time)
    }

    @Test fun eclipseExpiresAtLocalMoonsetWhileTheGlobalEclipseContinues() {
        val eclipse = events.eclipses.single { it.maximum == Instant.parse("2029-06-26T03:23:00Z") }
        val visible = eclipse.visibleIntervals(latitude, longitude).single()
        fun upcoming(at: Instant) = events.upcoming(at, days = 0, zone = madrid, lat = latitude, lon = longitude)

        assertTrue(visible.end < eclipse.lastContact)
        assertEquals(0.0, MoonPhase.altitude(visible.end, latitude, longitude), 0.001)
        assertEquals(LocalTime.of(5, 23), upcoming(visible.end.minusSeconds(1))?.time)
        assertNull(upcoming(visible.end))
        assertNull(upcoming(Instant.parse("2029-06-26T05:10:00Z")))
    }

    @Test fun eclipseWindowMatchesTheSelectedVisibleInterval() {
        val at = Instant.parse("2029-06-25T18:00:00Z")
        val eclipse = events.eclipses.single { it.maximum == Instant.parse("2029-06-26T03:23:00Z") }
        val visible = eclipse.visibleIntervals(latitude, longitude).single()
        val upcoming = events.upcoming(at, days = 0, zone = madrid, lat = latitude, lon = longitude)!!
        assertEquals(visible.start.atZone(madrid).toLocalTime(), upcoming.visibleStart)
        assertEquals(visible.end.atZone(madrid).toLocalTime(), upcoming.visibleEnd)
    }

    @Test fun darkWindowsHandlePolarMoonAndMidnightCrossing() {
        val base = LocalDate.parse("2027-01-01")
        val windows = (0L..30L).map { day ->
            val start = base.plusDays(day).atTime(18, 0).toInstant(utc)
            events.darkWindow(SkyEvents.Night(base.plusDays(day), start, start.plusSeconds(12 * 3600)), 90.0, 0.0)
        }
        assertTrue(windows.any { it.upAllNight && it.interval == null })
        assertTrue(windows.any { it.downAllNight && it.interval != null })
        val crossing = (0L..30L).any { day ->
            val date = base.plusDays(day)
            val start = date.atTime(18, 0).toInstant(utc)
            val night = SkyEvents.Night(date, start, start.plusSeconds(12 * 3600))
            val window = events.darkWindow(night, latitude, longitude)
            val midnight = date.plusDays(1).atStartOfDay().toInstant(utc)
            window.interval?.let { !window.downAllNight && it.start < midnight && it.end > midnight } == true
        }
        assertTrue(crossing)
    }

    @Test fun showerDetailsRequireAPlace() {
        val from = Instant.parse("2027-08-11T00:00:00Z")
        val unknown = events.upcoming(from, zone = madrid)!!
        assertNull(unknown.darkStart)
        assertNull(unknown.darkEnd)
        assertFalse(unknown.moonUpAllNight)
        val known = events.upcoming(from, zone = madrid, lat = latitude, lon = longitude)!!
        assertTrue(known.darkStart != null || known.moonUpAllNight)
        assertEquals(known.darkStart == null, known.darkEnd == null)
    }

    @Test fun meteorIsStableInEachThreeMinuteBucketAndOnlyDuringTheNearestNight() {
        val date = LocalDate.parse("2027-08-11")
        val config = ScheduleConfig()
        val days = (0L..3L).map { events.forDay(date.plusDays(it), utc, null, null) }
        val midnight = date.atStartOfDay(utc).toEpochSecond()
        val slots = (0L until 1920).map { Instant.ofEpochSecond(midnight + 180 * it) }
        val night = slots.filter { at -> days.any { it.isShowerNight(at) } }
        assertEquals(240, night.size)
        val meteors = night.filter { at -> days.any { it.meteorSeed(at, 1f) != null } }
        assertTrue(meteors.size in 60..100)
        val at = meteors.first { it.atOffset(utc).hour in 0..3 }
        val day = events.forDay(at.atOffset(utc).toLocalDate(), utc, null, null)
        assertNotNull(day.meteorSeed(at, 1f))
        assertEquals(day.meteorSeed(at, 1f), day.meteorSeed(at.plusSeconds(179), 1f))
        assertNull(day.meteorSeed(at, 0.9f))
        assertNull(day.meteorSeed(date.atTime(12, 0).toInstant(utc), 1f))
        assertNotNull(state(config, at, day, utc).meteorSeed)
        assertNull(state(config.copy(skyEvents = false), at, day, utc).meteorSeed)
        assertNull(state(config.copy(mode = SkyMode.Fixed("sky-2330")), at, day, utc).meteorSeed)
        val still = SkySchedule.fixedState(TestData.celestial, TestData.palette.require("sky-2330"))
        assertEquals(0f, still.moon.eclipse, 0f)
        assertNull(still.meteorSeed)
    }

    @Test fun liveShowerSeedCoversThePeakNightAcrossMidnightRegardlessOfStillMeteorBuckets() {
        val date = (0L..3L).map { LocalDate.parse("2027-08-11").plusDays(it) }.first {
            events.forDay(it, utc, null, null).isShowerNight(it.atTime(23, 55).toInstant(utc))
        }
        val evening = events.forDay(date, utc, null, null)
        val morning = events.forDay(date.plusDays(1), utc, null, null)
        val before = date.atTime(23, 55).toInstant(utc)
        val after = before.plusSeconds(600)
        val seed = state(ScheduleConfig(), before, evening, utc).showerSeed
        assertNotNull(seed)
        assertEquals(seed, state(ScheduleConfig(), after, morning, utc).showerSeed)
        assertNull(state(ScheduleConfig(skyEvents = false), before, evening, utc).showerSeed)
        assertNull(state(ScheduleConfig(), date.atTime(12, 0).toInstant(utc), evening, utc).showerSeed)
        assertNull(state(ScheduleConfig(mode = SkyMode.Fixed("sky-2330")), before, evening, utc).showerSeed)
    }

    private fun state(config: ScheduleConfig, instant: Instant, day: SkyEvents.Day, zone: ZoneId = madrid) =
        SkySchedule.resolveAt(TestData.palette, TestData.celestial, config, instant, zone, day)
}
