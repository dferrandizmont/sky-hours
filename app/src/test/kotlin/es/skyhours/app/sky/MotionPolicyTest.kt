package es.skyhours.app.sky

import es.skyhours.app.data.AppSettings
import es.skyhours.app.wallpaper.RedrawLoop
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class MotionPolicyTest {
    private val renderer = SkyRenderer(TestData.celestial, TestData.palette.stops, TestData.skyEvents.appearance)
    private val night = state("sky-2330")
    private val day = state("sky-1204")

    private fun state(id: String) = SkySchedule.fixedState(TestData.celestial, TestData.palette.require(id))

    @Test fun toggleCombinationsOnlyMoveLayersThatAreVisibleInTheScene() {
        for (flags in 0 until 64) {
            val settings = AppSettings(
                liveSky = flags and 1 != 0,
                stars = flags and 2 != 0,
                sunMoon = flags and 4 != 0,
                shootingStars = flags and 8 != 0,
                skyEvents = flags and 16 != 0,
                clouds = flags and 32 != 0,
            )
            val litNight = night.withMoon(MoonLook(1f, true))
            val dayMotion = SkyMotion.resolve(settings, day, renderer, visible = true, powerSave = false, animationsEnabled = true)
            val nightMotion = SkyMotion.resolve(settings, litNight, renderer, visible = true, powerSave = false, animationsEnabled = true)
            assertEquals(settings.liveSky && settings.clouds, dayMotion.clouds)
            assertEquals(settings.liveSky && settings.sunMoon, dayMotion.halos)
            assertFalse(dayMotion.stars)
            assertFalse(dayMotion.shootingStars)
            assertEquals(settings.liveSky && settings.stars, nightMotion.stars)
            assertEquals(settings.stars && settings.shootingStars, nightMotion.shootingStars)
            assertFalse(nightMotion.clouds)
        }
    }

    @Test fun fixedHiddenBatterySaverAndRemoveAnimationsDisableEveryLayerIncludingTheFade() {
        val settings = AppSettings(liveSky = true, shootingStars = true)
        assertTrue(SkyMotion.resolve(settings, night, renderer, visible = true, powerSave = false, animationsEnabled = true).unlockFade)
        for (flags in 1 until 16) {
            assertEquals(SkyMotion(), SkyMotion.resolve(
                settings.copy(fixed = flags and 1 != 0),
                night,
                renderer,
                visible = flags and 2 == 0,
                powerSave = flags and 4 != 0,
                animationsEnabled = flags and 8 == 0,
            ))
        }
    }

    @Test fun shootingStarsRequireStrictNightAndPauseWhileDraggingOrRunningTheDemo() {
        val settings = AppSettings(shootingStars = true, stars = true, skyEvents = false)
        assertFalse(SkyMotion.resolve(settings, night.copy(starsOpacity = 0.9f), renderer, true, false, true).shootingStars)
        assertTrue(SkyMotion.resolve(settings, night.copy(starsOpacity = 0.91f), renderer, true, false, true).shootingStars)
        assertFalse(SkyMotion.resolve(settings, night, renderer, true, false, true, allowShootingStars = false).shootingStars)
        assertFalse(SkyMotion.resolve(settings.copy(stars = false), night, renderer, true, false, true).shootingStars)
    }

    @Test fun starsOffDoesNotAccumulateShootingStarNightOrRequestCallbacks() {
        val settings = AppSettings(stars = false, shootingStars = true)
        val timer = ShootingStarTimer(TestData.celestial.live, TestData.skyEvents.appearance.meteor)
        var wake: Runnable? = null
        var callbacks = 0
        val loop = RedrawLoop(
            post = { action, _ -> wake = action },
            cancelPost = { wake = null },
            drawFrame = { _, _ -> true },
            animation = RedrawLoop.Animation(
                fps = 24,
                shootingStars = timer,
                readScene = { MotionScene(SkyMotion.resolve(settings, night, renderer, true, false, true)) },
                readShootingStarConditions = { error("Stars off must not query shooting star conditions") },
                postFrame = { _, _ -> callbacks++ },
                cancelFrame = {},
            ),
            nowNanos = { 0L },
        ).apply {
            configured = true
            visible = true
            surfaceReady = true
        }

        loop.redraw()

        assertEquals(null, timer.nextStart)
        assertEquals(0, callbacks)
        assertTrue(wake != null)
    }

    @Test fun invisibleCloudsNeverRequestFramesBeforeTheOrdinaryRefresh() {
        val settings = AppSettings(liveSky = true, sunMoon = false, stars = false)
        val dusk = state("sky-1848")
        val edge = dusk.copy(sunElevation = TestData.celestial.clouds.fadeFrom + 0.01f)
        assertTrue(edge.clouds(TestData.celestial, enabled = true).isNotEmpty())
        assertStaysIdle(settings, dusk, day)
        assertStaysIdle(settings, edge, day)
        val oled = day.copy(a = night.a, mix = 0.8f)
        assertTrue(SkyMotion.resolve(settings, oled, renderer, true, false, true).clouds)
        assertStaysIdle(settings.copy(oledNight = true), oled, day)
    }

    @Test fun starsBelowTheDrawingCutEvenAtTheirBrightestNeverRequestFrames() {
        val settings = AppSettings(liveSky = true, sunMoon = false, clouds = false)
        assertStaysIdle(settings, night.copy(starsOpacity = 0.0025f), night)
    }

    @Test fun moonHaloThatRoundsToZeroAtItsPeakNeverRequestsFramesBeforeTheOrdinaryRefresh() {
        val settings = AppSettings(liveSky = true, stars = false, clouds = false, unlockFade = false)
        val crescent = night.copy(sunOpacity = 0f, moonOpacity = 0.01f).withMoon(MoonLook(0.10f, waxing = true))
        val visible = crescent.copy(moonOpacity = 0.02f)
        assertStaysIdle(settings, crescent, visible)
        assertStaysIdle(settings, visible.withMoon(visible.moon.copy(eclipse = 1f)), visible)
    }

    @Test fun sunHaloUsesTheRoundedHorizonLayerToDecideWhetherToRequestFrames() {
        val settings = AppSettings(liveSky = true, stars = false, clouds = false, unlockFade = false)
        val sun = day.copy(moonOpacity = 0f)
        assertStaysIdle(settings, sun.copy(sunOpacity = 0.0019f), sun.copy(sunOpacity = 0.0021f))
    }

    private fun assertStaysIdle(settings: AppSettings, hidden: SkyState, visible: SkyState) {
        var state = hidden
        var wake: Runnable? = null
        var wait = 0L
        var now = 0L
        var callbacks = 0
        var frames = 0
        val loop = RedrawLoop(
            post = { action, ms -> wake = action; wait = ms },
            cancelPost = { wake = null },
            drawFrame = { _, _ -> frames++; true },
            animation = RedrawLoop.Animation(
                fps = 24,
                shootingStars = ShootingStarTimer(TestData.celestial.live, TestData.skyEvents.appearance.meteor),
                readScene = { MotionScene(SkyMotion.resolve(settings, state, renderer, true, false, true)) },
                readShootingStarConditions = { error("No shooting star should be scheduled") },
                postFrame = { _, _ -> callbacks++ },
                cancelFrame = {},
            ),
            nowNanos = { now },
        ).apply {
            configured = true
            this.visible = true
            surfaceReady = true
        }
        loop.redraw()
        assertEquals(1, frames)
        assertEquals(0, callbacks)
        assertEquals(RedrawLoop.REDRAW_INTERVAL_MS, wait)
        state = visible
        now = wait * 1_000_000L
        checkNotNull(wake).run()
        assertEquals(1, callbacks)
    }
}
