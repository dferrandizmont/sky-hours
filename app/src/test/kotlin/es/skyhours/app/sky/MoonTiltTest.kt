package es.skyhours.app.sky

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The real moon tilt: the bright limb points at the sun as seen from the place. The reference here does not use the
 * production formula (Meeus position angle minus parallactic angle): it puts sun and moon in the horizon frame and
 * measures, in the tangent plane of the moon, the angle from "up" (towards the zenith) to the direction of the sun.
 */
class MoonTiltTest {
    private val palette = TestData.palette
    private val celestial = TestData.celestial

    private class City(val name: String, val lat: Double, val lon: Double, val zone: ZoneId)

    private val madrid = City("Madrid", 40.4168, -3.7038, ZoneId.of("Europe/Madrid"))
    private val quito = City("Quito", -0.1807, -78.4678, ZoneId.of("America/Guayaquil"))
    private val sydney = City("Sydney", -33.8688, 151.2093, ZoneId.of("Australia/Sydney"))
    private val tromso = City("Tromso", 69.6496, 18.9560, ZoneId.of("Europe/Oslo"))
    private val cities = listOf(madrid, quito, sydney, tromso)

    // ---- reference: horizon frame ------------------------------------------------------------------------

    private class Vec(val x: Double, val y: Double, val z: Double) {
        operator fun minus(o: Vec) = Vec(x - o.x, y - o.y, z - o.z)
        operator fun times(k: Double) = Vec(x * k, y * k, z * k)
        infix fun dot(o: Vec) = x * o.x + y * o.y + z * o.z
        fun unit() = (this dot this).let { Vec(x / sqrt(it), y / sqrt(it), z / sqrt(it)) }
    }

    /** x north, y east, z up. */
    private fun horizon(hourAngleDeg: Double, decDeg: Double, latDeg: Double): Triple<Vec, Double, Double> {
        val h = Math.toRadians(hourAngleDeg)
        val d = Math.toRadians(decDeg)
        val phi = Math.toRadians(latDeg)
        val sinAlt = sin(phi) * sin(d) + cos(phi) * cos(d) * cos(h)
        val az = atan2(-cos(d) * sin(h), sin(d) * cos(phi) - cos(d) * sin(phi) * cos(h))
        val alt = Math.asin(sinAlt.coerceIn(-1.0, 1.0))
        return Triple(Vec(cos(alt) * cos(az), cos(alt) * sin(az), sin(alt)), az, alt)
    }

    /** Degrees clockwise from up of the direction from the moon to the sun, as a person looking at the moon sees it. */
    private fun sunFromMoon(instant: Instant, city: City): Double {
        val position = MoonPhase.position(instant, city.lat, city.lon)
        val (sunHour, sunDec) = Solar.hourAngleAndDeclination(instant, city.lon)
        val (m, az, _) = horizon(position.hourAngle, position.declination, city.lat)
        val (s, _, _) = horizon(sunHour, sunDec, city.lat)
        val zenith = Vec(0.0, 0.0, 1.0)
        val up = (zenith - m * (zenith dot m)).unit()
        val right = Vec(-sin(az), cos(az), 0.0) // increasing azimuth is to the right of someone facing the moon
        val toSun = s - m * (s dot m)
        return Math.toDegrees(atan2(toSun dot right, toSun dot up))
    }

    private fun wrap(deg: Double) = ((deg + 180.0).mod(360.0)) - 180.0

    private fun lookAndTilt(instant: Instant, city: City): Triple<MoonLook, MoonPhase.Position, Float> {
        val (position, look) = MoonPhase.positionAndLook(instant, city.lat, city.lon)
        return Triple(look, position, look.tiltDegrees)
    }

    /** Where the bright limb is on screen, clockwise from up, once the production tilt has been applied. */
    private fun limbOnScreen(look: MoonLook) = (if (look.litRight) 90.0 else -90.0) + look.tiltDegrees

    private fun checkAgainstReference(instant: Instant, city: City, label: String): Boolean {
        val (look, position, _) = lookAndTilt(instant, city)
        if (position.altitude > 78.0) return false // the blend towards the vertical look begins at 80 degrees
        val expected = sunFromMoon(instant, city)
        val diff = abs(wrap(limbOnScreen(look) - expected))
        assertTrue("$label ${city.name} $instant: limb ${limbOnScreen(look)} vs sun $expected (alt ${position.altitude})", diff < 0.6)
        return true
    }

    // ---- days of each phase, and the hours of rise, transit and set ---------------------------------------

    /** Days (UTC noon) whose elongation lies in [from, to] degrees: the waxing (60-120) or waning (240-300) half. */
    private fun daysWithElongation(from: Double, to: Double, count: Int): List<Instant> {
        val out = ArrayList<Instant>()
        var day = LocalDate.of(2026, 12, 1)
        while (out.size < count) {
            val noon = day.atTime(12, 0).toInstant(ZoneOffset.UTC)
            if (MoonPhase.elongation(noon) in from..to) out += noon
            day = day.plusDays(1)
            check(day.year < 2028)
        }
        return out
    }

