package es.skyhours.app.sky

import es.skyhours.app.R
import es.skyhours.app.data.AppSettings
import es.skyhours.app.ui.datedTime
import es.skyhours.app.ui.relativeTimeLabel
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The real-sun schedule on the real timeline: midnight, daylight saving and polar changes are not seams. */
class SunTimelineTest {
    private val palette = TestData.palette
    private val celestial = TestData.celestial
    private val madrid = ZoneId.of("Europe/Madrid")
    private val oslo = ZoneId.of("Europe/Oslo")
    private val qaNow = LocalDateTime.of(2026, 12, 5, 20, 15).atZone(madrid)

    private val sunValencia = ScheduleConfig(mode = SkyMode.Auto(ScheduleKind.SUN), latitude = 39.4699, longitude = -0.3763)
    private val sunTromso = ScheduleConfig(mode = SkyMode.Auto(ScheduleKind.SUN), latitude = 69.6492, longitude = 18.9553)

    private fun at(config: ScheduleConfig, zone: ZoneId, instant: Instant) =
        SkySchedule.resolveAt(palette, celestial, config, instant, zone)

    private fun local(zone: ZoneId, y: Int, mo: Int, d: Int, h: Int, mi: Int, s: Int = 0): Instant =
        LocalDateTime.of(y, mo, d, h, mi, s).atZone(zone).toInstant()

    private fun step(a: SkyState, b: SkyState): Float {
        val sa = a.stops()
        val sb = b.stops()
        var m = 0f
        for (i in sa.indices) m = maxOf(m, abs(sa[i] - sb[i]))
        return m
    }

    /** Largest colour change from one real minute to the next over [days] days from [from]. */
    private fun worstMinuteStep(config: ScheduleConfig, zone: ZoneId, from: Instant, days: Int): Float {
        var worst = 0f
        var prev = at(config, zone, from)
        for (m in 1..days * 1440) {
            val s = at(config, zone, from.plusSeconds(m * 60L))
            worst = maxOf(worst, step(prev, s))
            prev = s
        }
        return worst
    }

    @Test fun midnightBetweenTwoDatesIsNotASeam() {
        val places = listOf(
            "valencia" to (sunValencia to madrid),
            "tromso" to (sunTromso to oslo),
        )
        // Real consecutive dates, including the days around the midnight sun starting and ending.
        val days = listOf(
            LocalDate.of(2026, 3, 20), LocalDate.of(2026, 5, 17), LocalDate.of(2026, 5, 18), LocalDate.of(2026, 5, 19),
            LocalDate.of(2026, 7, 24), LocalDate.of(2026, 7, 25), LocalDate.of(2026, 11, 26), LocalDate.of(2026, 11, 27),
            LocalDate.of(2026, 1, 15), LocalDate.of(2026, 1, 16),
        )
        for ((name, p) in places) for (d in days) {
            val (cfg, zone) = p
            val before = at(cfg, zone, local(zone, d.year, d.monthValue, d.dayOfMonth, 23, 59, 59))
            val after = at(cfg, zone, d.plusDays(1).let { local(zone, it.year, it.monthValue, it.dayOfMonth, 0, 0, 1) })
            assertTrue("$name $d: step ${step(before, after) * 255f}/255 over two seconds", step(before, after) < 2f / 255f)
        }
    }

    @Test fun polarTransitionDaysHaveNoJump() {
        val first = local(oslo, 2026, 5, 15, 0, 0)
        val w1 = worstMinuteStep(sunTromso, oslo, first, 7)
        val second = local(oslo, 2026, 7, 22, 0, 0)
        val w2 = worstMinuteStep(sunTromso, oslo, second, 7)
        println("tromso midnight-sun edges: worst per-minute step ${w1 * 255f}/255 and ${w2 * 255f}/255")
        assertTrue("onset $w1", w1 < 40f / 255f)
        assertTrue("end $w2", w2 < 40f / 255f)
    }

