package es.skyhours.app.sky

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MoonPathTest {
    private val palette = TestData.palette
    private val celestial = TestData.celestial

    private class Place(val lat: Double, val lon: Double, zoneId: String) {
        val zone: ZoneId = ZoneId.of(zoneId)
        val config = ScheduleConfig(SkyMode.Auto(ScheduleKind.SUN), latitude = lat, longitude = lon)
    }

    private val madrid = Place(40.4165, -3.7026, "Europe/Madrid")
    private val quito = Place(-0.18, -78.47, "America/Guayaquil")
    private val sydney = Place(-33.87, 151.21, "Australia/Sydney")
    private val tromso = Place(69.65, 18.96, "Europe/Oslo")

    private fun state(place: Place, at: Instant, config: ScheduleConfig = place.config) =
        SkySchedule.resolveAt(palette, celestial, config, at, place.zone)

    @Test fun moonPositionAtRiseAndSetMatchesTheAnnouncedEvent() {
        for (place in listOf(madrid, quito, sydney)) {
            val start = Instant.parse("2026-12-23T12:00:00Z")
            val first = requireNotNull(MoonPhase.nextEvent(start, place.lat, place.lon))
            val second = requireNotNull(MoonPhase.nextEvent(first.at.plusSeconds(5), place.lat, place.lon))
            assertTrue(first.rising != second.rising)
            for (event in listOf(first, second)) {
                val (alt, hour, dec) = MoonPhase.position(event.at, place.lat, place.lon).let {
                    Triple(it.altitude, it.hourAngle, it.declination)
                }
                assertEquals(MoonPhase.HORIZON, alt, 0.001)
                val p = requireNotNull(SkyPath.progress(hour, dec, place.lat, MoonPhase.HORIZON))
                assertEquals(if (event.rising) 0.0 else 1.0, p, 0.02)
                val projected = state(place, event.at)
                assertEquals(celestial.moonPath.y0, projected.moonY, 0.002f)
                assertEquals(SkyPath.x(p, place.lat >= 0.0, celestial.moonPath.arc), projected.moonX, 1e-6f)
            }
        }
    }

    @Test fun aYearOfMoonPositionsStaysFiniteAndAvoidsTheSun() {
        for (place in listOf(madrid, quito, sydney, tromso)) {
            val start = LocalDate.of(2026, 1, 1).atStartOfDay(place.zone).toInstant()
            var coveredNight = false
            var coveredMoonlessNight = false
            for (minute in 0 until 365 * 1440 step 10) {
                val current = state(place, start.plusSeconds(minute * 60L))
                assertTrue("moon position at ${place.zone} + ${minute}min", current.moonX.isFinite() && current.moonY in 0.05f..1.3f)
                assertTrue("both discs at ${place.zone} + ${minute}min", current.sunOpacity == 0f || current.moonOpacity == 0f)
                if (current.sunElevation <= celestial.moonPath.sunFadeTo) {
                    coveredNight = coveredNight || current.moonOpacity == 1f
                    coveredMoonlessNight = coveredMoonlessNight || current.moonOpacity == 0f
                }
            }
            assertTrue("expected nights with and without a moon in ${place.zone}", coveredNight && coveredMoonlessNight)
        }
    }

    @Test fun theVisibleMoonArcIsContinuousIncludingCircumpolarNights() {
        val places = listOf(
            madrid, quito, sydney, tromso,
            Place(80.0, 0.0, "UTC"), Place(-80.0, 0.0, "UTC"),
            Place(85.0, 0.0, "UTC"), Place(-85.0, 0.0, "UTC"),
            Place(89.14, -65.0, "UTC"), Place(-89.14, 65.0, "UTC"),
        )
        for (place in places) {
            for (month in 1..12) {
                val day = LocalDate.of(2026, month, 20)
                val start = day.atStartOfDay(place.zone).toInstant()
                var previous = state(place, start.minusSeconds(180))
                for (minute in 0..1440 step 3) {
                    val current = state(place, start.plusSeconds(minute * 60L))
                    if (previous.moonOpacity > 0f && current.moonOpacity > 0f) {
                        assertTrue("${place.lat} $day $minute: ${previous.moonX} to ${current.moonX}",
                            abs(current.moonX - previous.moonX) < 0.02f)
                    }
                    previous = current
                }
            }
        }
    }

    @Test fun aGrazingArcNearTheNorthPoleMovesLessThanTwoPercentInThreeMinutes() {
        val place = Place(89.14, -65.0, "UTC")
        val at = Instant.parse("2026-12-17T00:00:00Z")
        val before = state(place, at)
        val after = state(place, at.plusSeconds(180))
        assertTrue(before.moonOpacity > 0f && after.moonOpacity > 0f)
        assertTrue(abs(after.moonX - before.moonX) < 0.02f)
    }

    @Test fun theSouthernMoonTravelsLeftAndKeepsTheSouthernLitSide() {
        val start = Instant.parse("2026-12-23T08:00:00Z")
        val event = requireNotNull(MoonPhase.nextEvent(start, sydney.lat, sydney.lon))
        assertTrue(event.rising)
        val early = state(sydney, event.at.plusSeconds(2 * 3600))
        val late = state(sydney, event.at.plusSeconds(3 * 3600))
        assertTrue(early.moonOpacity > 0f && late.moonOpacity > 0f)
        assertTrue(early.moonX > late.moonX)
        assertEquals(!late.moon.waxing, late.moon.litRight)
        assertEquals(MoonPhase.lookAt(event.at.plusSeconds(3 * 3600), north = false).illumination, late.moon.illumination, 0f)
    }

    @Test fun fallbackAndFixedSkiesRetainTheirReferencePositionsAndOpacity() {
        val at = Instant.parse("2026-12-24T00:00:00Z")
        val config = madrid.config.copy(mode = SkyMode.Auto(ScheduleKind.ORIGINAL))
        val atNight = state(madrid, at, config.copy(moonReal = false))
        val noPlace = state(madrid, at, config.copy(latitude = null, longitude = null))
        val midnight = palette.require("sky-2330")
        val fixed = state(madrid, at, madrid.config.copy(mode = SkyMode.Fixed(midnight.id)))
        val still = SkySchedule.fixedState(celestial, midnight)
        for (frame in listOf(atNight, noPlace, fixed, still)) {
            assertEquals(celestial.moonX, frame.moonX, 0f)
            assertEquals(celestial.moonY, frame.moonY, 0f)
            assertEquals(1f, frame.moonOpacity, 0f)
        }
        assertEquals(state(madrid, at, config.copy(latitude = null, longitude = null, moonReal = false)).moonOpacity,
            noPlace.moonOpacity, 0f)
        assertEquals(celestial.moonStaticIllumination, still.moon.illumination, 0f)
        val custom = state(madrid, at, config.copy(mode = SkyMode.Auto(ScheduleKind.CUSTOM)))
        val real = state(madrid, at, config)
        assertEquals(real.moonX, custom.moonX, 0f)
        assertEquals(real.moonY, custom.moonY, 0f)
        assertEquals(real.moonOpacity, custom.moonOpacity, 0f)
        assertTrue(real.moonX != celestial.moonX)
    }
}