    private class Passage(val rise: Instant?, val transit: Instant?, val set: Instant?)

    /** Rise, highest point and set of the moon within about a day from [from], by the real events of MoonPhase. */
    private fun passage(city: City, from: Instant): Passage {
        var rise: Instant? = null
        var set: Instant? = null
        var t = from
        repeat(4) {
            val event = MoonPhase.nextEvent(t, city.lat, city.lon) ?: return@repeat
            if (event.at > from.plusSeconds(30 * 3600L)) return@repeat
            if (event.rising && rise == null) rise = event.at
            if (!event.rising && set == null) set = event.at
            t = event.at.plusSeconds(120)
        }
        // Highest point: the moon is up between the rise and the next set; search that span in 5 minute steps.
        var transit: Instant? = null
        val start = rise ?: from
        val end = set?.takeIf { rise == null || it > rise!! } ?: start.plusSeconds(14 * 3600L)
        var best = -100.0
        var at = start
        while (at < end) {
            val altitude = MoonPhase.altitude(at, city.lat, city.lon)
            if (altitude > best) { best = altitude; transit = at }
            at = at.plusSeconds(300)
        }
        if (best <= 0.0) transit = null
        return Passage(rise?.plusSeconds(180), transit, set?.minusSeconds(180)) // just after rising, just before setting
    }

    @Test fun brightLimbPointsAtTheSunInFourCities() {
        val waxing = daysWithElongation(60.0, 120.0, 3)
        val waning = daysWithElongation(240.0, 300.0, 3)
        for (city in cities) {
            var checked = 0
            for (phase in listOf("waxing" to waxing, "waning" to waning)) {
                for (day in phase.second) {
                    val p = passage(city, day)
                    for ((name, instant) in listOf("rise" to p.rise, "transit" to p.transit, "set" to p.set)) {
                        if (instant != null && checkAgainstReference(instant, city, "${phase.first} $name")) checked++
                    }
                }
            }
            // Tromso has no moonrise some days; Quito's transit may sit in the zenith blend: still plenty are checked.
            assertTrue("${city.name} checked only $checked moments", checked >= 8)
        }
    }

    @Test fun anyMomentOfTheMonthMatchesTheReferenceOutsideTheZenith() {
        var checked = 0
        for (city in cities) {
            var instant = LocalDate.of(2026, 12, 18).atStartOfDay().toInstant(ZoneOffset.UTC)
            repeat(31 * 8) {
                val (_, position, _) = lookAndTilt(instant, city)
                if (position.altitude > -5.0 && checkAgainstReference(instant, city, "month")) checked++
                instant = instant.plusSeconds(3 * 3600L + 17 * 60)
            }
        }
        assertTrue(checked > 300)
    }

    // ---- what a person sees --------------------------------------------------------------------------------

    @Test fun waxingCrescentAtDuskInMadridLeansDownTowardsTheSetSun() {
        // 2 days after the new moon of 9 Dec 2026, late afternoon: the moon is in the south-west, the sun lower and to the right.
        val dusk = LocalDate.of(2026, 12, 11).atTime(17, 15).atZone(madrid.zone).toInstant()
        val (look, position, _) = lookAndTilt(dusk, madrid)
        assertTrue(look.waxing && look.illumination in 0.05f..0.5f)
        assertTrue(position.altitude > 5.0)
        val limb = limbOnScreen(look)
        assertTrue("limb $limb should point down and to the right", wrap(limb) in 95.0..175.0)
    }

    @Test fun waningMoonAtDawnInMadridLeansDownTowardsTheRisingSun() {
        val dawn = LocalDate.of(2026, 12, 4).atTime(7, 0).atZone(madrid.zone).toInstant()
        val (look, position, _) = lookAndTilt(dawn, madrid)
        assertFalse(look.waxing)
        assertTrue("alt ${position.altitude}", position.altitude > 5.0)
        val limb = limbOnScreen(look)
        assertTrue("limb $limb should point down and to the left", wrap(limb) in -175.0..-95.0)
    }

    @Test fun southernHemisphereMirrorsTheNorth() {
        // A waxing crescent after sunset in Sydney is lit on its left-hand side, down towards the sun (the old look agreed).
        val evening = LocalDate.of(2026, 12, 11).atTime(20, 30).atZone(sydney.zone).toInstant()
        val (look, position, _) = lookAndTilt(evening, sydney)
        assertTrue(look.waxing && !look.north)
        assertTrue("alt ${position.altitude}", position.altitude > 3.0)
        val limb = wrap(limbOnScreen(look))
        assertTrue("limb $limb should point to the left", limb < -20.0 && limb > -175.0)
    }