    @Test fun repeatedAutumnHourIsTwoDifferentMomentsInSunMode() {
        // Madrid, 2026-10-25: 02:30 happens twice (CEST, then CET), an hour apart.
        val first = Instant.parse("2026-10-25T00:30:00Z")
        val second = Instant.parse("2026-10-25T01:30:00Z")
        val third = Instant.parse("2026-10-25T02:30:00Z")
        assertEquals(local(madrid, 2026, 10, 25, 2, 30).epochSecond, first.epochSecond) // earlier offset wins the overlap
        val a = at(sunValencia, madrid, first)
        val b = at(sunValencia, madrid, second)
        val c = at(sunValencia, madrid, third)
        assertEquals(a.a.id, b.a.id)
        assertEquals(b.a.id, c.a.id)
        assertNotEquals("same sky twice an hour apart", a.mix, b.mix)
        // Linear along real time: equal hours, equal increments.
        assertEquals((b.mix - a.mix).toDouble(), (c.mix - b.mix).toDouble(), 2e-3)
        assertTrue(b.mix > a.mix)

        // The civil schedules show the same clock time, so the same sky twice.
        val original = ScheduleConfig()
        val o1 = at(original, madrid, first)
        val o2 = at(original, madrid, second)
        assertEquals(o1.mix, o2.mix, 1e-6f)
        assertEquals(o1.a.id, o2.a.id)
    }

    @Test fun daylightSavingDaysAreContinuousInSunMode() {
        // Spring forward 2026-03-29 and fall back 2026-10-25 in Madrid, three days each, minute by minute.
        for (d in listOf(LocalDate.of(2026, 3, 28), LocalDate.of(2026, 10, 24))) {
            val worst = worstMinuteStep(sunValencia, madrid, local(madrid, d.year, d.monthValue, d.dayOfMonth, 0, 0), 3)
            println("dst $d: worst per-minute step ${worst * 255f}/255")
            assertTrue("dst from $d: $worst", worst < 36f / 255f)
        }
    }

    @Test fun civilPreviewUsesOneInstantAcrossTheSpringGapAndAutumnOverlap() {
        val spring = LocalDate.of(2026, 3, 29)
        val autumn = LocalDate.of(2026, 10, 25)
        val cases = listOf(
            Triple(spring, 720.0, Instant.parse("2026-03-29T10:00:00Z")),
            Triple(spring, 150.0, Instant.parse("2026-03-29T01:30:00Z")),
            Triple(autumn, 150.0, Instant.parse("2026-10-25T00:30:00Z")),
            Triple(autumn, 720.0, Instant.parse("2026-10-25T11:00:00Z")),
        )
        for ((date, minutes, expected) in cases) {
            assertEquals(expected, SkySchedule.civilInstant(date, madrid, minutes))
            for (config in listOf(sunValencia, ScheduleConfig())) {
                val resolved = SkySchedule.resolve(palette, celestial, config, date, madrid, minutes)
                val direct = at(config, madrid, expected)
                assertEquals(direct.moon.illumination, resolved.moon.illumination, 1e-6f)
                assertEquals(0f, step(direct, resolved), 1e-6f)
            }
        }
    }

    @Test fun summerTwilightStarsUseTheRealElevationInSunMode() {
        val cfg = sunValencia.copy(latitude = 57.0, longitude = 0.0)
        val zone = ZoneId.of("UTC")
        val midnight = Instant.parse("2026-06-22T00:02:00Z")
        val sky = at(cfg, zone, midnight)
        assertEquals("sky-2330", sky.dominant.id)
        assertTrue(Solar.elevation(midnight, 57.0, 0.0) in -9.7..-9.4)
        assertTrue("night strength ${sky.starsOpacity}", sky.starsOpacity in 0.60f..0.70f)
        assertEquals(0f, at(cfg, zone, midnight.plusSeconds(3 * 3600)).starsOpacity, 0f)
    }

    @Test fun displayedTimesAreCivilTimesOfTheZone() {
        // Sunrise in Valencia on 2026-10-25 (after the change back to CET): UTC time plus one hour.
        val day = Solar.day(LocalDate.of(2026, 10, 25), 39.4699, -0.3763, madrid)
        val rise = day.sunrise!!
        val riseInstant = Instant.ofEpochSecond((day.epochAt(-day.offsetMinutes(Solar.HORIZON)!!) * 60).toLong())
        val ldt = LocalDateTime.ofInstant(riseInstant, madrid)
        assertEquals(ldt.hour * 60.0 + ldt.minute, rise, 1.0)
        // And the anchors the screens show are those civil minutes.
        val anchors = SkySchedule.sunAnchors(palette, LocalDate.of(2026, 10, 25), 39.4699, -0.3763, madrid)
        val first = anchors.first { it.sky.id == "sky-0647" }
        assertEquals(rise, first.minutes, 0.01)
    }

