package es.skyhours.app.wallpaper

import es.skyhours.app.sky.MoonLook
import es.skyhours.app.sky.RenderOptions
import es.skyhours.app.sky.SkyState
import es.skyhours.app.sky.TestData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UnlockFadeTest {
    private val palette = TestData.palette
    private val night = SkyState(palette.require("sky-2330"), palette.require("sky-2330"), 0f, -52f, 0f, 1f, MoonLook.CRESCENT, 1f)
    private val noon = SkyState(palette.require("sky-1204"), palette.require("sky-1204"), 0f, 62f, 1f, 0f)
    private val noonLater = SkyState(palette.require("sky-1204"), palette.require("sky-1540"), 0.03f, 60f, 1f, 0f)

    private fun worth(
        enabled: Boolean = true, animations: Boolean = true, age: Long = 120_000, prev: SkyState? = night, cur: SkyState = noon,
    ) = UnlockFade.worthFading(enabled, animations, age, prev?.let(::still), still(cur))

    private fun still(state: SkyState) = WallpaperFrame.Still(state, RenderOptions())

    // ---- when to fade ----------------------------------------------------------------------------

    @Test fun fadesAfterMoreThanAMinuteWhenTheSkyChanged() {
        assertTrue(worth())
        assertTrue(worth(age = 60_001, prev = noon, cur = noonLater))
    }

    @Test fun neverWithinTheFirstMinute() {
        assertFalse(worth(age = 59_000))
        assertFalse(worth(age = 60_000))
        assertFalse(worth(age = 0))
    }

    @Test fun neverWithoutAPreviousFrameOrWithTheSwitchOffOrWithoutSystemAnimations() {
        assertFalse(worth(prev = null))
        assertFalse(worth(enabled = false))
        assertFalse(worth(animations = false))
    }

    @Test fun noFadeBetweenSkiesNobodyCouldTellApart() {
        val same = SkyState(noon.a, noon.b, 0.001f, 61.9f, 1f, 0f)
        assertFalse(worth(prev = noon, cur = same))
        assertFalse(worth(prev = night, cur = night))
    }

    @Test fun invisibleCelestialLayersDoNotTriggerAFade() {
        val differentPhase = MoonLook(0.9f, false)
        assertFalse(worth(prev = noon, cur = noon.withMoon(differentPhase)))
        assertTrue(worth(prev = night, cur = night.withMoon(differentPhase)))
        val disabled = RenderOptions(sunMoon = false, stars = false)
        val empty = SkyState(night.a, night.b, night.mix, 0f, 1f, 0f, differentPhase, 0f)
        assertFalse(UnlockFade.worthFading(
            true, true, 120_000, WallpaperFrame.Still(night, disabled), WallpaperFrame.Still(empty, disabled),
        ))
        assertTrue(UnlockFade.worthFading(true, true, 120_000, still(night), WallpaperFrame.Still(night, disabled)))
    }

    @Test fun aPartialBlendCanStillDifferFromItsOriginalSky() {
        val previous = WallpaperFrame.blend(still(night), still(noon), 0.8f)
        assertTrue(UnlockFade.worthFading(true, true, 120_000, previous, still(night)))
    }

    @Test fun aRecentlyPublishedLockBlendMatchesItsDestinationOnHome() {
        val lock = Any()
        val home = Any()
        val drawnAt = 120_000L
        try {
            LiveEngines.publish(lock, WallpaperFrame.blend(still(night), still(noon), 0.25f), drawnAt)
            assertTrue(LiveEngines.recentMatching(home, still(noon), drawnAt + 500))
            assertFalse(LiveEngines.recentMatching(home, still(night), drawnAt + 500))
            assertFalse(LiveEngines.recentMatching(home, still(noon), drawnAt + UnlockFade.MIN_AGE_MS))
        } finally {
            LiveEngines.remove(lock)
        }
    }

    @Test fun progressIsEasedFromZeroToOne() {
        assertEquals(0f, UnlockFade.progress(0), 0f)
        assertEquals(1f, UnlockFade.progress(1000), 0f)
        assertEquals(1f, UnlockFade.progress(5000), 0f)
        assertEquals(0.5f, UnlockFade.progress(500), 1e-6f)
        var last = -1f
        for (ms in 0..1000 step 10) { val p = UnlockFade.progress(ms.toLong()); assertTrue(p >= last); last = p }
        assertTrue(UnlockFade.progress(100) < 0.1f) // eased: slow start
    }

    // ---- the runner ------------------------------------------------------------------------------

    /** A fake Choreographer: frames at a fixed period, driven by hand. */
    private class Fake(val periodMs: Double, val draws: MutableList<Float> = mutableListOf(), val failFirst: Int = 0) {
        var pending: ((Long) -> Unit)? = null
        var finished = 0
        var cancelled = 0
        var clock = 0.0
        private var failures = failFirst
        val runner = FadeRunner(
            postFrame = { cb -> pending = cb },
            cancelFrame = { cancelled++; pending = null },
            drawFrame = { p -> if (failures > 0) { failures--; false } else { draws += p; true } },
            onFinished = { finished++ },
        )

        /** Runs vsyncs until the runner stops asking, at most [maxFrames]. Returns the frames delivered. */
        fun run(startMs: Long = 10_000, maxFrames: Int = 1000, stopAfter: Int = Int.MAX_VALUE): Int {
            clock = startMs.toDouble()
            runner.start(startMs)
            var n = 0
            while (pending != null && n < maxFrames && n < stopAfter) {
                clock += periodMs
                val cb = pending!!
                pending = null
                cb(clock.toLong())
                n++
            }
            return n
        }
    }

    @Test fun aboutSixtyFramesInOneSecondAtSixtyHertz() {
        val f = Fake(1000.0 / 60)
        f.run()
        println("fade: ${f.draws.size} frames drawn at 60 Hz")
        assertTrue("${f.draws.size}", f.draws.size in 50..62)
        assertEquals(1, f.finished)
        assertFalse(f.runner.running)
    }

    @Test fun theFrameRateIsCappedAtOneHundredTwentyHertz() {
        val f = Fake(1000.0 / 120)
        f.run()
        println("fade: ${f.draws.size} frames drawn at 120 Hz")
        assertTrue("${f.draws.size}", f.draws.size in 30..62)
        assertEquals(1, f.finished)
    }

    @Test fun slowScreensDrawEveryFrame() {
        val f = Fake(1000.0 / 30)
        f.run()
        assertTrue("${f.draws.size}", f.draws.size in 25..31)
    }

    @Test fun progressRisesMonotonicallyAndFinishesOnce() {
        val f = Fake(1000.0 / 60)
        f.run()
        assertTrue(f.draws.first() < 0.05f)
        assertTrue(f.draws.last() > 0.95f)
        for (i in 1 until f.draws.size) assertTrue(f.draws[i] >= f.draws[i - 1])
        assertEquals(1, f.finished)
    }

    @Test fun hidingMidwayStopsEverythingWithoutFinishing() {
        val f = Fake(1000.0 / 60)
        f.run(stopAfter = 20)
        val drawn = f.draws.size
        assertTrue(f.runner.running)
        f.runner.cancel()
        assertFalse(f.runner.running)
        assertEquals(1, f.cancelled)
        assertEquals(null, f.pending)
        assertEquals(0, f.finished)
        assertEquals(drawn, f.draws.size)
    }

    @Test fun cancellingWhenNothingRunsDoesNothing() {
        val f = Fake(16.0)
        f.runner.cancel()
        assertEquals(0, f.cancelled)
    }

    @Test fun aFrameThatCouldNotBeDrawnIsRetriedOnTheNext() {
        val f = Fake(1000.0 / 60, failFirst = 3)
        f.run()
        assertTrue(f.draws.size in 45..60)
        assertEquals(1, f.finished)
    }

    @Test fun startingAgainRestartsFromZero() {
        val f = Fake(1000.0 / 60)
        f.run(stopAfter = 30)
        val before = f.draws.size
        f.run(startMs = 50_000)
        assertTrue(f.draws.size - before in 50..62)
        assertTrue(f.draws[before] < 0.05f)
        assertEquals(1, f.finished)
    }
}
