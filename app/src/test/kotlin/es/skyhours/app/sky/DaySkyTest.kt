package es.skyhours.app.sky

import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.LocalDate
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class DaySkyTest {
    private val celestial = TestData.celestial
    private val palette = TestData.palette
    private val madrid = ZoneId.of("Europe/Madrid")

    private fun state(config: ScheduleConfig, instant: Instant, zone: ZoneId = madrid, sky: Sky? = null) =
        SkySchedule.resolveAt(palette, celestial, config, instant, zone, pureSky = sky)

    private fun config(lat: Double, lon: Double) = ScheduleConfig(
        mode = SkyMode.Auto(ScheduleKind.SUN), latitude = lat, longitude = lon,
    )

    @Test fun dataCopiesAndDefaultsAgree() {
        val json = File("src/main/assets/celestial.json").readText()
        assertEquals(json, File("../tools/wallpapers/celestial.json").readText())
        val root = JSONObject(json)
        root.remove("clouds")
        root.remove("day_moon")
        val defaults = Celestial.parse(root.toString())
        assertEquals(celestial.clouds.shapes, defaults.clouds.shapes)
        assertEquals(celestial.dayMoon.maxAlpha, defaults.dayMoon.maxAlpha, 0f)
    }

    @Test fun cloudsFadeContinuouslyAndDriftDeterministically() {
        val base = SkySchedule.fixedState(celestial, palette.skies.first())
        fun clouds(sun: Float, seconds: Double = 0.0, oled: Boolean = false) =
            base.copy(sunElevation = sun).clouds(celestial, true, oled, seconds)
        assertTrue(clouds(-6f).isEmpty())
        assertTrue(clouds(-18f, oled = true).isEmpty())
        val dawn = clouds(-5.999f)
        assertEquals(3, dawn.size)
        assertTrue(dawn.all { it.alpha < 0.001f })
        assertEquals(2, clouds(45f).size)
        assertEquals(clouds(5f, 60.0), clouds(5f, 60.0))
        assertEquals(0.04f, clouds(5f, 60.0)[0].x - clouds(5f)[0].x, 0.00001f)
        assertTrue(base.clouds(celestial, false).isEmpty())
    }

    @Test fun dayMoonUsesRealPositionAndIsAbsentWithoutLocationOrInFixedMode() {
        val instant = Instant.parse("2026-12-23T12:00:00Z")
        val zone = ZoneId.of("Europe/Madrid")
        val config = ScheduleConfig(mode = SkyMode.Auto(ScheduleKind.SUN), latitude = 40.4165, longitude = -3.7026)
        val start = instant.minusSeconds(86400)
        val states = (0..288).map { start.plusSeconds(it * 600L) }.map { SkySchedule.resolveAt(palette, celestial, config, it, zone) }
        val day = states.first { it.dayMoon != null }
        assertTrue(day.dayMoon!!.alpha <= 0.18f)
        assertEquals(day.moonX, day.dayMoon!!.x, 0f)
        assertEquals(day.moon, day.dayMoon!!.look)
        for (c in listOf(config.copy(latitude = null), config.copy(moonReal = false), config.copy(mode = SkyMode.Fixed(palette.skies.first().id)))) {
            assertNull(SkySchedule.resolveAt(palette, celestial, c, instant, zone).dayMoon)
        }
    }

    @Test fun moonriseAndMoonsetInDaylightFadeAcrossTheHorizon() {
        val lat = 40.4165
        val lon = -3.7026
        val c = config(lat, lon)
        val start = Instant.parse("2026-01-01T00:00:00Z")
        val crossings = mutableMapOf<Boolean, Instant>()
        var previous = MoonPhase.altitude(start, lat, lon)
        for (minute in 1..(40 * 1440)) {
            val t = start.plusSeconds(minute * 60L)
            val altitude = MoonPhase.altitude(t, lat, lon)
            val rising = altitude > previous
            if ((previous - MoonPhase.HORIZON) * (altitude - MoonPhase.HORIZON) <= 0 &&
                state(c, t).sunElevation > 3f) crossings.putIfAbsent(rising, t)
            previous = altitude
            if (crossings.size == 2) break
        }
        assertEquals("Need both daylight crossings", setOf(true, false), crossings.keys)
        for ((rising, crossing) in crossings) {
            val samples = (-45..45).map { offset ->
                val t = crossing.plusSeconds(offset * 60L)
                MoonPhase.altitude(t, lat, lon) to (state(c, t).dayMoon?.alpha ?: 0f)
            }.sortedBy { it.first }
            val fade = samples.filter { it.first in MoonPhase.HORIZON..celestial.dayMoon.fadeTo.toDouble() }
            assertTrue("missing fade samples at ${if (rising) "rise" else "set"}", fade.size >= 3)
            assertTrue(samples.filter { it.first < MoonPhase.HORIZON }.all { it.second == 0f })
            assertTrue(fade.zipWithNext().all { (a, b) -> b.second >= a.second && b.second - a.second < 0.03f })
            assertTrue(samples.any { it.first > celestial.dayMoon.fadeTo && it.second > 0.17f })
        }
    }

    @Test fun quartersUseTheSameLookByDayAndNightInBothHemispheres() {
        val start = Instant.parse("2026-01-01T00:00:00Z")
        val daySky = palette.skies.maxByOrNull { it.sunElevation }!!
        val nightSky = palette.skies.minByOrNull { it.sunElevation }!!
        for (lat in listOf(40.4165, -40.4165)) for (waxing in listOf(true, false)) {
            val c = config(lat, 0.0)
            val instant = (0..(120 * 24)).asSequence().map { start.plusSeconds(it * 3600L) }.first {
                val look = MoonPhase.lookAt(it, north = lat >= 0)
                look.waxing == waxing && look.illumination in 0.47f..0.53f && MoonPhase.altitude(it, lat, 0.0) > 5
            }
            val day = state(c, instant, sky = daySky)
            val night = state(c, instant, sky = nightSky)
            assertNotNull(day.dayMoon)
            assertTrue(night.moonOpacity > 0f)
            assertEquals(night.moon, day.dayMoon!!.look)
            assertEquals(waxing, day.moon.waxing)
            assertEquals(lat >= 0, day.moon.north)
            assertEquals(waxing == (lat >= 0), day.moon.litRight)
        }
    }

    @Test fun newMoonIsImperceptible() {
        val c = config(40.4165, -3.7026)
        val start = Instant.parse("2026-02-17T00:00:00Z")
        val daySky = palette.skies.maxByOrNull { it.sunElevation }!!
        val instant = (0..48).map { start.plusSeconds(it * 1800L) }.filter {
            MoonPhase.altitude(it, 40.4165, -3.7026) > 3
        }.minByOrNull { MoonPhase.lookAt(it).illumination }!!
        val s = state(c, instant, sky = daySky)
        assertTrue(s.moon.illumination < 0.001f)
        assertTrue((s.dayMoon?.alpha ?: 0f) < 0.001f)
    }

    @Test fun polarDayAndNightFollowTheLocalSun() {
        val c = config(69.6492, 18.9553).copy(cityZone = ZoneId.of("Europe/Oslo"))
        for ((date, day) in listOf("2026-06-21" to true, "2026-12-21" to false)) {
            val solar = Solar.day(LocalDate.parse(date), c.latitude!!, c.longitude!!, c.cityZone!!)
            assertEquals(day, solar.isPolarDay())
            assertEquals(!day, solar.isPolarNight())
            val start = LocalDate.parse(date).atStartOfDay(c.cityZone).toInstant()
            val states = (0..23).map { state(c, start.plusSeconds(it * 3600L)) }
            if (day) assertTrue(states.any { it.dayMoon != null })
            else {
                val dark = states.filter { it.sunElevation <= celestial.moonPath.sunFadeTo }
                assertTrue(dark.isNotEmpty())
                assertTrue(dark.all { it.dayMoon == null })
            }
        }
    }

    @Test fun distantCityDateUsesTheSameRealMoonAcrossPhoneZones() {
        val auckland = ZoneId.of("Pacific/Auckland")
        val c = config(-36.8485, 174.7633).copy(cityZone = auckland)
        val instant = Instant.parse("2026-01-01T11:30:00Z")
        assertNotEquals(instant.atZone(madrid).toLocalDate(), instant.atZone(auckland).toLocalDate())
        val phone = state(c, instant, madrid)
        val local = state(c, instant, auckland)
        assertEquals(local.moon, phone.moon)
        assertEquals(local.moonX, phone.moonX, 0f)
        assertEquals(local.moonY, phone.moonY, 0f)
        assertEquals(local.dayMoon, phone.dayMoon)
    }

    @Test fun cloudAlphasMatchConfiguredDayAndTwilightExtremes() {
        val base = SkySchedule.fixedState(celestial, palette.skies.first())
        val data = celestial.clouds
        for (sun in listOf(data.fadeFrom, data.fadeTo, data.edgeTo, 90f)) {
            val state = base.copy(sunElevation = sun)
            assertTrue(state.clouds(celestial, enabled = true, oled = true).isEmpty())
            val visible = state.clouds(celestial, enabled = true)
            for (shape in data.shapes) {
                val alpha = visible.firstOrNull { it.y == shape.y }?.alpha ?: 0f
                assertTrue(alpha >= 0f && alpha <= maxOf(shape.dayAlpha, shape.edgeAlpha))
                if (sun == data.fadeFrom) assertEquals(0f, alpha, 0f)
                if (sun == data.fadeTo) assertEquals(shape.edgeAlpha, alpha, 0.000001f)
                if (sun >= data.edgeTo) assertEquals(shape.dayAlpha, alpha, 0.000001f)
            }
        }
    }

    @Test fun cloudsMixTheirHorizonWithTheLightAtThatHour() {
        val sunset = SkySchedule.fixedState(celestial, palette.require("sky-1822"))
        val noon = SkySchedule.fixedState(celestial, palette.require("sky-1204"))
        assertTrue(sunset.clouds(celestial, enabled = true).all { it.color == 0xFFFFDAAC.toInt() })
        assertTrue(noon.clouds(celestial, enabled = true).all { it.color == 0xFFF6F8F5.toInt() })
    }
}