    @Test fun zoneChangeMovesTheAnchors() {
        val d = LocalDate.of(2026, 6, 21)
        val a = SkySchedule.sunAnchors(palette, d, 39.4699, -0.3763, madrid).first { it.sky.id == "sky-0647" }.minutes
        val b = SkySchedule.sunAnchors(palette, d, 39.4699, -0.3763, ZoneId.of("UTC")).first { it.sky.id == "sky-0647" }.minutes
        assertEquals(120.0, a - b, 0.01) // CEST is UTC+2
    }

    private fun chosenCity(lat: Double, lon: Double, name: String, zoneId: String): ScheduleConfig =
        AppSettings().withChosenPlace(lat, lon, name, zoneId = zoneId).toConfig()

    private fun assertCityDay(config: ScheduleConfig, expected: LocalDate): List<Anchor> {
        val cityZone = requireNotNull(config.cityZone)
        val cityNow = qaNow.withZoneSameInstant(cityZone)
        assertEquals(expected, cityNow.toLocalDate())
        val anchors = SkySchedule.anchors(palette, config, qaNow)
        val localDay = Solar.day(expected, config.latitude!!, config.longitude!!, cityZone)
        val phoneDay = Solar.day(expected, config.latitude, config.longitude, cityZone, qaNow.toLocalDate(), madrid)
        for ((order, localMinutes, phoneMinutes) in listOf(
            Triple(3, localDay.sunrise!!, phoneDay.sunrise!!),
            Triple(5, localDay.noonMinutes, phoneDay.noonMinutes),
            Triple(8, localDay.sunset!!, phoneDay.sunset!!),
        )) {
            assertEquals(expected, datedTime(localMinutes, expected).date)
            val anchor = anchors.single { it.sky.order == order }
            assertEquals(datedTime(phoneMinutes, qaNow.toLocalDate()), datedTime(anchor.minutes, qaNow.toLocalDate()))
        }
        val actual = at(config, madrid, qaNow.toInstant())
        val local = at(config.copy(cityZone = null), cityZone, qaNow.toInstant())
        assertEquals(local, actual)
        return anchors
    }

    @Test fun aucklandUsesDecemberSixAndLabelsNoonTomorrowInMadrid() {
        val today = qaNow.toLocalDate()
        val tomorrow = today.plusDays(1)
        val anchors = assertCityDay(chosenCity(-36.85, 174.76, "Auckland", "Pacific/Auckland"), tomorrow)
        val times = anchors.associate { it.sky.order to datedTime(it.minutes, today) }
        assertEquals(today, times.getValue(3).date)
        // The corrected day's noon is during 01:11 CET, which rounds to 01:12 on the display.
        assertTrue(anchors.single { it.sky.order == 5 }.minutes in 1511.0..<1512.0)
        assertEquals(72, times.getValue(5).minutes)
        assertEquals(tomorrow, times.getValue(8).date)
        assertEquals(tomorrow, times.getValue(10).date)
        assertEquals(R.string.time_today, relativeTimeLabel(times.getValue(3).date, today))
        assertEquals(R.string.time_tomorrow, relativeTimeLabel(times.getValue(5).date, today))
    }

    @Test fun tokyoShowsTheForthcomingSunriseNoonAndSunsetOfDecemberSix() {
        val anchors = assertCityDay(
            chosenCity(35.68, 139.69, "Tokyo", "Asia/Tokyo"), qaNow.toLocalDate().plusDays(1),
        )
        val nowMinutes = qaNow.hour * 60 + qaNow.minute
        assertTrue(anchors.filter { it.sky.order in listOf(3, 5, 8) }.all { it.minutes > nowMinutes })
    }

    @Test fun myLocationSavedInTokyoStillFollowsTokyoAfterThePhoneMovesToMadrid() {
        val saved = AppSettings().withChosenPlace(35.68, 139.69, AppSettings.PLACE_MINE).toConfig()
        val tokyo = chosenCity(35.68, 139.69, "Tokyo", "Asia/Tokyo")
        val selected = SkySchedule.selectSunDay(saved, qaNow)
        assertEquals(ZoneOffset.ofHours(9), selected.zone)
        assertEquals(LocalDate.of(2026, 12, 6), selected.date)
        assertTrue(selected.isDistant)
        assertEquals(
            SkySchedule.anchors(palette, tokyo, qaNow).map { it.epochMinutes },
            SkySchedule.anchors(palette, saved, qaNow).map { it.epochMinutes },
        )
        assertEquals(at(tokyo, madrid, qaNow.toInstant()), at(saved, madrid, qaNow.toInstant()))
    }

