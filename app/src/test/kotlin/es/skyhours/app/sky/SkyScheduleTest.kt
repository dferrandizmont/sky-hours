package es.skyhours.app.sky

import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class SkyScheduleTest {
    private val palette = TestData.palette
    private val celestial = TestData.celestial
    private val zone = ZoneId.of("Europe/Madrid")
    private val date = LocalDate.of(2026, 3, 20)

    private val original = ScheduleConfig()
    private val sunValencia = ScheduleConfig(
        mode = SkyMode.Auto(ScheduleKind.SUN), latitude = 39.4699, longitude = -0.3763,
    )

    private fun state(config: ScheduleConfig, minutes: Double, d: LocalDate = date) =
        SkySchedule.resolve(palette, celestial, config, d, zone, minutes)

    private fun maxChannelStep(a: FloatArray, b: FloatArray): Float {
        var m = 0f
        for (i in a.indices) m = maxOf(m, abs(a[i] - b[i]))
        return m
    }

    // ---- the palette ---------------------------------------------------------------------------

    @Test fun paletteIsLoadedFromTheJson() {
        assertEquals(10, palette.skies.size)
        assertEquals("sky-0458", palette.skies.first().id)
        assertEquals(23 * 60 + 30, palette.skies.last().minutes)
        assertEquals(listOf(0f, 0.33f, 0.67f, 1f), palette.stops.toList())
        assertTrue(palette.require("sky-1204").darkText)
        assertFalse(palette.require("sky-2330").darkText)
    }

    // ---- the three schedules ---------------------------------------------------------------------

    @Test fun originalScheduleHitsEachSkyAtItsTime() {
        for (sky in palette.skies) {
            val s = state(original, sky.minutes.toDouble())
            assertSame("at ${sky.time()}", sky, s.a)
            assertEquals(0f, s.mix, 1e-6f)
        }
        // Halfway between 06:12 and 06:47.
        val s = state(original, (6 * 60 + 12 + 6 * 60 + 47) / 2.0)
        assertEquals("sky-0612", s.a.id)
        assertEquals("sky-0647", s.b.id)
        assertEquals(0.5f, s.mix, 0.01f)
    }

    @Test fun originalScheduleWrapsAroundMidnight() {
        val s = state(original, 1.0)
        assertEquals("sky-2330", s.a.id)
        assertEquals("sky-0458", s.b.id)
        val expectedMix = (24 * 60 + 1 - (23 * 60 + 30)).toFloat() / (24 * 60 + 4 * 60 + 58 - (23 * 60 + 30))
        assertEquals(expectedMix, s.mix, 1e-4f)
        // 24 h later is the same moment.
        assertEquals(s.mix, state(original, 1.0 + 1440.0).mix, 1e-5f)
        assertEquals(s.mix, state(original, 1.0 - 1440.0).mix, 1e-5f)
    }

    @Test fun unknownFixedSkyFallsBack() {
        val cfg = ScheduleConfig(mode = SkyMode.Fixed("removed-sky"))
        assertEquals("sky-2330", SkySchedule.anchors(palette, cfg, date, zone).single().sky.id)
    }

    @Test fun fixedModeNeverChanges() {
        val cfg = ScheduleConfig(mode = SkyMode.Fixed("sky-2330"))
        val anchors = SkySchedule.anchors(palette, cfg, date, zone)
        assertEquals(1, anchors.size)
        val first = state(cfg, 0.0)
        for (m in 0 until 1440 step 7) {
            val s = state(cfg, m.toDouble())
            assertEquals("sky-2330", s.a.id)
            assertSame(s.a, s.b)
            assertEquals(0f, s.mix, 0f)
            assertEquals(first.stops().toList(), s.stops().toList())
        }
        // Midnight is the single frame with the moon; no sun.
        assertEquals(1f, first.moonOpacity, 1e-6f)
        assertEquals(0f, first.sunOpacity, 1e-6f)
    }

    @Test fun sunScheduleFollowsSunriseAndSunset() {
        val d = LocalDate.of(2026, 6, 21)
        val anchors = SkySchedule.anchors(palette, sunValencia, d, zone)
        assertEquals(10, anchors.size)
        val byId = anchors.associateBy { it.sky.id }
        val sol = Solar.day(d, 39.4699, -0.3763, zone)
        assertEquals(sol.sunrise!!, byId.getValue("sky-0647").minutes, 1e-6)
        assertEquals(sol.sunset!!, byId.getValue("sky-1822").minutes, 1e-6)
        assertEquals(sol.noonMinutes, byId.getValue("sky-1204").minutes, 1e-6)
        assertEquals(sol.noonMinutes + 720.0, byId.getValue("sky-2330").minutes, 1e-6)
        // Morning Haze, Afternoon Gold and Golden Hour keep their original fractions.
        val rise = sol.sunrise!!
        val noon = sol.noonMinutes
        val f = (8 * 60 + 30 - (6 * 60 + 47)) / (12 * 60 + 4 - (6 * 60 + 47)).toDouble()
        assertEquals(rise + f * (noon - rise), byId.getValue("sky-0830").minutes, 1e-6)
        assertTrue(byId.getValue("sky-1540").minutes in noon..sol.sunset!!)
        assertTrue(byId.getValue("sky-1755").minutes in byId.getValue("sky-1540").minutes..sol.sunset!!)
        // Increasing order, all finite.
        assertTrue(anchors.zipWithNext().all { (a, b) -> a.minutes < b.minutes })
    }

    @Test fun sunScheduleWithoutLocationFallsBackToOriginal() {
        val cfg = ScheduleConfig(mode = SkyMode.Auto(ScheduleKind.SUN))
        val s = state(cfg, 6 * 60 + 47.0)
        assertEquals("sky-0647", s.a.id)
    }

    @Test fun sunScheduleSummerAtMidLatitudeOmitsAstronomicalDawn() {
        // At 55 N in June the sun never gets below -18: the sky is skipped, never broken.
        val cfg = ScheduleConfig(mode = SkyMode.Auto(ScheduleKind.SUN), latitude = 55.0, longitude = 10.0)
        val anchors = SkySchedule.anchors(palette, cfg, LocalDate.of(2026, 6, 21), ZoneId.of("Europe/Copenhagen"))
        assertTrue(anchors.none { it.sky.id == "sky-0458" })
        assertTrue(anchors.any { it.sky.id == "sky-2330" })
        assertTrue(anchors.zipWithNext().all { (a, b) -> a.minutes < b.minutes })
    }

    @Test fun tromsoJuneAndDecemberAreSane() {
        val oslo = ZoneId.of("Europe/Oslo")
        for (d in listOf(LocalDate.of(2026, 6, 21), LocalDate.of(2026, 12, 21))) {
            val cfg = ScheduleConfig(mode = SkyMode.Auto(ScheduleKind.SUN), latitude = 69.6492, longitude = 18.9553)
            val anchors = SkySchedule.anchors(palette, cfg, d, oslo)
            assertTrue(anchors.isNotEmpty())
            assertTrue("order $d", anchors.zipWithNext().all { (a, b) -> a.minutes < b.minutes })
            assertTrue(anchors.all { it.minutes.isFinite() })
            for (m in 0 until 1440 step 5) {
                val s = SkySchedule.stateAt(palette, celestial, anchors, m.toDouble())
                assertTrue(s.mix in 0f..1f)
                assertTrue(s.stops().all { it.isFinite() && it in 0f..1f })
                assertTrue(s.sunElevation.isFinite())
            }
        }
        val june = SkySchedule.anchors(
            palette, ScheduleConfig(mode = SkyMode.Auto(ScheduleKind.SUN), latitude = 69.6492, longitude = 18.9553),
            LocalDate.of(2026, 6, 21), oslo,
        )
        // Midnight sun: only day skies, no night, no moon.
        assertTrue(june.all { it.sky.sunElevation >= 0 })
        val dec = SkySchedule.anchors(
            palette, ScheduleConfig(mode = SkyMode.Auto(ScheduleKind.SUN), latitude = 69.6492, longitude = 18.9553),
            LocalDate.of(2026, 12, 21), oslo,
        )
        // Polar night: no sun skies, but twilight and night exist, in the right order.
        assertTrue(dec.none { it.sky.id in setOf("sky-0647", "sky-0830", "sky-1204", "sky-1540", "sky-1755", "sky-1822") })
        assertEquals(
            listOf("sky-0458", "sky-0612", "sky-1848", "sky-2330"),
            dec.sortedBy { it.minutes }.map { it.sky.id }.let { ids ->
                // Rotate so that the list starts at Astronomical Dawn.
                val i = ids.indexOf("sky-0458"); ids.drop(i) + ids.take(i)
            },
        )
    }

    @Test fun neverNanNorBrokenOrderAcrossTheGlobe() {
        val zone = ZoneOffset.UTC
        var lat = -90.0
        while (lat <= 90.0) {
            for (lon in listOf(-179.0, -75.0, 0.0, 20.0, 150.0)) {
                for (d in listOf(LocalDate.of(2026, 3, 20), LocalDate.of(2026, 6, 21), LocalDate.of(2026, 9, 23), LocalDate.of(2026, 12, 21))) {
                    val cfg = ScheduleConfig(mode = SkyMode.Auto(ScheduleKind.SUN), latitude = lat, longitude = lon)
                    val anchors = SkySchedule.anchors(palette, cfg, d, zone)
                    assertTrue("$lat $lon $d", anchors.isNotEmpty())
                    assertTrue("order $lat $lon $d", anchors.zipWithNext().all { (a, b) -> a.minutes < b.minutes })
                    if (anchors.size > 1) assertTrue(anchors.first().minutes + 1440.0 > anchors.last().minutes)
                    for (m in 0 until 1440 step 30) {
                        val s = SkySchedule.stateAt(palette, celestial, anchors, m.toDouble())
                        assertTrue(s.mix in 0f..1f)
                        assertTrue(s.stops().all { it.isFinite() })
                        assertTrue(s.sunOpacity in 0f..1f && s.moonOpacity in 0f..1f)
                        assertFalse("sun and moon at once", s.sunOpacity > 0.01f && s.moonOpacity > 0.01f)
                    }
                }
            }
            lat += 7.5
        }
    }

    // ---- continuity ------------------------------------------------------------------------------

    /**
     * Largest per-minute sRGB step a straight run through the fade of [a] into [b] may take: the
     * steepest slope of the OKLCH path (measured on 400 slices) spread over [span] minutes, with
     * some margin and one 8-bit level. A jump anywhere in a segment breaks it by a wide margin.
     */
    private val boundCache = HashMap<Triple<String, String, Int>, Float>()

    private fun segmentBound(a: Sky, b: Sky, span: Double): Float =
        boundCache.getOrPut(Triple(a.id, b.id, Math.round(span * 100).toInt())) { computeBound(a, b, span) }

    private fun computeBound(a: Sky, b: Sky, span: Double): Float {
        val n = 400
        val blend = SkySchedule.fixedState(celestial, a).copy(b = b)
        var prev = blend.stops()
        var worst = 0f
        for (k in 1..n) {
            val cur = blend.copy(mix = k / n.toFloat()).stops()
            worst = maxOf(worst, maxChannelStep(prev, cur))
            prev = cur
        }
        val slopePerMinute = worst * n / span.toFloat()
        return 1.5f * slopePerMinute + 1f / 255f
    }

    /**
     * A schedule may be steep (Sunset Fire to Dusk Violet is 26 minutes) but never jumps: the
     * per-minute change of any channel stays within what the fade over its own segment gives
     * (see [segmentBound]), and the colour is continuous at every anchor and across midnight.
     */
    private fun assertContinuous(label: String, config: ScheduleConfig, d: LocalDate, zone: ZoneId = this.zone) {
        val anchors = SkySchedule.anchors(palette, config, d, zone)
        val one = 1f / 255f
        var worst = 0f
        var prev = SkySchedule.stateAt(palette, celestial, anchors, -1.0)
        for (m in 0..1441) {
            val s = SkySchedule.stateAt(palette, celestial, anchors, m.toDouble())
            val step = maxChannelStep(prev.stops(), s.stops())
            val segmentSpan = if (anchors.size < 2) 1440.0 else {
                val i = anchors.indexOfFirst { it.sky === prev.a }
                val next = anchors[(i + 1) % anchors.size].minutes + if (i == anchors.lastIndex) 1440.0 else 0.0
                (next - anchors[i].minutes).coerceAtLeast(1.0)
            }
            if (prev.a === s.a && prev.b === s.b) {
                val bound = segmentBound(prev.a, prev.b, segmentSpan)
                assertTrue("$label: step $step > $bound at minute $m", step <= bound)
            }
            worst = maxOf(worst, step)
            prev = s
        }
        // Anchors: just before and just after must be (almost) the same colour.
        for (a in anchors) {
            val before = SkySchedule.stateAt(palette, celestial, anchors, a.minutes - 0.001)
            val after = SkySchedule.stateAt(palette, celestial, anchors, a.minutes + 0.001)
            assertTrue("$label: jump at ${a.sky.id}", maxChannelStep(before.stops(), after.stops()) < 0.5f * one)
        }
        // Midnight wrap.
        val a = SkySchedule.stateAt(palette, celestial, anchors, 1439.99)
        val b = SkySchedule.stateAt(palette, celestial, anchors, 0.01)
        assertTrue("$label: jump at midnight", maxChannelStep(a.stops(), b.stops()) < 0.5f * one)
        println("continuity[$label]: worst per-minute step = ${"%.2f".format(worst * 255f)}/255")
    }

    @Test fun originalIsContinuous() = assertContinuous("original", original, date)

    @Test fun customIsContinuous() {
        val custom = mapOf("sky-0458" to 30, "sky-0612" to 400, "sky-2330" to 24 * 60 - 1)
        val cfg = ScheduleConfig(mode = SkyMode.Auto(ScheduleKind.CUSTOM), customMinutes = custom)
        assertContinuous("custom", cfg, date)
    }

    @Test fun sunIsContinuousEverywhere() {
        val places = listOf(
            "valencia" to (39.4699 to -0.3763), "madrid" to (40.4168 to -3.7038),
            "tromso" to (69.6492 to 18.9553), "quito" to (-0.18 to -78.47),
            "sydney" to (-33.87 to 151.21), "reykjavik" to (64.15 to -21.94), "longyearbyen" to (78.22 to 15.65),
        )
        for ((name, p) in places) for (d in listOf(LocalDate.of(2026, 3, 20), LocalDate.of(2026, 6, 21), LocalDate.of(2026, 12, 21))) {
            val cfg = ScheduleConfig(mode = SkyMode.Auto(ScheduleKind.SUN), latitude = p.first, longitude = p.second)
            assertContinuous("sun $name $d", cfg, d, ZoneOffset.UTC)
        }
    }

    // ---- custom schedule validation --------------------------------------------------------------

    @Test fun customValidation() {
        assertNull(SkySchedule.validateCustom(palette, emptyMap()))
        assertNull(SkySchedule.validateCustom(palette, mapOf("sky-0458" to 0, "sky-2330" to 1439)))
        // Blue Hour before Astronomical Dawn.
        val bad = SkySchedule.validateCustom(palette, mapOf("sky-0612" to 4 * 60))
        assertTrue(bad is CustomError.OutOfOrder)
        assertEquals("sky-0612", (bad as CustomError.OutOfOrder).sky.id)
        assertEquals("sky-0458", bad.after.id)
        // Equal times are not allowed either.
        assertNotNull(SkySchedule.validateCustom(palette, mapOf("sky-0647" to 6 * 60 + 12)))
        // Out of the day.
        assertTrue(SkySchedule.validateCustom(palette, mapOf("sky-2330" to 24 * 60)) is CustomError.OutOfRange)
        assertTrue(SkySchedule.validateCustom(palette, mapOf("sky-0458" to -1)) is CustomError.OutOfRange)
    }

    @Test fun invalidCustomFallsBackToOriginal() {
        val cfg = ScheduleConfig(
            mode = SkyMode.Auto(ScheduleKind.CUSTOM), customMinutes = mapOf("sky-0612" to 10),
        )
        val s = state(cfg, 12 * 60 + 4.0)
        assertEquals("sky-1204", s.a.id)
    }

    @Test fun customTimesMoveTheSkies() {
        val cfg = ScheduleConfig(mode = SkyMode.Auto(ScheduleKind.CUSTOM), customMinutes = mapOf("sky-1204" to 13 * 60))
        assertEquals("sky-1204", state(cfg, 13 * 60.0).a.id)
        assertEquals("sky-0830", state(cfg, 12 * 60 + 4.0).a.id)
    }

    // ---- sun and moon ----------------------------------------------------------------------------

    @Test fun civilArcsStartAndEndAtTheEffectiveAnchors() {
        val times = mapOf("sky-0458" to 0, "sky-0612" to 15, "sky-0647" to 30, "sky-1822" to 1320, "sky-1848" to 1380)
        val custom = ScheduleConfig(mode = SkyMode.Auto(ScheduleKind.CUSTOM), customMinutes = times)
        assertNull(SkySchedule.validateCustom(palette, times))
        val arc = celestial.sunArc
        for (config in listOf(original, custom)) {
            val anchors = SkySchedule.anchors(palette, config, date, zone)
            val rise = anchors.first { it.sky.order == 3 }.minutes
            val set = anchors.first { it.sky.order == 8 }.minutes
            assertEquals(arc.xRise.toFloat(), state(config, rise).sunX, 0f)
            assertEquals(0.5f, state(config, (rise + set) / 2.0).sunX, 0f)
            assertEquals(arc.xSet.toFloat(), state(config, set).sunX, 0f)
            assertEquals(1f - arc.xRise.toFloat(), state(config.copy(latitude = -23.0), rise).sunX, 1e-6f)
            val seam = ((rise + set) / 2.0 + 720.0).mod(1440.0)
            assertEquals(0f, state(config, seam - 1).sunOpacity, 0f)
            assertEquals(0f, state(config, seam + 1).sunOpacity, 0f)
        }
    }

    @Test fun fixedSkiesAndDisabledSolarArcUseTheReferenceX() {
        for (sky in palette.skies) {
            assertEquals(celestial.sunX, SkySchedule.fixedState(celestial, sky).sunX, 0f)
            assertEquals(celestial.sunX, state(sunValencia.copy(mode = SkyMode.Fixed(sky.id)), 500.0).sunX, 0f)
        }
        for (config in listOf(original, sunValencia)) {
            assertEquals(celestial.sunX, state(config.copy(sunArc = false), 600.0).sunX, 0f)
        }
    }

    @Test fun anAsymmetricCustomTwilightKeepsTheWrapOutsideTheVisibleArc() {
        val times = mapOf(
            "sky-0458" to 0, "sky-0612" to 1, "sky-0647" to 2,
            "sky-1822" to 1380, "sky-1848" to 1437, "sky-2330" to 1439,
        )
        val custom = ScheduleConfig(mode = SkyMode.Auto(ScheduleKind.CUSTOM), customMinutes = times)
        assertNull(SkySchedule.validateCustom(palette, times))
        val before = state(custom, 1410.0)
        val after = state(custom, 1412.0)
        assertTrue(before.sunOpacity > 0f && after.sunOpacity > 0f)
        assertEquals(before.sunX, after.sunX, 0.002f)
        assertEquals(0f, state(custom, 1437.0).sunOpacity, 0f)
    }

    @Test fun theVisibleSolarArcIsContinuousAtAllLatitudesAndSeasons() {
        val latitudes = listOf(0.0, 40.0, 60.0, 66.0, 70.0, 80.0)
        for (lat in latitudes.flatMap { listOf(-it, it) }.toSet()) {
            val config = sunValencia.copy(latitude = lat, longitude = 0.0, moonReal = false)
            for (month in 1..12) {
                val day = LocalDate.of(2026, month, 20)
                val start = day.atStartOfDay(ZoneOffset.UTC).toInstant()
                var previous = SkySchedule.resolveAt(palette, celestial, config, start.minusSeconds(180), ZoneOffset.UTC)
                for (minute in 0..1440 step 3) {
                    val current = SkySchedule.resolveAt(palette, celestial, config, start.plusSeconds(minute * 60L), ZoneOffset.UTC)
                    assertTrue(current.sunX.isFinite())
                    if (previous.sunOpacity > 0f && current.sunOpacity > 0f) {
                        assertTrue("$lat $day $minute: ${previous.sunX} to ${current.sunX}",
                            abs(current.sunX - previous.sunX) < 0.02f)
                    }
                    previous = current
                }
            }
        }
    }

    @Test fun theSolarArcHasNoSeamAtEitherClockChangeInMadrid() {
        for (day in listOf(LocalDate.of(2026, 3, 29), LocalDate.of(2026, 10, 25))) {
            val start = day.atStartOfDay(zone).toInstant()
            val transition = zone.rules.nextTransition(start)!!.instant
            val before = transition.minusSeconds(90)
            val after = transition.plusSeconds(90)
            val config = sunValencia.copy(latitude = 40.4165, longitude = -3.7026)
            val left = SkySchedule.resolveAt(palette, celestial, config, before, zone)
            val right = SkySchedule.resolveAt(palette, celestial, config, after, zone)
            assertEquals(left.sunX, right.sunX, 0.02f)
            assertEquals(right.sunX, SkySchedule.resolveAt(palette, celestial, config, after, ZoneOffset.UTC).sunX, 0f)
        }
    }

    @Test fun sunMatchesTheWallpaperPngs() {
        val expectedY = mapOf(
            "sky-0647" to 0.856f, "sky-0830" to 0.636f, "sky-1204" to 0.099f,
            "sky-1540" to 0.478f, "sky-1755" to 0.782f, "sky-1822" to 0.855f,
        )
        for ((id, y) in expectedY) {
            val s = SkySchedule.fixedState(celestial, palette.require(id))
            assertEquals(1f, s.sunOpacity, 1e-6f)
            assertEquals("sun y $id", y, celestial.sunY(s.sunElevation), 0.01f)
        }
        for (id in listOf("sky-0458", "sky-0612", "sky-1848", "sky-2330")) {
            assertEquals("no sun in $id", 0f, SkySchedule.fixedState(celestial, palette.require(id)).sunOpacity, 1e-6f)
        }
        for (s in palette.skies) {
            val moon = SkySchedule.fixedState(celestial, s).moonOpacity
            assertEquals(if (s.id == "sky-2330") 1f else 0f, moon, 1e-6f)
        }
        assertEquals(0.2f, celestial.moonY, 1e-6f)
    }

    @Test fun moonAppearsAfterDuskVioletAndLeavesBeforeAstronomicalDawn() {
        val atDusk = state(original, 18 * 60 + 48.0)
        assertEquals(0f, atDusk.moonOpacity, 1e-6f)
        assertTrue(state(original, 21 * 60.0).moonOpacity > 0f)
        assertEquals(1f, state(original, 23 * 60 + 30.0).moonOpacity, 1e-6f)
        assertEquals(0f, state(original, 4 * 60 + 58.0).moonOpacity, 1e-6f)
        assertEquals(1f, state(original, 2 * 60.0).moonOpacity, 1e-6f)
    }

    // ---- the moon's phase ----------------------------------------------------------------------

    @Test fun fixedAndStillImagesAlwaysShowTheWaxingCrescent() {
        val m = SkySchedule.fixedState(celestial, palette.require("sky-2330")).moon
        assertEquals(celestial.moonStaticIllumination, m.illumination, 1e-6f)
        assertTrue(m.waxing && m.north && m.litRight)
        assertTrue("crescent between 0.35 and 0.45: ${m.illumination}", m.illumination in 0.35f..0.45f)
    }

    @Test fun theLiveStateCarriesTheRealPhaseAndTheHemisphere() {
        val full = java.time.Instant.parse("2026-12-24T01:28:00Z")
        val north = SkySchedule.resolveAt(palette, celestial, sunValencia, full, zone).moon
        assertTrue("full: ${north.illumination}", north.illumination > 0.995f)
        val newMoon = java.time.Instant.parse("2026-12-09T00:52:00Z")
        assertTrue(SkySchedule.resolveAt(palette, celestial, sunValencia, newMoon, zone).moon.illumination < 0.005f)
        // first quarter 2026-12-17 ~06:00 UTC: waxing, lit on the right in the north and on the left in the south
        val quarter = java.time.Instant.parse("2026-12-17T06:00:00Z")
        val n = SkySchedule.resolveAt(palette, celestial, sunValencia, quarter, zone).moon
        val south = SkySchedule.resolveAt(palette, celestial, sunValencia.copy(latitude = -33.9, longitude = 151.2), quarter, zone).moon
        assertTrue(n.waxing && n.litRight && abs(n.illumination - 0.5f) < 0.03f)
        assertTrue(south.waxing && !south.litRight)
        // no saved place: north
        assertTrue(SkySchedule.resolveAt(palette, celestial, original, quarter, zone).moon.litRight)
    }

    @Test fun theSliderMovesThePhaseWithinTheDay() {
        // 2026-12-12: waxing crescent growing about 8 % over the day
        val d = LocalDate.of(2026, 12, 12)
        val early = state(original, 10.0, d).moon.illumination
        val late = state(original, 23 * 60.0, d).moon.illumination
        assertTrue("grows during the day: $early -> $late", late > early + 0.02f && late - early < 0.12f)
        assertTrue(state(original, 10.0, d).moon.waxing)
    }
}

private fun Sky.time() = formatMinutes(minutes)
