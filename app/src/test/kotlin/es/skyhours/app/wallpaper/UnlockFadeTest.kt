package es.skyhours.app.wallpaper

import es.skyhours.app.sky.DayMoonState
import es.skyhours.app.sky.MoonLook
import es.skyhours.app.sky.MotionFrame
import es.skyhours.app.sky.RenderOptions
import es.skyhours.app.sky.ShootingStar
import es.skyhours.app.sky.ShootingStarFrame
import es.skyhours.app.sky.SkySchedule
import es.skyhours.app.sky.SkyState
import es.skyhours.app.sky.TestData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UnlockFadeTest {
    private val palette = TestData.palette
    private val night = SkySchedule.fixedState(TestData.celestial, palette.require("sky-2330"))
    private val noon = SkySchedule.fixedState(TestData.celestial, palette.require("sky-1204"))
    private val noonLater = noon.copy(b = palette.require("sky-1540"), mix = 0.03f, sunElevation = 60f)

    private fun worth(
        enabled: Boolean = true, animations: Boolean = true, age: Long = 120_000, prev: SkyState? = night, cur: SkyState = noon,
    ) = prev?.let { UnlockFade.worthFading(enabled && animations, age, still(it), still(cur)) } ?: false

    private fun still(state: SkyState) = WallpaperFrame.Still(state, RenderOptions())

    // ---- when to fade ----------------------------------------------------------------------------

    @Test fun fadesAfterMoreThanAMinuteWhenTheSkyChanged() {
        assertTrue(worth())
        assertTrue(worth(age = 60_001, prev = noon, cur = noonLater))
    }

    @Test fun brightToDarkJumpsButDuskAndDarkToBrightFade() {
        val dusk = SkySchedule.fixedState(TestData.celestial, palette.require("sky-1848"))
        assertFalse(worth(prev = noon, cur = night, age = 3_600_000))
        assertTrue(worth(prev = dusk, cur = night, age = 3_600_000))
        assertTrue(worth(prev = night, cur = noon))
        val blend = WallpaperFrame.blend(still(noon), still(night), 0.9f)
        assertTrue(UnlockFade.worthFading(true, 120_000, blend, still(night)))
    }

    // ---- when to jump straight to the current sky on wake ----------------------------------------

    private fun jumps(
        fade: Boolean = true, age: Long = 3_600_000, prev: SkyState = noon, cur: SkyState = night,
    ) = UnlockFade.jumpsOnWake(fade, age, still(prev), still(cur))

    @Test fun jumpsWhenTheSkyDarkensTooMuchToFade() {
        assertTrue(jumps())
        assertFalse(worth(prev = noon, cur = night, age = 3_600_000))
    }

    @Test fun neverJumpsWhereTheFadeRuns() {
        val dusk = SkySchedule.fixedState(TestData.celestial, palette.require("sky-1848"))
        assertFalse(jumps(prev = night, cur = noon))
        assertFalse(jumps(prev = dusk, cur = night))
        assertFalse(jumps(prev = noon, cur = noonLater, age = 60_001))
    }

    @Test fun jumpsWhenNoFadeIsAllowedButTheSkyChanged() {
        assertTrue(jumps(fade = false, prev = night, cur = noon))
    }

    @Test fun doesNotJumpForARecentOrIdenticalSky() {
        assertFalse(jumps(age = 60_000))
        assertFalse(jumps(age = 0))
        assertFalse(jumps(prev = noon, cur = noon))
        assertFalse(jumps(fade = false, prev = night, cur = night))
    }

    @Test fun aFrameDrawnByTheJumpIsNotJumpedOnAgain() {
        // After the early draw the frame is fresh and equal to the current sky.
        assertFalse(jumps(age = 100, prev = night, cur = night))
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
        val same = noon.copy(mix = 0.001f, sunElevation = 61.9f)
        assertFalse(worth(prev = noon, cur = same))
        assertFalse(worth(prev = night, cur = night))
    }

    @Test fun invisibleCelestialLayersDoNotTriggerAFade() {
        val differentPhase = MoonLook(0.9f, false)
        assertFalse(worth(prev = noon, cur = noon.withMoon(differentPhase)))
        assertTrue(worth(prev = night, cur = night.withMoon(differentPhase)))
        val disabled = RenderOptions(sunMoon = false, stars = false)
        val empty = night.copy(sunElevation = 0f, sunOpacity = 1f, moonOpacity = 0f, moon = differentPhase, starsOpacity = 0f)
        assertFalse(UnlockFade.worthFading(
            true, 120_000, WallpaperFrame.Still(night, disabled), WallpaperFrame.Still(empty, disabled),
        ))
        assertTrue(UnlockFade.worthFading(true, 120_000, still(night), WallpaperFrame.Still(night, disabled)))
    }

    @Test fun seesTheMoonTurningAndTheBodiesWarming() {
        val moon = night.withMoon(MoonLook(0.4f, waxing = true))
        fun turned(deg: Float, base: SkyState = moon) = base.withMoon(base.moon.copy(tiltDegrees = deg))
        assertTrue(UnlockFade.sameImage(still(turned(10f)), still(turned(10.5f))))
        assertFalse(UnlockFade.sameImage(still(turned(10f)), still(turned(12f))))
        assertFalse(UnlockFade.sameImage(still(turned(0f)), still(turned(90f))))
        // The turn is circular: 179 and -179 degrees are two degrees apart.
        assertFalse(UnlockFade.sameImage(still(turned(179f)), still(turned(-179f))))
        assertTrue(UnlockFade.sameImage(still(turned(179.8f)), still(turned(-179.8f))))
        assertTrue(UnlockFade.sameImage(still(moon.copy(moonWarmth = 0.30f)), still(moon.copy(moonWarmth = 0.31f))))
        assertFalse(UnlockFade.sameImage(still(moon), still(moon.copy(moonWarmth = 0.4f))))
        // The sun: only when it shows.
        val sunrise = SkySchedule.fixedState(TestData.celestial, palette.require("sky-0647"))
        assertTrue(UnlockFade.sameImage(still(sunrise), still(sunrise.copy(sunWarmth = 0.01f))))
        assertFalse(UnlockFade.sameImage(still(sunrise), still(sunrise.copy(sunWarmth = 0.3f))))
        assertTrue(UnlockFade.sameImage(still(night), still(night.copy(sunWarmth = 0.5f))))
        // The day moon: tilt and warmth are part of what it looks like.
        fun dayMoon(tilt: Float) = noon.copy(dayMoon = DayMoonState(0.5f, 0.5f, 0.18f, MoonLook(0.4f, waxing = true, tiltDegrees = tilt)))
        assertFalse(UnlockFade.sameImage(still(dayMoon(0f)), still(dayMoon(40f))))
        assertTrue(UnlockFade.sameImage(still(dayMoon(40f)), still(dayMoon(40.4f))))
        assertFalse(UnlockFade.sameImage(still(dayMoon(40f)), still(dayMoon(40f).copy(moonWarmth = 0.4f))))
    }

    @Test fun comparesVisibleSunAndMoonPositionsWithinThePixelTolerance() {
        assertTrue(UnlockFade.sameImage(still(noon), still(noon.copy(sunX = noon.sunX + 0.001f))))
        assertFalse(UnlockFade.sameImage(still(noon), still(noon.copy(sunX = noon.sunX + 0.003f))))
        assertTrue(UnlockFade.sameImage(still(night), still(night.copy(sunX = night.sunX + 0.1f))))
        assertTrue(UnlockFade.sameImage(still(night), still(night.copy(moonX = night.moonX + 0.001f, moonY = night.moonY + 0.001f))))
        assertFalse(UnlockFade.sameImage(still(night), still(night.copy(moonX = night.moonX + 0.003f))))
        assertFalse(UnlockFade.sameImage(still(night), still(night.copy(moonY = night.moonY + 0.003f))))
    }

    @Test fun comparesVisibleDayMoonPositionsWithinThePixelTolerance() {
        val moon = DayMoonState(0.5f, 0.5f, 0.18f, MoonLook.CRESCENT)
        val day = noon.copy(dayMoon = moon)
        assertTrue(worth(prev = noon, cur = day))
        assertFalse(worth(prev = day, cur = day.copy(dayMoon = moon.copy(x = moon.x + 0.001f))))
        assertTrue(worth(prev = day, cur = day.copy(dayMoon = moon.copy(x = moon.x + 0.003f))))
        val hidden = RenderOptions(sunMoon = false)
        assertTrue(UnlockFade.sameImage(WallpaperFrame.Still(day, hidden), WallpaperFrame.Still(noon, hidden)))
    }

    @Test fun comparesEclipseDepthAndOnlyDrawnShootingStars() {
        val eclipsed = night.withMoon(night.moon.copy(eclipse = 1f))
        val meteor = night.copy(meteorSeed = 1234)
        assertFalse(UnlockFade.sameImage(still(night), still(eclipsed)))
        assertTrue(UnlockFade.sameImage(still(night), still(meteor)))
        val trace = ShootingStar(0.5f, 0.1f, 0.8f, 0.6f, 0.4f)
        val withTrace = still(night).copy(motion = MotionFrame(shootingStars = ShootingStarFrame(listOf(trace))))
        assertFalse(UnlockFade.sameImage(still(night), withTrace))
        assertTrue(UnlockFade.sameImage(still(night), withTrace.withoutShootingStars()))
        val hidden = RenderOptions(sunMoon = false, stars = false)
        assertTrue(UnlockFade.sameImage(WallpaperFrame.Still(night, hidden),
            WallpaperFrame.Still(eclipsed.copy(meteorSeed = 1234), hidden)))
    }

    @Test fun liveFadePreservesTheAnimationPhase() {
        val live = still(night).copy(motion = MotionFrame(animT = 23.0))
        assertTrue(UnlockFade.sameImage(live, live.copy(state = night.copy(meteorSeed = 1234))))
        assertFalse(UnlockFade.sameImage(live, live.copy(motion = MotionFrame(animT = 23.5))))
        assertTrue(UnlockFade.sameImage(live, live.copy(state = night.copy(showerSeed = 7))))
        assertTrue(UnlockFade.sameImage(live, live.copy(options = RenderOptions(skyEvents = false))))
        val current = still(noon).copy(motion = live.motion)
        assertTrue(UnlockFade.worthFading(true, 120_000L, live, current))
        val blend = WallpaperFrame.blend(live, current, 0.4f) as WallpaperFrame.Blend
        assertEquals(live, blend.from)
        assertEquals(current, blend.to)
    }

    @Test fun comparesTheOledOptionAndTheStopsThatAreActuallyDrawn() {
        val oled = RenderOptions(oledNight = true)
        assertFalse(UnlockFade.sameImage(still(night), WallpaperFrame.Still(night, oled)))
        val renamed = SkySchedule.fixedState(TestData.celestial, es.skyhours.app.sky.Sky(
            id = "unmodified-night", order = night.a.order, minutes = night.a.minutes,
            sunElevation = night.a.sunElevation, name = night.a.name, colors = night.a.colors, darkText = night.a.darkText,
        )).copy(moonOpacity = night.moonOpacity)
        assertTrue(UnlockFade.sameImage(still(night), still(renamed)))
        assertFalse(UnlockFade.sameImage(WallpaperFrame.Still(night, oled), WallpaperFrame.Still(renamed, oled)))
    }

    @Test fun aPartialBlendCanStillDifferFromItsOriginalSky() {
        val previous = WallpaperFrame.blend(still(night), still(noon), 0.8f)
        assertFalse(UnlockFade.worthFading(true, 120_000, previous, still(night)))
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
        fun run(startMs: Long = 10_000, maxFrames: Int = 1000, stopAfter: Int = Int.MAX_VALUE, intervalMs: Long = UnlockFade.MIN_FRAME_MS): Int {
            clock = startMs.toDouble()
            runner.start(startMs, intervalMs)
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

    @Test fun anAnimatedFadeAlsoRespectsTheLiveFrameCap() {
        val fake = Fake(1000.0 / 120.0)
        fake.run(intervalMs = 42L)
        assertTrue(fake.draws.size in 18..24)
        assertEquals(1, fake.finished)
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
