package es.skyhours.app.sky

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset.UTC
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SkyPathTest {
    private val arc = TestData.celestial.sunArc

    @Test fun progressMatchesSolarRiseTransitAndSetAcrossSeasons() {
        val places = listOf(
            Triple(40.4165, -3.7026, "Europe/Madrid"),
            Triple(-0.18, -78.47, "America/Guayaquil"),
            Triple(-33.87, 151.21, "Australia/Sydney"),
            Triple(64.15, -21.94, "Atlantic/Reykjavik"),
        )
        val dates = listOf("2026-03-20", "2026-06-21", "2026-09-23", "2026-12-21").map(LocalDate::parse)
        for ((lat, lon, zone) in places) for (date in dates) {
            val day = Solar.day(date, lat, lon, ZoneId.of(zone))
            val offset = requireNotNull(day.offsetMinutes(Solar.HORIZON))
            val events = listOf(day.sunrise!! to -offset, day.noonMinutes to 0.0, day.sunset!! to offset)
            for ((i, event) in events.withIndex()) {
                val (civilMinutes, epochOffset) = event
                assertEquals(civilMinutes, day.toCivilMinutes(day.epochAt(epochOffset)), 1e-8)
                val instant = Instant.ofEpochMilli(Math.round(day.epochAt(epochOffset) * 60_000))
                val (h, dec) = Solar.hourAngleAndDeclination(instant, lon)
                assertEquals("$zone $date $instant", i * 0.5, SkyPath.progress(h, dec, lat, Solar.HORIZON)!!, 0.01)
            }
        }
    }

    @Test fun daylightTravelsInOppositeDirectionsAcrossHemispheres() {
        val date = LocalDate.of(2026, 3, 20)
        for (lat in listOf(-40.0, -23.0, 0.0, 23.0, 40.0)) {
            val day = Solar.day(date, lat, 0.0, UTC)
            val rise = requireNotNull(day.offsetMinutes(Solar.HORIZON))
            val xs = (0..100).map {
                val utc = day.epochAt(-rise + 2.0 * rise * it / 100)
                val (h, dec) = Solar.hourAngleAndDeclination(Instant.ofEpochSecond((utc * 60).toLong()), 0.0)
                SkyPath.xAt(h, dec, lat, Solar.HORIZON, arc)
            }
            assertTrue("$lat $xs", xs.zipWithNext().all { (a, b) -> if (lat >= 0.0) a < b else a > b })
        }
    }

    @Test fun polarBlendMeetsBothFormulasAndWrapsAtSolarMidnight() {
        val lat = 66.0
        val dec = 23.0
        val phi = Math.toRadians(lat)
        val delta = Math.toRadians(dec)
        fun altitude(angle: Double): Double = Math.toDegrees(kotlin.math.asin(
            kotlin.math.sin(phi) * kotlin.math.sin(delta) +
                kotlin.math.cos(phi) * kotlin.math.cos(delta) * kotlin.math.cos(Math.toRadians(angle)),
        ))
        val h = 70.0
        val crossing = SkyPath.x(0.5 + h / 270.0, true, arc)
        val polar = SkyPath.circumpolarX(h, true, arc)
        assertEquals((crossing + polar) / 2f, SkyPath.xAt(h, dec, lat, altitude(135.0), arc), 1e-6f)
        assertEquals(0.5f, SkyPath.xAt(-180.0, dec, lat, altitude(151.0), arc), 1e-6f)
        assertEquals(0.5f, SkyPath.xAt(180.0, dec, lat, altitude(151.0), arc), 1e-6f)
    }
}