    @Test fun newYorkKeepsItsSolarDayInPhoenixAcrossTheAutumnClockChange() {
        val phoenix = ZoneId.of("America/Phoenix")
        val newYork = ZoneId.of("America/New_York")
        val config = chosenCity(40.71, -74.01, "New York", newYork.id)
        val date = LocalDate.of(2026, 11, 1)
        val noon = Solar.day(date, 40.71, -74.01, newYork).noonEpochMinutes
        for (time in listOf("05:59", "06:00", "06:59", "07:01")) {
            val now = Instant.parse("2026-11-01T$time:00Z").atZone(phoenix)
            val selected = SkySchedule.selectSunDay(config, now)
            assertEquals(newYork, selected.zone)
            assertEquals(date, selected.date)
            assertFalse(selected.isDistant)
            val anchor = SkySchedule.anchors(palette, config, now).single { it.sky.order == 5 }
            assertEquals(noon, requireNotNull(anchor.epochMinutes), 0.0)
        }
    }

    @Test fun honoluluUsesDecemberFiveAndLabelsItsSunsetTomorrowInMadrid() {
        val today = qaNow.toLocalDate()
        val config = chosenCity(21.31, -157.86, "Honolulu", "Pacific/Honolulu")
        val anchors = assertCityDay(config, today)
        val sunset = datedTime(anchors.single { it.sky.order == 8 }.minutes, today)
        assertEquals(R.string.time_tomorrow, relativeTimeLabel(sunset.date, today))

        val earlyInMadrid = qaNow.withHour(4)
        val yesterdaySunrise = SkySchedule.anchors(palette, config, earlyInMadrid).single { it.sky.order == 3 }
        assertEquals(R.string.time_yesterday, relativeTimeLabel(datedTime(yesterdaySunrise.minutes, today).date, today))
    }

    @Test fun madridKeepsItsOwnDayAndTimes() {
        val today = qaNow.toLocalDate()
        val config = chosenCity(40.416, -3.703, "Madrid", "Europe/Madrid")
        val anchors = assertCityDay(config, today)
        val previous = SkySchedule.anchors(palette, config.copy(cityZone = null), today, madrid)
        assertEquals(previous.map { it.minutes }, anchors.map { it.minutes })
        assertTrue(anchors.filter { it.sky.order in listOf(3, 5, 8) }.all { datedTime(it.minutes, today).date == today })
        assertTrue(relativeTimeLabel(today.minusDays(2), today) == null)
    }

    @Test fun nearbyCoordinatesKeepThePhoneDayWhileLondonKeepsItsOwnDay() {
        val now = qaNow.plusHours(4).plusMinutes(15)
        val date = LocalDate.of(2026, 12, 6)
        val myLocation = AppSettings().withChosenPlace(40.416, -3.703, AppSettings.PLACE_MINE)
        val nearby = myLocation.copy(placeName = "Saved Madrid coordinates")
        for (settings in listOf(myLocation, nearby)) {
            val config = settings.toConfig()
            assertEquals(SkySchedule.SunDaySelection(date, madrid, false), SkySchedule.selectSunDay(config, now))
        }
        val london = ZoneId.of("Europe/London")
        val config = chosenCity(51.508, -0.126, "London", london.id)
        assertEquals(SkySchedule.SunDaySelection(date.minusDays(1), london, false), SkySchedule.selectSunDay(config, now))
    }

    // ---- custom schedule: the affected anchor --------------------------------------------------

