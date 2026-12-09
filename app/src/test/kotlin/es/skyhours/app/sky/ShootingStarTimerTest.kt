package es.skyhours.app.sky

import java.time.LocalDate
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ShootingStarTimerTest {
    private val events = TestData.skyEvents
    private val live = TestData.celestial.live
    private val timer = newTimer()
    private val second = 1_000_000_000L

    private fun newTimer(seed: Long = 20261209L) = ShootingStarTimer(live, events.appearance.meteor, seed)

    private fun ShootingStarFrame.snapshot(): List<ShootingStar> = buildList {
        forEach { path, progress -> add(path.copy(progress = progress)) }
    }

    @Test fun ordinaryNightsUseIndependentDirectionsAndReproducibleWaits() {
        fun simulate(clock: ShootingStarTimer): List<Pair<Long, ShootingStar>> {
            clock.update(0, enabled = true, showerSeed = null)
            var previous = 0L
            return List(12) {
                val start = checkNotNull(clock.nextStart)
                assertTrue(start - previous in 60 * second..120 * second)
                assertTrue(clock.frame(start - 1).isEmpty())
                clock.startIfDue(start)
                val trail = clock.frame(start + second / 5).snapshot().single()
                assertEquals(0.25f, trail.progress, 0f)
                assertFalse(clock.isBurstActive(start + 800_000_000))
                assertTrue(clock.frame(start + 800_000_000).isEmpty())
                previous = start
                start to trail
            }
        }
        val first = simulate(timer)
        assertEquals(first, simulate(newTimer()))
        assertNotEquals(first, simulate(newTimer(seed = 123)))
        assertEquals(12, first.map { it.second.directionX }.distinct().size)
    }

    @Test fun visibleNightSessionsAccumulateAndHidingDropsTheCurrentTrace() {
        timer.update(0, enabled = true, showerSeed = null)
        val fullWait = checkNotNull(timer.nextStart)
        var now = 0L
        repeat(5) {
            timer.update(now, enabled = true, showerSeed = null)
            now += 10 * second
            timer.pause(now)
            assertNull(timer.nextStart)
            now += 180 * second
        }
        timer.update(now, enabled = false, showerSeed = null) // The scene is now day.
        assertNull(timer.nextStart)
        now += 360 * second
        timer.update(now, enabled = true, showerSeed = null)
        val start = checkNotNull(timer.nextStart)
        assertEquals(fullWait - 50 * second, start - now)
        timer.startIfDue(start)
        val midpoint = start + 400_000_000
        assertEquals(0.5f, timer.frame(midpoint).snapshot().single().progress, 0f)
        val remaining = checkNotNull(timer.nextStart) - midpoint
        timer.pause(midpoint)
        val resumed = midpoint + 1000 * second
        timer.update(resumed, enabled = true, showerSeed = null)
        assertTrue(timer.frame(resumed).isEmpty())
        assertEquals(remaining, checkNotNull(timer.nextStart) - resumed)
        timer.startIfDue(resumed + remaining + 1000 * second)
        assertEquals(0f, timer.frame(resumed + remaining + 1000 * second).snapshot().single().progress, 0f)
    }

    @Test fun framesShareTheBurstPathAndKeepTheirOwnProgressAfterTheTimerAdvances() {
        timer.update(0, enabled = true, showerSeed = null)
        val start = checkNotNull(timer.nextStart)
        timer.startIfDue(start)
        val first = timer.frame(start + 200_000_000L)
        val second = timer.frame(start + 600_000_000L)
        timer.pause(start + 600_000_000L)
        first.forEach { path, progress ->
            assertEquals(0.25f, progress, 0f)
            second.forEach { laterPath, laterProgress ->
                assertSame(path, laterPath)
                assertEquals(0.75f, laterProgress, 0f)
            }
        }
        assertEquals(1, first.size)
        assertEquals(1, second.size)
        assertEquals(1, timer.burstBuilds)
        assertEquals(1, timer.traceBuilds)
    }

    @Test fun peakNightKeepsItsWaitAcrossMidnightAndFansOutOneToThreeTraces() {
        val zone = ZoneOffset.UTC
        val date = (0L..3L).map { LocalDate.parse("2027-08-11").plusDays(it) }.first {
            events.forDay(it, zone, null, null).isShowerNight(it.atTime(23, 59).toInstant(zone))
        }
        val before = events.forDay(date, zone, null, null).showerSeed(date.atTime(23, 59).toInstant(zone))
        val after = events.forDay(date.plusDays(1), zone, null, null)
            .showerSeed(date.plusDays(1).atTime(0, 1).toInstant(zone))
        assertNotNull(before)
        assertEquals(before, after)
        timer.update(0, enabled = true, showerSeed = before)
        val first = timer.nextStart
        timer.update(5 * second, enabled = true, showerSeed = after)
        assertEquals(first, timer.nextStart)

        val counts = mutableSetOf<Int>()
        var previous = 0L
        repeat(24) {
            val start = checkNotNull(timer.nextStart)
            assertTrue(start - previous in 20 * second..40 * second)
            timer.startIfDue(start)
            val traces = linkedMapOf<Pair<Float, Float>, Pair<Int, ShootingStar>>()
            for (ms in 0..2000) {
                timer.frame(start + ms * 1_000_000L).forEach { trace, _ ->
                    traces.putIfAbsent(trace.directionX to trace.directionY, ms to trace)
                }
            }
            assertFalse(timer.isBurstActive(start + 2 * second))
            counts += traces.size
            val values = traces.values.toList()
            assertEquals(0, values.first().first)
            assertTrue(values.zipWithNext().all { (a, b) -> b.first - a.first in 150..600 })
            assertEquals(1, values.map { (_, trace) -> trace.originX to trace.originY }.distinct().size)
            previous = start
        }
        assertEquals(setOf(1, 2, 3), counts)
    }
}
