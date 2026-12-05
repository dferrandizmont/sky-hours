package es.skyhours.app.wallpaper

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class RedrawLoopTest {
    private class Fake {
        var pending: Runnable? = null
        var delay = -1L
        var draws = 0
        var drawn = 0
        val results = ArrayDeque<Boolean>()
        val loop = RedrawLoop(
            post = { r, d -> pending = r; delay = d },
            cancelPost = { if (pending === it) pending = null },
            drawFrame = { draws++; results.removeFirstOrNull() ?: true },
            onDrawn = { drawn++ },
        ).apply { visible = true; surfaceReady = true; configured = true }

        fun fire() {
            val r = pending ?: error("nothing scheduled")
            pending = null
            r.run()
        }
    }

    @Test fun drawsOnceAndSchedulesTheNextWhileAutomatic() {
        val f = Fake()
        f.loop.redraw()
        assertEquals(1, f.draws)
        assertEquals(1, f.drawn)
        assertEquals(RedrawLoop.REDRAW_INTERVAL_MS, f.delay)
        assertNotNull(f.pending)
        f.fire()
        assertEquals(2, f.draws)
    }

    @Test fun fixedModeNeverSchedules() {
        val f = Fake()
        f.loop.automatic = false
        f.loop.redraw()
        assertEquals(1, f.draws)
        assertNull(f.pending)
    }

    @Test fun aFailedFrameDoesNotStopTheClock() {
        val f = Fake()
        f.results.addAll(listOf(false, false, true))
        f.loop.redraw()
        assertEquals(0, f.drawn)
        assertEquals(RedrawLoop.RETRY_MS, f.delay)
        f.fire() // second failure
        assertEquals(RedrawLoop.RETRY_MS, f.delay)
        f.fire() // success
        assertEquals(3, f.draws)
        assertEquals(1, f.drawn)
        assertEquals(RedrawLoop.REDRAW_INTERVAL_MS, f.delay)
        assertNotNull(f.pending)
    }

    @Test fun retriesAreBoundedThenTheNormalRhythmResumes() {
        val f = Fake()
        f.results.addAll(List(20) { false })
        f.loop.redraw()
        var guard = 0
        while (f.delay == RedrawLoop.RETRY_MS && f.pending != null && guard++ < 50) f.fire()
        assertEquals(1 + RedrawLoop.MAX_RETRIES, f.draws)
        assertEquals(RedrawLoop.REDRAW_INTERVAL_MS, f.delay)
        assertNotNull(f.pending)
    }

    @Test fun fixedModeRetriesAFailedFrameButThenStops() {
        val f = Fake()
        f.loop.automatic = false
        f.results.addAll(List(20) { false })
        f.loop.redraw()
        var guard = 0
        while (f.delay == RedrawLoop.RETRY_MS && f.pending != null && guard++ < 50) f.fire()
        assertEquals(1 + RedrawLoop.MAX_RETRIES, f.draws)
        assertEquals(RedrawLoop.FIXED_RECOVERY_MS, f.delay)
        f.fire()
        assertEquals(RedrawLoop.FIXED_RECOVERY_MS, f.delay)
        f.results.clear()
        f.fire()
        assertNull(f.pending)
    }

    @Test fun hidingCancelsAndShowingDrawsAgain() {
        val f = Fake()
        f.loop.redraw()
        f.loop.visible = false
        f.loop.cancel()
        assertNull(f.pending)
        f.loop.redraw() // e.g. a settings change while hidden: nothing
        assertEquals(1, f.draws)
        assertNull(f.pending)
        f.loop.visible = true
        f.loop.redraw()
        assertEquals(2, f.draws)
        assertNotNull(f.pending)
    }

    @Test fun destroyedSurfaceStopsAndARecreatedOneRestarts() {
        val f = Fake()
        f.loop.redraw()
        f.loop.surfaceReady = false
        f.loop.cancel()
        assertNull(f.pending)
        f.loop.redraw()
        assertEquals(1, f.draws)
        // A retry that was pending when the surface went away must not draw on the dead surface.
        val g = Fake()
        g.results.add(false)
        g.loop.redraw()
        assertEquals(RedrawLoop.RETRY_MS, g.delay)
        g.loop.surfaceReady = false
        g.loop.cancel()
        assertNull(g.pending)
        g.loop.surfaceReady = true
        g.loop.redraw()
        assertEquals(2, g.draws)
        assertEquals(1, g.drawn)
        assertNotNull(g.pending)
    }

    @Test fun nothingIsDrawnBeforeTheSettingsArrive() {
        val f = Fake()
        f.loop.configured = false
        f.loop.redraw()
        assertEquals(0, f.draws)
        assertNull(f.pending)
    }

    @Test fun aRepeatedRedrawNeverStacksTimers() {
        val f = Fake()
        repeat(5) { f.loop.redraw() }
        assertEquals(5, f.draws)
        assertNotNull(f.pending)
        f.fire()
        assertEquals(6, f.draws)
    }

    @Test fun liveFramesAreCappedAndRefreshTheSkyOnlyEveryThreeMinutes() {
        var pending: ((Long) -> Unit)? = null
        var stillDraws = 0
        val draws = mutableListOf<Pair<Double, Boolean>>()
        val loop = RedrawLoop(
            post = { _, _ -> error("Live frames use vsync") },
            cancelPost = {},
            drawFrame = { stillDraws++; true },
            animation = RedrawLoop.Animation(
                fps = 24,
                postFrame = { pending = it },
                cancelFrame = { pending = null },
                drawFrame = { seconds, refresh -> draws += seconds to refresh; true },
            ),
        ).apply {
            visible = true
            surfaceReady = true
            configured = true
            liveSky = true
        }

        loop.redraw()
        for (frame in 0 until 120) pending!!.invoke(frame * 1_000_000_000L / 120)
        assertEquals(24, draws.size)
        assertEquals(listOf(0.0 to true), draws.filter { it.second })
        pending!!.invoke(180_000_000_000L)
        val refreshed = draws.last()
        assertEquals(180.0, refreshed.first, 1e-9)
        assertEquals(true, refreshed.second)

        loop.visible = false
        loop.cancel()
        assertNull(pending)
        loop.visible = true
        loop.redraw()
        pending!!.invoke(300_000_000_000L)
        assertEquals(refreshed, draws.last())

        assertEquals(0, stillDraws)
        loop.automatic = false
        loop.redraw()
        assertEquals(1, stillDraws)
        assertNull(pending)
    }
}
