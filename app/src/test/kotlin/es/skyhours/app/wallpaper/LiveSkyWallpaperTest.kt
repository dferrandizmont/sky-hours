package es.skyhours.app.wallpaper

import android.app.Application
import android.app.WallpaperManager
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.service.wallpaper.WallpaperService
import android.view.SurfaceHolder
import androidx.core.graphics.createBitmap
import androidx.test.core.app.ApplicationProvider
import es.skyhours.app.SkyHoursApp
import es.skyhours.app.data.AppSettings
import es.skyhours.app.sky.ShootingStarTimer
import java.lang.reflect.Proxy
import java.time.Clock
import java.time.Duration
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowChoreographer

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], shadows = [LiveSkyWallpaperTest.TestEngine::class])
class LiveSkyWallpaperTest {
    @Test fun animationStopsInPowerSaveWithRemoveAnimationsWhenTheScreenTurnsOffAndWhenHidden() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>() as SkyHoursApp
        app.settings.update { it.withManualScheduleChoice().copy(liveSky = true, unlockFade = false, fixed = false) }
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
        val power = shadowOf(app.getSystemService(PowerManager::class.java))
        power.turnScreenOn(true)
        var frames = 0
        val canvas = Canvas(createBitmap(120, 240))
        TestEngine.holder = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(SurfaceHolder::class.java)) { _, method, _ ->
            when (method.name) {
                "lockHardwareCanvas" -> canvas
                "unlockCanvasAndPost" -> { frames++; null }
                else -> error("Unexpected call to ${method.name}")
            }
        } as SurfaceHolder
        val service = Robolectric.buildService(SkyWallpaperService::class.java).create()
        val engine = service.get().onCreateEngine()
        val main = shadowOf(Looper.getMainLooper())
        val scale = Settings.Global.ANIMATOR_DURATION_SCALE
        val oldScale = Settings.Global.getFloat(app.contentResolver, scale, 1f)
        fun advance(ms: Long = 250) = main.idleFor(Duration.ofMillis(ms))

        try {
            engine.onCreate(engine.surfaceHolder)
            engine.onSurfaceChanged(engine.surfaceHolder, 0, 120, 240)
            engine.onVisibilityChanged(true)
            withTimeout(5_000) {
                while (frames < 2) { advance(); delay(1) }
            }

            val beforeRemoveAnimations = frames
            Settings.Global.putFloat(app.contentResolver, scale, 0f)
            advance()
            val noAnimations = frames
            assertEquals(beforeRemoveAnimations + 1, noAnimations)
            advance(1000)
            assertEquals(noAnimations, frames)
            Settings.Global.putFloat(app.contentResolver, scale, 1f)
            withTimeout(5_000) {
                while (frames <= noAnimations + 1) { advance(); delay(1) }
            }

            power.setIsPowerSaveMode(true)
            app.sendBroadcast(Intent(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED))
            advance()
            val powerSaveFrames = frames
            advance(1000)
            assertEquals(powerSaveFrames, frames)
            advance(RedrawLoop.REDRAW_INTERVAL_MS)
            assertEquals(powerSaveFrames + 1, frames)

            power.setIsPowerSaveMode(false)
            app.sendBroadcast(Intent(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED))
            withTimeout(5_000) {
                while (frames <= powerSaveFrames + 2) { advance(); delay(1) }
            }

            power.turnScreenOn(false)
            advance()
            val screenOffFrames = frames
            advance()
            assertEquals(screenOffFrames, frames)

            power.turnScreenOn(true)
            withTimeout(5_000) {
                while (frames <= screenOffFrames + 1) { advance(); delay(1) }
            }
            engine.onVisibilityChanged(false)
            val hiddenFrames = frames
            power.setIsPowerSaveMode(true)
            app.sendBroadcast(Intent(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED))
            advance(RedrawLoop.REDRAW_INTERVAL_MS)
            assertEquals(hiddenFrames, frames)

            // Reaching visibility can publish the static frame before the wake broadcast arrives.
            app.settings.update { it.copy(liveSky = false) }
            advance()
            power.setIsPowerSaveMode(false)
            engine.onVisibilityChanged(true)
            advance()
            assertEquals(hiddenFrames + 1, frames)
            app.sendBroadcast(Intent(Intent.ACTION_SCREEN_ON))
            advance()
            assertEquals(hiddenFrames + 1, frames)

            // The screen-on broadcast can also arrive before Android reports visibility again.
            power.turnScreenOn(false)
            advance()
            power.turnScreenOn(true)
            advance()
            assertEquals(hiddenFrames + 2, frames)
            engine.onVisibilityChanged(true)
            advance()
            assertEquals(hiddenFrames + 2, frames)
        } finally {
            engine.onDestroy()
            service.destroy()
            Settings.Global.putFloat(app.contentResolver, scale, oldScale)
            TestEngine.holder = null
        }
    }

    @Test fun changingWallpaperFlagsDuringABurstPostsACleanFrameAndCancelsVsync() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>() as SkyHoursApp
        app.settings.update {
            AppSettings(scheduleChosen = true, shootingStars = true, skyEvents = false, sunMoon = false, grain = false)
        }
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
        shadowOf(app.getSystemService(PowerManager::class.java)).turnScreenOn(true)

        var frames = 0
        val bitmap = createBitmap(180, 400)
        val canvas = Canvas(bitmap)
        TestEngine.holder = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(SurfaceHolder::class.java)) { _, method, _ ->
            when (method.name) {
                "lockHardwareCanvas" -> canvas
                "unlockCanvasAndPost" -> { frames++; null }
                else -> error("Unexpected call to ${method.name}")
            }
        } as SurfaceHolder
        val service = Robolectric.buildService(SkyWallpaperService::class.java).create()
        val zone = ZoneId.systemDefault()
        val midnight = LocalDate.of(2026, 12, 9).atTime(23, 30).atZone(zone).toInstant()
        service.get().clock = Clock.fixed(midnight, zone)
        val engine = service.get().onCreateEngine()
        val main = shadowOf(Looper.getMainLooper())

        try {
            engine.onCreate(engine.surfaceHolder)
            engine.onSurfaceChanged(engine.surfaceHolder, 0, bitmap.width, bitmap.height)
            engine.onVisibilityChanged(true)
            withTimeout(5_000) {
                while (frames == 0) { main.idleFor(Duration.ofMillis(16)); delay(1) }
            }
            val cleanSky = bitmap.copy(Bitmap.Config.ARGB_8888, false)
            val timer = ShootingStarTimer(app.celestial.live, app.skyEvents.appearance.meteor)
            timer.update(0L, enabled = true, showerSeed = null)
            val waitMs = checkNotNull(timer.nextStart) / 1_000_000L
            main.idleFor(Duration.ofMillis(waitMs + 300L))
            assertFalse("A trail should be on screen", cleanSky.sameAs(bitmap))
            val duringBurst = frames

            engine.onWallpaperFlagsChanged(WallpaperManager.FLAG_LOCK)
            assertEquals(duringBurst + 1, frames)
            assertTrue(cleanSky.sameAs(bitmap))
            engine.onWallpaperFlagsChanged(WallpaperManager.FLAG_LOCK)
            main.idleFor(Duration.ofSeconds(2))
            assertEquals(duringBurst + 1, frames)
        } finally {
            engine.onDestroy()
            service.destroy()
            TestEngine.holder = null
        }
    }

    @Implements(WallpaperService.Engine::class)
    class TestEngine {
        @Implementation
        protected fun isPreview() = true

        @Implementation
        protected fun getSurfaceHolder(): SurfaceHolder = checkNotNull(holder)

        @Implementation
        protected fun notifyColorsChanged() = Unit

        companion object {
            var holder: SurfaceHolder? = null
        }
    }
}
