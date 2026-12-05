package es.skyhours.app.sky

import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.LocalDate
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MoonPhaseTest {
    // New and full moons of 2026 (UTC), from the USNO / timeanddate tables. The solar eclipses of
    // 2026-02-17 and 2026-08-12 and the lunar ones of 2026-03-03 and 2026-08-28 fall on four of them.
    private val newMoons = listOf(
        "2026-01-18T19:52:00Z", "2026-02-17T12:01:00Z", "2026-03-19T01:23:00Z", "2026-04-17T11:52:00Z",
        "2026-05-16T20:01:00Z", "2026-06-15T02:54:00Z", "2026-07-14T09:44:00Z", "2026-08-12T17:37:00Z",
        "2026-09-11T03:27:00Z", "2026-10-10T15:50:00Z", "2026-11-09T07:02:00Z", "2026-12-09T00:52:00Z",
    )
    private val fullMoons = listOf(
        "2026-01-03T10:03:00Z", "2026-02-01T22:09:00Z", "2026-03-03T11:38:00Z", "2026-04-02T02:12:00Z",
        "2026-05-01T17:23:00Z", "2026-05-31T08:45:00Z", "2026-06-29T23:57:00Z", "2026-07-29T14:36:00Z",
        "2026-08-28T04:18:00Z", "2026-09-26T16:49:00Z", "2026-10-26T04:12:00Z", "2026-11-24T14:53:00Z",
        "2026-12-24T01:28:00Z",
    )
    private val firstQuarters = listOf("2026-01-26T04:47:00Z", "2026-08-20T02:46:00Z")
    private val lastQuarters = listOf("2026-01-10T15:48:00Z")

    private fun wrap(deg: Double) = ((deg + 180.0) % 360.0 + 360.0) % 360.0 - 180.0

    /** Refine the phase crossing near the ephemeris time down to one second. */
    private fun nearest(around: Instant, target: Double): Instant {
        var lo = around.minus(Duration.ofHours(24))
        var hi = around.plus(Duration.ofHours(24))
        fun error(at: Instant) = wrap(MoonPhase.elongation(at) - target)
        assertTrue(error(lo) < 0 && error(hi) > 0)
        while (hi.epochSecond - lo.epochSecond > 1) {
            val mid = lo.plusSeconds((hi.epochSecond - lo.epochSecond) / 2)
            if (error(mid) < 0) lo = mid else hi = mid
        }
        return hi
    }

    private fun assertPhases(label: String, times: List<String>, target: Double) {
        var worst = 0.0
        for (s in times) {
            val expected = Instant.parse(s)
            val found = nearest(expected, target)
            val minutes = abs(Duration.between(expected, found).seconds) / 60.0
            worst = maxOf(worst, minutes)
            assertTrue("$label $s: found $found, $minutes min away", minutes < 60.0)
        }
        println("moon[$label]: worst error ${"%.1f".format(worst)} min over ${times.size} dates")
    }

    @Test fun newMoonsOf2026() = assertPhases("new", newMoons, 0.0)
    @Test fun fullMoonsOf2026() = assertPhases("full", fullMoons, 180.0)
    @Test fun firstQuartersOf2026() = assertPhases("first quarter", firstQuarters, 90.0)
    @Test fun lastQuartersOf2026() = assertPhases("last quarter", lastQuarters, 270.0)

    @Test fun illuminationAtTheKnownPhases() {
        assertEquals(0.0, MoonPhase.illumination(Instant.parse("2026-02-17T12:01:00Z")), 0.01)
        assertEquals(1.0, MoonPhase.illumination(Instant.parse("2026-03-03T11:38:00Z")), 0.01)
        assertEquals(0.5, MoonPhase.illumination(Instant.parse("2026-01-26T04:47:00Z")), 0.03)
        assertTrue(MoonPhase.isWaxing(Instant.parse("2026-01-26T04:47:00Z")))
        assertFalse(MoonPhase.isWaxing(Instant.parse("2026-01-10T15:48:00Z")))
        assertTrue(MoonPhase.isWaxing(Instant.parse("2026-02-20T12:00:00Z"))) // 3 days after new
        assertFalse(MoonPhase.isWaxing(Instant.parse("2026-03-06T12:00:00Z"))) // 3 days after full
    }

    @Test fun illuminationIsContinuousOverALunation() {
        var t = Instant.parse("2026-06-01T00:00:00Z")
        var prev = MoonPhase.illumination(t)
        var min = 1.0
        var max = 0.0
        val end = t.plus(Duration.ofDays(31))
        while (t < end) {
            t = t.plus(Duration.ofMinutes(1))
            val k = MoonPhase.illumination(t)
            assertTrue("jump of ${abs(k - prev)} at $t", abs(k - prev) < 1e-3)
            min = minOf(min, k); max = maxOf(max, k)
            prev = k
        }
        assertTrue(min < 0.002 && max > 0.998)
    }

    @Test fun theAgeOfALunationIsTheSynodicMonth() {
        val a = Instant.parse("2026-02-17T12:01:00Z")
        val b = Instant.parse("2026-03-19T01:23:00Z")
        val days = Duration.between(a, b).toMinutes() / 1440.0
        assertEquals(MoonPhase.SYNODIC_DAYS, days, 0.6)
    }

    @Test fun namesFollowTheLookAndTheHemisphere() {
        assertEquals(PhaseName.NEW, MoonPhase.nameOf(MoonLook(0.01f, true)))
        assertEquals(PhaseName.WAXING_CRESCENT, MoonPhase.nameOf(MoonLook(0.34f, true)))
        assertEquals(PhaseName.FIRST_QUARTER, MoonPhase.nameOf(MoonLook(0.5f, true)))
        assertEquals(PhaseName.WAXING_GIBBOUS, MoonPhase.nameOf(MoonLook(0.8f, true)))
        assertEquals(PhaseName.FULL, MoonPhase.nameOf(MoonLook(0.99f, false)))
        assertEquals(PhaseName.WANING_GIBBOUS, MoonPhase.nameOf(MoonLook(0.8f, false)))
        assertEquals(PhaseName.LAST_QUARTER, MoonPhase.nameOf(MoonLook(0.5f, false)))
        assertEquals(PhaseName.WANING_CRESCENT, MoonPhase.nameOf(MoonLook(0.2f, false)))
        // The lit side: waxing is right in the north, left in the south; waning the other way.
        assertTrue(MoonLook(0.3f, waxing = true, north = true).litRight)
        assertFalse(MoonLook(0.3f, waxing = true, north = false).litRight)
        assertFalse(MoonLook(0.3f, waxing = false, north = true).litRight)
        assertTrue(MoonLook(0.3f, waxing = false, north = false).litRight)
        assertTrue(MoonLook.CRESCENT.litRight)
        assertTrue(MoonLook.CRESCENT.illumination in 0.35f..0.45f)
    }

    // ---- moonrise and moonset ----------------------------------------------------------------

    private val madrid = ZoneId.of("Europe/Madrid")
    private val lat = 40.4165
    private val lon = -3.7026

    private fun local(i: java.time.Instant, zone: ZoneId = madrid) = i.atZone(zone).let { it.hour * 60.0 + it.minute }

    private fun circular(a: Double, b: Double): Double = abs(((a - b + 720.0) % 1440.0) - 720.0)

    @Test fun theFullMoonRisesAroundSunset() {
        // 2026-12-23: the evening before the full moon of 2026-12-24 01:28 UTC
        val start = LocalDate.of(2026, 12, 23).atTime(12, 0).atZone(madrid).toInstant()
        val e = MoonPhase.nextEvent(start, lat, lon)!!
        val sunset = Solar.day(LocalDate.of(2026, 12, 23), lat, lon, madrid).sunset!!
        println("moon: full moon rises ${local(e.at).toInt() / 60}:${"%02d".format(local(e.at).toInt() % 60)}, sunset ${(sunset / 60).toInt()}:${"%02d".format(sunset.toInt() % 60)}")
        assertTrue("rise expected", e.rising)
        assertTrue("moonrise ${local(e.at)} vs sunset $sunset", circular(local(e.at), sunset) < 80)
    }

    @Test fun theNewMoonRisesWithTheSun() {
        // new moon 2026-12-09 00:52 UTC: it rises close to sunrise that morning
        val start = LocalDate.of(2026, 12, 9).atTime(0, 0).atZone(madrid).toInstant()
        val e = MoonPhase.nextEvent(start, lat, lon)!!
        val sunrise = Solar.day(LocalDate.of(2026, 12, 9), lat, lon, madrid).sunrise!!
        assertTrue(e.rising)
        assertTrue("moonrise ${local(e.at)} vs sunrise $sunrise", circular(local(e.at), sunrise) < 100)
    }

    @Test fun theFirstQuarterSetsAroundSolarMidnight() {
        // first quarter 2026-12-17 06:00 UTC: it crosses the meridian about 6 h after the sun and sets 6 h later,
        // i.e. around solar midnight, which in Madrid (18.7 degrees west of the CET meridian) is ~01:15 on the clock
        val start = LocalDate.of(2026, 12, 17).atTime(19, 0).atZone(madrid).toInstant()
        val e = MoonPhase.nextEvent(start, lat, lon)!!
        assertTrue(!e.rising)
        assertTrue("moonset ${local(e.at)}", circular(local(e.at), 90.0) < 60)
    }

    @Test fun riseToRiseIsAboutAnHourLessThanTwoHalvesOfADay() {
        var t = LocalDate.of(2026, 12, 3).atTime(0, 0).atZone(madrid).toInstant()
        val rises = ArrayList<java.time.Instant>()
        var guard = 0
        while (rises.size < 6 && guard++ < 40) {
            val e = MoonPhase.nextEvent(t, lat, lon) ?: break
            if (e.rising) rises += e.at
            t = e.at.plusSeconds(600)
        }
        assertEquals(6, rises.size)
        for (i in 1 until rises.size) {
            val hours = java.time.Duration.between(rises[i - 1], rises[i]).toMinutes() / 60.0
            assertTrue("interval $hours h", hours in 24.0..25.7)
        }
    }

    @Test fun theFullMoonOfDecemberClimbsHighInTheWinterNight() {
        // transit altitude = 90 - latitude + declination (about +28 at the winter full moon): ~78 degrees
        var best = -90.0
        val t0 = LocalDate.of(2026, 12, 24).atTime(0, 0).atZone(madrid).toInstant()
        for (m in 0 until 24 * 60 step 5) best = maxOf(best, MoonPhase.altitude(t0.plusSeconds(m * 60L), lat, lon))
        assertTrue("max altitude $best", best in 72.0..82.0)
    }

    @Test fun positionPreservesTheGeocentricAltitudeAndExposesNormalizedAngles() {
        val at = Instant.parse("2026-12-24T01:28:00Z")
        val position = MoonPhase.position(at, lat, lon)
        assertEquals(MoonPhase.altitude(at, lat, lon), position.altitude, 1e-12)
        assertEquals(69.898981, position.altitude, 1e-6)
        assertEquals(18.479810, position.hourAngle, 1e-6)
        assertEquals(27.314865, position.declination, 1e-6)
    }

    @Test fun southernAndPolarPlacesWork() {
        val t = java.time.Instant.parse("2026-12-24T12:00:00Z")
        assertNotNull(MoonPhase.nextEvent(t, -33.87, 151.21)) // Sydney
        MoonPhase.nextEvent(t, 78.22, 15.65) // Longyearbyen: may be null in a polar spell, but never throws
        assertTrue(MoonPhase.altitude(t, -90.0, 0.0) in -90.0..90.0)
    }

    @Test fun bothPolarCrossingsCanFitBetweenTwoFiveMinuteSamples() {
        // A grazing lunar transit at 80.72321875° N, 15° E. Reference times come from finding
        // both +0.125° crossings with one-second altitude samples around upper culmination.
        val start = Instant.parse("2026-03-06T00:31:45Z")
        val latitude = 80.7232187548
        val longitude = 15.0
        assertTrue(MoonPhase.altitude(start, latitude, longitude) < 0.125)
        assertTrue(MoonPhase.altitude(start.plusSeconds(300), latitude, longitude) < 0.125)
        val rise = MoonPhase.nextEvent(start, latitude, longitude)!!
        assertTrue(rise.rising)
        assertTrue(abs(Duration.between(Instant.parse("2026-03-06T00:33:17Z"), rise.at).toMillis()) < 1000)
        val set = MoonPhase.nextEvent(rise.at.plusMillis(1), latitude, longitude)!!
        assertFalse(set.rising)
        assertTrue(abs(Duration.between(Instant.parse("2026-03-06T00:35:16Z"), set.at).toMillis()) < 1000)
    }
}