    @Test fun momentsAroundTheZenithStayFiniteAndNeverJump() {
        // Quito: look for the day of the month the moon passes closest to the zenith, then walk through the transit.
        var bestInstant = Instant.EPOCH
        var best = -1.0
        var day = LocalDate.of(2026, 12, 1)
        repeat(60) {
            val p = passage(quito, day.atStartOfDay(quito.zone).toInstant())
            val t = p.transit
            if (t != null) {
                val altitude = MoonPhase.altitude(t, quito.lat, quito.lon)
                if (altitude > best) { best = altitude; bestInstant = t }
            }
            day = day.plusDays(1)
        }
        assertTrue("the moon should pass within 3 degrees of Quito's zenith, best altitude $best", best > 87.0)
        var previous: Float? = null
        var biggestStep = 0f
        var at = bestInstant.minusSeconds(3 * 3600L)
        val end = bestInstant.plusSeconds(3 * 3600L)
        while (at < end) {
            val (look, _, tilt) = lookAndTilt(at, quito)
            assertTrue("finite tilt at $at", tilt.isFinite() && abs(tilt) <= 180f && look.illumination.isFinite())
            previous?.let { biggestStep = max(biggestStep, abs(wrap((tilt - it).toDouble())).toFloat()) }
            previous = tilt
            at = at.plusSeconds(60)
        }
        // Over a minute the turn stays small even through the zenith (the free-running angle would flip 180 degrees).
        assertTrue("biggest step $biggestStep degrees in one minute", biggestStep < 20f)
        // At the zenith itself the look is the vertical one.
        val exact = MoonPhase.Position(altitude = 90.0, hourAngle = 0.0, declination = quito.lat)
        assertEquals(0f, MoonPhase.tiltDegrees(bestInstant, quito.lat, quito.lon, exact, litRight = true), 1e-3f)
    }

    @Test fun poleAndExtremeInputsNeverGiveNaN() {
        val instant = LocalDate.of(2026, 12, 21).atTime(12, 0).toInstant(ZoneOffset.UTC)
        for (lat in listOf(-90.0, -89.99, -66.5, 0.0, 66.5, 89.99, 90.0)) {
            for (lon in listOf(-180.0, -90.0, 0.0, 90.0, 180.0)) {
                val (_, look) = MoonPhase.positionAndLook(instant, lat, lon).let { it.first to it.second }
                assertTrue("lat $lat lon $lon", look.tiltDegrees.isFinite() && abs(look.tiltDegrees) <= 180f)
            }
        }
    }

    @Test fun newMoonHasAFiniteTilt() {
        var instant = LocalDate.of(2026, 12, 9).atStartOfDay().toInstant(ZoneOffset.UTC)
        repeat(96) {
            val (look, _, tilt) = lookAndTilt(instant, madrid)
            assertTrue(tilt.isFinite())
            assertTrue(look.illumination >= 0f)
            instant = instant.plusSeconds(1800)
        }
    }

    // ---- through the schedule: automatic mode, real moon, a chosen place --------------------------------------

    private val config = ScheduleConfig(
        mode = SkyMode.Auto(ScheduleKind.SUN), latitude = madrid.lat, longitude = madrid.lon, cityZone = madrid.zone,
    )

    @Test fun resolveAtCarriesTheTiltOfTheNightMoonAndTheDayMoon() {
        // Night moon: late evening.
        val night = LocalDate.of(2026, 12, 11).atTime(18, 30).atZone(madrid.zone).toInstant()
        val state = SkySchedule.resolveAt(palette, celestial, config, night, madrid.zone)
        val direct = MoonPhase.positionAndLook(night, madrid.lat, madrid.lon).second
        assertEquals(direct.tiltDegrees, state.moon.tiltDegrees, 1e-4f)
        assertTrue(abs(state.moon.tiltDegrees) > 5f)
        // Day moon: a waning moon in the morning sky.
        val morning = LocalDate.of(2026, 12, 4).atTime(10, 0).atZone(madrid.zone).toInstant()
        val day = SkySchedule.resolveAt(palette, celestial, config, morning, madrid.zone)
        val dayMoon = day.dayMoon
        assertTrue("the day moon should show", dayMoon != null)
        assertEquals(day.moon.tiltDegrees, dayMoon!!.look.tiltDegrees, 0f)
        assertTrue(abs(dayMoon.look.tiltDegrees) > 5f)
    }

    @Test fun fixedModeFixedStateStillImagesAndMoonOffKeepTheVerticalLook() {
        val night = LocalDate.of(2026, 12, 11).atTime(18, 30).atZone(madrid.zone).toInstant()
        val fixed = SkySchedule.resolveAt(palette, celestial, config.copy(mode = SkyMode.Fixed("sky-2330")), night, madrid.zone)
        assertEquals(0f, fixed.moon.tiltDegrees, 0f)
        assertEquals(0f, SkySchedule.fixedState(celestial, palette.require("sky-2330")).moon.tiltDegrees, 0f)
        val off = SkySchedule.resolveAt(palette, celestial, config.copy(moonReal = false), night, madrid.zone)
        assertEquals(0f, off.moon.tiltDegrees, 0f)
        val noPlace = SkySchedule.resolveAt(palette, celestial, ScheduleConfig(), night, madrid.zone)
        assertEquals(0f, noPlace.moon.tiltDegrees, 0f)
        assertEquals(0f, MoonLook.CRESCENT.tiltDegrees, 0f)
    }
}
