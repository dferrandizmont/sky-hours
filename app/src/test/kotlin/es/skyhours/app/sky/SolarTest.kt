package es.skyhours.app.sky

import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SolarTest {
    private fun hm(h: Int, m: Int, s: Int = 0) = h * 60.0 + m + s / 60.0

    private fun check(label: String, expectedUtcMinutes: Double, actual: Double?) {
        assertNotNull("$label missing", actual)
        assertEquals(label, expectedUtcMinutes, actual!!, 2.0)
    }

    /** Reference values: sunrise-sunset.org (UTC), checked against the NOAA calculator. */
    @Test fun valenciaSolstices() {
        val lat = 39.4699
        val lon = -0.3763
        Solar.day(LocalDate.of(2026, 6, 21), lat, lon, ZoneOffset.UTC).let {
            check("rise", hm(4, 34, 32), it.sunrise)
            check("set", hm(19, 32, 7), it.sunset)
            check("noon", hm(12, 3, 20), it.noonMinutes)
        }
        Solar.day(LocalDate.of(2026, 12, 21), lat, lon, ZoneOffset.UTC).let {
            check("rise", hm(7, 18, 4), it.sunrise)
            check("set", hm(16, 41, 3), it.sunset)
            check("noon", hm(11, 59, 34), it.noonMinutes)
        }
    }

    @Test fun madridSolstices() {
        val lat = 40.4168
        val lon = -3.7038
        Solar.day(LocalDate.of(2026, 6, 21), lat, lon, ZoneOffset.UTC).let {
            check("rise", hm(4, 44, 45), it.sunrise)
            check("set", hm(19, 48, 31), it.sunset)
        }
        Solar.day(LocalDate.of(2026, 12, 21), lat, lon, ZoneOffset.UTC).let {
            check("rise", hm(7, 34, 17), it.sunrise)
            check("set", hm(16, 51, 28), it.sunset)
        }
    }

    @Test fun localZoneShiftsTheClock() {
        val madrid = ZoneId.of("Europe/Madrid")
        val d = Solar.day(LocalDate.of(2026, 6, 21), 40.4168, -3.7038, madrid) // CEST = UTC+2
        check("rise local", hm(4, 44, 45) + 120, d.sunrise)
        val w = Solar.day(LocalDate.of(2026, 12, 21), 40.4168, -3.7038, madrid) // CET = UTC+1
        check("set local", hm(16, 51, 28) + 60, w.sunset)
    }

    @Test fun tromsoPolarDayAndNight() {
        val oslo = ZoneId.of("Europe/Oslo")
        val june = Solar.day(LocalDate.of(2026, 6, 21), 69.6492, 18.9553, oslo)
        assertNull(june.sunrise)
        assertTrue(june.isPolarDay())
        assertTrue(june.midnightElevation > 0)
        assertEquals(43.8, june.noonElevation, 0.5)
        val dec = Solar.day(LocalDate.of(2026, 12, 21), 69.6492, 18.9553, oslo)
        assertNull(dec.sunrise)
        assertTrue(dec.isPolarNight())
        assertEquals(-3.1, dec.noonElevation, 0.5)
        // Tromso solar noon in June: 10:46 UTC (reference).
        check("june noon", hm(10, 45, 59) + 120, june.noonMinutes)
        // Civil twilight begins at 08:31 UTC in December (reference): sun at -6.
        check("dec -6", hm(8, 31, 12) + 60, dec.noonMinutes - dec.offsetMinutes(-6.0)!!)
    }

    @Test fun neverNanOnTheWholeGlobe() {
        val zone = ZoneOffset.UTC
        var lat = -90.0
        while (lat <= 90.0) {
            for (lon in listOf(-180.0, -90.0, 0.0, 90.0, 179.9)) {
                for (month in 1..12) {
                    val d = Solar.day(LocalDate.of(2026, month, 15), lat, lon, zone)
                    assertTrue(d.noonMinutes.isFinite())
                    assertTrue(d.declination.isFinite())
                    d.offsetMinutes(-6.0)?.let { assertTrue(it.isFinite() && abs(it) <= 720.0) }
                }
            }
            lat += 7.5
        }
    }
}