    @Test fun invalidCustomIsExactlyTheOriginalSchedule() {
        val bad = ScheduleConfig(mode = SkyMode.Auto(ScheduleKind.CUSTOM), customMinutes = mapOf("sky-0612" to 10))
        val zone = madrid
        val d = LocalDate.of(2026, 3, 20)
        val anchors = SkySchedule.anchors(palette, bad, d, zone)
        val original = SkySchedule.anchors(palette, ScheduleConfig(), d, zone)
        assertEquals(original.map { it.sky.id to it.minutes }, anchors.map { it.sky.id to it.minutes })
        // The moved anchor itself (Blue Hour) and the segments around it behave as the original.
        for (m in listOf(10.0, 4 * 60.0, 6 * 60 + 12.0, 6 * 60 + 30.0, 8 * 60.0)) {
            val s = SkySchedule.resolve(palette, celestial, bad, d, zone, m)
            val o = SkySchedule.resolve(palette, celestial, ScheduleConfig(), d, zone, m)
            assertEquals("minute $m", o.a.id, s.a.id)
            assertEquals("minute $m", o.b.id, s.b.id)
            assertEquals("minute $m", o.mix, s.mix, 1e-6f)
        }
    }

    @Test fun validCustomMovesOnlyItsOwnAnchor() {
        val custom = ScheduleConfig(mode = SkyMode.Auto(ScheduleKind.CUSTOM), customMinutes = mapOf("sky-0612" to 6 * 60 + 40))
        val d = LocalDate.of(2026, 3, 20)
        val anchors = SkySchedule.anchors(palette, custom, d, madrid)
        val original = SkySchedule.anchors(palette, ScheduleConfig(), d, madrid)
        for ((a, o) in anchors.zip(original)) {
            if (a.sky.id == "sky-0612") assertEquals(6 * 60 + 40.0, a.minutes, 1e-9) else assertEquals(o.minutes, a.minutes, 1e-9)
        }
        // At the original Blue Hour time the custom schedule is still on the way to it.
        val s = SkySchedule.resolve(palette, celestial, custom, d, madrid, 6 * 60 + 12.0)
        assertEquals("sky-0458", s.a.id)
        assertEquals("sky-0612", s.b.id)
        assertEquals((6 * 60 + 12 - (4 * 60 + 58)) / (6 * 60 + 40 - (4 * 60 + 58)).toFloat(), s.mix, 1e-4f)
        // At the new time it is exactly Blue Hour.
        val t = SkySchedule.resolve(palette, celestial, custom, d, madrid, 6 * 60 + 40.0)
        assertEquals("sky-0612", t.a.id)
        assertEquals(0f, t.mix, 1e-6f)
        // Far from the move nothing changed.
        val noon = SkySchedule.resolve(palette, celestial, custom, d, madrid, 12 * 60 + 4.0)
        assertEquals("sky-1204", noon.a.id)
    }

    // ---- the sun's path ----------------------------------------------------------------------------

    @Test fun sunCrossesTheBottomEdgeWhileLit() {
        val aspect = 1280f / 2856f
        val radiusH = celestial.radiusW * aspect // disc radius as a fraction of the height
        fun opacity(e: Float) = ColorMath.smoothstep(celestial.sunFadeFrom, celestial.sunFadeTo, e)
        // Reference positions above the horizon are the measured ones.
        assertEquals(0.856f, celestial.sunY(0f), 1e-6f)
        assertEquals(0.636f, celestial.sunY(18f), 0.002f)
        assertEquals(0.099f, celestial.sunY(62f), 0.002f)
        // Somewhere below the horizon the disc straddles the bottom edge at full opacity.
        val straddling = (0 downTo -8).map { it.toFloat() }.filter { e ->
            val y = celestial.sunY(e)
            y - radiusH < 1f && y + radiusH > 1f && opacity(e) >= 0.99f
        }
        assertTrue("no elevation shows the disc crossing the edge while fully lit", straddling.isNotEmpty())
        // It never fades while it is still entirely inside the picture.
        for (i in 0..80) {
            val e = -i / 10f
            val y = celestial.sunY(e)
            if (y + radiusH < 1f) assertEquals("fully inside at $e", 1f, opacity(e), 1e-6f)
        }
        // Gone by the time it is entirely out, and not drawn at Blue Hour (-6) or Dusk Violet (-8).
        assertTrue(celestial.sunY(-6f) - radiusH > 1f)
        assertEquals(0f, opacity(-6f), 1e-6f)
        assertEquals(0f, opacity(-8f), 1e-6f)
        // y only grows as the sun sinks.
        var last = celestial.sunY(0f)
        for (i in 1..80) {
            val y = celestial.sunY(-i / 10f)
            assertTrue(y > last)
            last = y
        }
    }
}
