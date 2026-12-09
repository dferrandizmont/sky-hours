package es.skyhours.app.wallpaper

import es.skyhours.app.sky.MotionFrame
import es.skyhours.app.sky.MotionScene
import es.skyhours.app.sky.ShootingStarConditions
import es.skyhours.app.sky.ShootingStarTimer
import es.skyhours.app.sky.SkyMotion
import es.skyhours.app.sky.SkySchedule
import es.skyhours.app.sky.TestData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RedrawLoopTest {
    private class Fake {
        var pending: Runnable? = null
        var delay = -1L
        var draws = 0
        var drawn = 0
        var now = 0L
        val results = ArrayDeque<Boolean>()
        val loop = RedrawLoop(
            post = { r, d -> pending = r; delay = d },
            cancelPost = { if (pending === it) pending = null },
            drawFrame = { _, _ -> draws++; results.removeFirstOrNull() ?: true },
            onDrawn = { drawn++ },
            nowNanos = { now },
        ).apply { visible = true; surfaceReady = true; configured = true }

        fun fire() {
            val r = pending ?: error("nothing scheduled")
            pending = null
            now += delay * 1_000_000L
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

    private class MotionFake(
        var layers: SkyMotion,
        intervalMs: Long = RedrawLoop.REDRAW_INTERVAL_MS,
        readScene: (() -> MotionScene)? = null,
        drawFrame: (MotionFrame, Boolean) -> Unit = { _, _ -> },
        onDrawn: () -> Unit = {},
    ) {
        var pendingFrame: ((Long) -> Unit)? = null
        var pendingWake: Runnable? = null
        var wakeDelay = -1L
        var frameDelay = -1L
        var now = 0L
        var frameRequests = 0
        val draws = mutableListOf<Pair<MotionFrame, Boolean>>()
        val loop = RedrawLoop(
            post = { callback, wait -> pendingWake = callback; wakeDelay = wait },
            cancelPost = { if (pendingWake == it) pendingWake = null },
            drawFrame = { motion, refresh -> draws += motion to refresh; drawFrame(motion, refresh); true },
            onDrawn = onDrawn,
            intervalMs = intervalMs,
            nowNanos = { now },
            animation = RedrawLoop.Animation(
                fps = 24,
                shootingStars = ShootingStarTimer(TestData.celestial.live, TestData.skyEvents.appearance.meteor),
                readScene = readScene ?: { MotionScene(layers) },
                readShootingStarConditions = { ShootingStarConditions(layers.shootingStars) },
                postFrame = { cb, wait -> pendingFrame = cb; frameDelay = wait; frameRequests++ },
                cancelFrame = { pendingFrame = null },
            ),
        ).apply {
            visible = true
            surfaceReady = true
            configured = true
        }

        fun frame(at: Long) {
            now = at
            val callback = checkNotNull(pendingFrame)
            pendingFrame = null
            callback(now)
        }

        fun wake() {
            now += wakeDelay * 1_000_000L
            val callback = checkNotNull(pendingWake)
            pendingWake = null
            callback.run()
        }
    }

    @Test fun liveFramesAreCappedAndRefreshTheSkyOnlyEveryThreeMinutes() {
        val f = MotionFake(SkyMotion(stars = true))
        f.loop.redraw()
        for (frame in 0 until 120) f.frame(frame * 1_000_000_000L / 120)
        assertEquals(24, f.draws.size)
        assertEquals(listOf(MotionFrame(animT = 0.0) to true), f.draws.filter { it.second })
        f.frame(180_000_000_000L)
        val refreshed = f.draws.last()
        assertEquals(180.0, checkNotNull(refreshed.first.animT), 1e-9)
        assertEquals(true, refreshed.second)

        f.loop.visible = false
        f.loop.cancel()
        assertNull(f.pendingFrame)
        f.loop.visible = true
        f.now = 300_000_000_000L
        f.loop.redraw()
        f.frame(f.now)
        assertEquals(refreshed, f.draws.last())
    }

    @Test fun shootingStarsRequestZeroFrameCallbacksBetweenBurstsAndDrawOneCleanFrame() {
        val f = MotionFake(SkyMotion(shootingStars = true), intervalMs = 300_000)
        f.loop.redraw()
        assertEquals(0, f.frameRequests)
        assertEquals(1, f.draws.size)
        assertTrue(f.wakeDelay in 60_000L..120_000L)
        f.wake()
        assertNotNull(f.pendingFrame)
        assertNull(f.pendingWake)
        val start = f.now
        var frame = 0L
        while (f.pendingFrame != null && frame < 130) f.frame(start + frame++ * 1_000_000_000L / 120)
        val burst = f.draws.drop(1)
        assertTrue(burst.size in 20..21)
        assertTrue(burst.dropLast(1).all { it.first.shootingStars.size == 1 && it.first.animT == null })
        assertEquals(MotionFrame(), burst.last().first)
        assertTrue(burst.none { it.second })
        assertNull(f.pendingFrame)
        val requests = f.frameRequests
        val draws = f.draws.size
        f.layers = SkyMotion() // Dawn before the next deadline.
        f.wake()
        assertEquals(requests, f.frameRequests)
        assertEquals(draws, f.draws.size)
        assertNull(f.pendingFrame)
    }

    @Test fun skyRefreshWinsWhenItComesBeforeTheNextBurst() {
        val f = MotionFake(SkyMotion(shootingStars = true), intervalMs = 30_000)
        f.loop.redraw()
        assertEquals(30_000L, f.wakeDelay)
        f.wake()
        assertEquals(listOf(true, true), f.draws.map { it.second })
        assertEquals(0, f.frameRequests)
    }

    @Test fun changingWallpaperDestinationErasesAnActiveTrailAndPreservesTheNextWait() {
        val f = MotionFake(SkyMotion(shootingStars = true), intervalMs = 300_000)
        f.loop.redraw()
        f.wake()
        val burstStart = f.now
        f.frame(burstStart)
        f.frame(burstStart + 250_000_000L)
        val moving = f.draws.last().first.shootingStars
        assertEquals(1, moving.size)
        moving.forEach { _, progress -> assertTrue(progress > 0f) }

        f.loop.onDestinationChanged()
        assertEquals(MotionFrame(), f.draws.last().first)
        assertNull(f.pendingFrame)
        val remaining = f.wakeDelay
        assertTrue(remaining in 59_750L..119_750L)

        f.now += 20_000_000_000L
        f.loop.onDestinationChanged()
        assertEquals(remaining - 20_000L, f.wakeDelay)
        f.wake()
        f.frame(f.now)
        assertTrue(f.draws.last().first.shootingStars.isNotEmpty())
    }

    @Test fun meteorDeadlineKeepsThePublishedSkyAndColorsUntilTheOrdinaryRefresh() {
        val palette = TestData.palette
        val dusk = palette.require("sky-1848")
        val night = palette.require("sky-2330")
        val from = SkySchedule.fixedState(TestData.celestial, dusk).copy(b = night, mix = 0.49f)
        val to = from.copy(mix = 0.51f)
        var current = from
        var published = current
        var color = launcherColorSky(published)
        var notifications = 0
        var sceneReads = 0
        val f = MotionFake(
            layers = SkyMotion(shootingStars = true),
            readScene = {
                sceneReads++
                published = current
                MotionScene(SkyMotion(shootingStars = true))
            },
            drawFrame = { motion, _ ->
                if (motion.shootingStars.isNotEmpty()) assertEquals(from, published)
            },
            onDrawn = {
                val selection = launcherColorSky(published)
                if (selection != color || notifications == 0) {
                    color = selection
                    notifications++
                }
            },
        )
        f.loop.redraw()
        assertEquals(1, notifications)
        current = to
        f.wake()
        val start = f.now
        f.frame(start)
        f.frame(start + 900_000_000L)
        assertEquals(1, sceneReads)
        assertEquals(1, notifications)
        assertEquals(from.a, color)
        assertEquals(MotionFrame(), f.draws.last().first)

        f.layers = SkyMotion()
        if (f.now + f.wakeDelay * 1_000_000L < 180_000_000_000L) f.wake()
        f.wake()
        assertEquals(2, sceneReads)
        assertEquals(2, notifications)
        assertEquals(to.b, color)
    }

    @Test fun cloudsAloneUseFourFramesPerSecond() {
        val f = MotionFake(SkyMotion(clouds = true))
        f.loop.redraw()
        for (frame in 0L..4L) {
            f.frame(frame * 250_000_000L)
            assertEquals(250L, f.frameDelay)
        }
        assertEquals(listOf(0.0, 0.25, 0.5, 0.75, 1.0), f.draws.map { it.first.cloudT })
        assertTrue(f.draws.all { it.first.animT == null })
    }
}
