package es.skyhours.app.wallpaper

import android.app.WallpaperColors
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Canvas
import android.graphics.Color
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.service.wallpaper.WallpaperService
import android.view.Choreographer
import android.view.SurfaceHolder
import es.skyhours.app.SkyHoursApp
import es.skyhours.app.data.AppSettings
import es.skyhours.app.sky.AnimatorScaleObserver
import es.skyhours.app.sky.MotionFrame
import es.skyhours.app.sky.MotionScene
import es.skyhours.app.sky.ShootingStarConditions
import es.skyhours.app.sky.ShootingStarTimer
import es.skyhours.app.sky.Sky
import es.skyhours.app.sky.SkyMotion
import es.skyhours.app.sky.SkyState
import java.time.Clock
import java.time.ZoneId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * The live wallpaper. Draws while visible with the screen on. The optional animation follows
 * vsync, while the sky itself updates every three minutes in Automatic mode.
 */
class SkyWallpaperService : WallpaperService() {
    internal var clock: Clock = Clock.systemUTC()

    override fun onCreateEngine(): Engine = SkyEngine()

    private inner class SkyEngine : Engine() {
        private val app get() = application as SkyHoursApp
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        private val handler = Handler(Looper.getMainLooper())
        private val power by lazy { getSystemService(PowerManager::class.java) }
        private val animatorScale = AnimatorScaleObserver(this@SkyWallpaperService) { redrawNow() }
        private var autoPlaceJob: Job? = null

        private var storedSettings: AppSettings? = null
        private var settings: AppSettings? = null
        private var width = 0
        private var height = 0
        private var receiverRegistered = false
        private var powerSave = false
        private var lastColors: ColorSelection? = null
        private var publishedColors: ColorSelection? = null
        private var frozenFallback: String? = null
        private var freezeRequested = false
        private var lastFrame: PublishedFrame? = null
        private var resumePending = false
        private var destinationFlags = 0
        private var frameCallback: Choreographer.FrameCallback? = null
        private var liveCallback: Choreographer.FrameCallback? = null
        private var liveFrame: WallpaperFrame.Still? = null
        private val renderContext by lazy { app.renderer.DrawContext() }
        private var usesLiveGradients = false
        private var shootingStarBackground = false
        private var fadeFrom: WallpaperFrame.Source? = null
        private var fadeTo: WallpaperFrame.Still? = null

        private val fade = FadeRunner(
            postFrame = { cb ->
                val f = Choreographer.FrameCallback { nanos -> frameCallback = null; cb(nanos / 1_000_000L) }
                frameCallback = f
                Choreographer.getInstance().postFrameCallback(f)
            },
            cancelFrame = {
                frameCallback?.let { Choreographer.getInstance().removeFrameCallback(it) }
                frameCallback = null
            },
            drawFrame = ::drawFadeFrame,
            onFinished = {
                fadeFrom = null
                fadeTo = null
                loop.redraw()
            },
        )

        private val loop = RedrawLoop(
            post = { r, delay -> handler.postDelayed(r, delay) },
            cancelPost = { handler.removeCallbacks(it) },
            drawFrame = ::drawFrame,
            onDrawn = ::refreshColors,
            nowNanos = { SystemClock.uptimeMillis() * 1_000_000L },
            animation = RedrawLoop.Animation(
                fps = app.celestial.live.fps,
                shootingStars = ShootingStarTimer(app.celestial.live, app.skyEvents.appearance.meteor),
                readScene = ::readScene,
                readShootingStarConditions = ::readShootingStarConditions,
                postFrame = { cb, delay ->
                    val f = Choreographer.FrameCallback { nanos -> liveCallback = null; cb(nanos) }
                    liveCallback = f
                    Choreographer.getInstance().postFrameCallbackDelayed(f, delay)
                },
                cancelFrame = {
                    liveCallback?.let { Choreographer.getInstance().removeFrameCallback(it) }
                    liveCallback = null
                },
            ),
        )

        private val visibleReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (!loop.visible) return
                when (intent.action) {
                    Intent.ACTION_TIMEZONE_CHANGED -> refreshSettings()
                    Intent.ACTION_TIME_CHANGED -> redrawNow()
                    Intent.ACTION_SCREEN_OFF -> {
                        loop.screenOn = false
                        stopDrawing()
                    }
                    Intent.ACTION_SCREEN_ON -> resumeIfShowing(wasShowing = loop.screenOn)
                    PowerManager.ACTION_POWER_SAVE_MODE_CHANGED -> {
                        val saving = power.isPowerSaveMode
                        if (powerSave != saving) {
                            powerSave = saving
                            redrawNow()
                        }
                    }
                }
            }
        }

        /**
         * Listens while hidden too: the display reports it is on well before the system tells the
         * engine it is visible (SCREEN_ON comes in between), and the surface still holds the last frame.
         * It only fires when a display changes, so while the screen is off it costs nothing.
         */
        private val displayListener = object : DisplayManager.DisplayListener {
            override fun onDisplayAdded(displayId: Int) {}
            override fun onDisplayRemoved(displayId: Int) {}
            override fun onDisplayChanged(displayId: Int) {
                if (!loop.visible) jumpToCurrentSkyOnWake()
            }
        }

        override fun onCreate(surfaceHolder: SurfaceHolder) {
            super.onCreate(surfaceHolder)
            if (!isPreview) {
                destinationFlags = wallpaperFlags
                LiveEngines.set(this, destinationFlags)
                getSystemService(DisplayManager::class.java).registerDisplayListener(displayListener, handler)
            }
            scope.launch {
                app.settingsWithCityZone.collect { next ->
                    if (storedSettings == next) return@collect
                    storedSettings = next
                    if (next.systemColorsFollow) {
                        freezeRequested = false
                        frozenFallback = null
                    }
                    if (loop.visible && (!loop.configured || settings != next || isPreview)) refreshSettings()
                }
            }
        }

        private fun refreshSettings() {
            if (!loop.visible) return
            val stored = storedSettings ?: return
            autoPlaceJob?.cancel()
            stopDrawing()
            loop.configured = false
            autoPlaceJob = scope.launch {
                val next = app.autoPlace.resolveAndSave(stored, preview = isPreview)
                settings = next
                loop.automatic = !next.fixed
                loop.configured = true
                if (!next.systemColorsFollow) ensureFrozen(next)
                val resume = resumePending
                resumePending = false
                if (!resume || !startUnlockFade()) loop.redraw()
            }
        }

        override fun onWallpaperFlagsChanged(which: Int) {
            super.onWallpaperFlagsChanged(which)
            if (destinationFlags == which) return
            destinationFlags = which
            if (!isPreview) LiveEngines.set(this, which)
            cancelFade()
            loop.onDestinationChanged()
        }

        override fun onDestroy() {
            loop.visible = false
            stopDrawing()
            lastFrame = null
            unregisterReceiver()
            if (!isPreview) getSystemService(DisplayManager::class.java).unregisterDisplayListener(displayListener)
            LiveEngines.remove(this)
            scope.cancel()
            super.onDestroy()
        }

        override fun onSurfaceCreated(holder: SurfaceHolder) {
            super.onSurfaceCreated(holder)
            loop.surfaceReady = true
        }

        override fun onSurfaceDestroyed(holder: SurfaceHolder) {
            loop.surfaceReady = false
            publishedColors = null
            stopDrawing()
            super.onSurfaceDestroyed(holder)
        }

        override fun onSurfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
            super.onSurfaceChanged(holder, format, width, height)
            this.width = width
            this.height = height
            loop.surfaceReady = true
            redrawNow()
        }

        override fun onSurfaceRedrawNeeded(holder: SurfaceHolder) {
            super.onSurfaceRedrawNeeded(holder)
            redrawNow()
        }

        override fun onVisibilityChanged(visible: Boolean) {
            if (loop.visible == visible) return
            loop.visible = visible
            if (visible) {
                // Before anything else (registering receivers is a slow binder call while waking).
                jumpToCurrentSkyOnWake()
                registerReceiver()
                resumeIfShowing(wasShowing = false)
            } else {
                autoPlaceJob?.cancel()
                resumePending = false
                publishedColors = null
                stopDrawing()
                unregisterReceiver()
            }
        }

        private fun resumeIfShowing(wasShowing: Boolean) {
            loop.screenOn = power.isInteractive
            // Screen-on and visibility can both report the same wake before or after its first frame.
            if (wasShowing || !loop.screenOn) return
            powerSave = power.isPowerSaveMode
            resumePending = true
            refreshSettings()
        }

        private fun useLiveGradients(active: Boolean) {
            if (usesLiveGradients == active) return
            usesLiveGradients = active
            if (active) {
                app.renderer.acquireLiveGradients()
            } else {
                app.renderer.releaseLiveGradients()
            }
        }

        // ---- drawing ---------------------------------------------------------------------------

        private fun currentState(s: AppSettings): SkyState =
            app.stateAt(s, clock.instant(), ZoneId.systemDefault())

        /** A normal frame now (any fade in progress is dropped). */
        private fun redrawNow() {
            cancelFade()
            if (loop.canDraw) loop.redraw() else stopDrawing()
        }

        private fun motionFor(settings: AppSettings, state: SkyState): SkyMotion =
            SkyMotion.resolve(settings, state, app.renderer, loop.canDraw, powerSave, animatorScale.enabled)

        private fun readScene(): MotionScene {
            val s = checkNotNull(settings)
            val state = currentState(s)
            liveFrame = WallpaperFrame.Still(state, s.renderOptions())
            val motion = motionFor(s, state)
            shootingStarBackground = motion.shootingStars
            return MotionScene(motion, state.showerSeed.takeIf { s.skyEvents })
        }

        private fun readShootingStarConditions(): ShootingStarConditions {
            val s = checkNotNull(settings)
            if (!s.stars || !s.shootingStars || s.fixed || powerSave || !animatorScale.enabled) return ShootingStarConditions(false)
            return app.shootingStarConditions(s, clock.instant(), ZoneId.systemDefault())
        }

        /** One frame. False when the canvas could not be locked or posted: the loop retries. */
        private fun drawFrame(motion: MotionFrame, refreshSky: Boolean): Boolean {
            if (width == 0 || height == 0) return false
            useLiveGradients(motion.usesGradientCache || shootingStarBackground)
            return publish(checkNotNull(liveFrame).copy(motion = motion), updateColors = refreshSky,
                cacheGradient = shootingStarBackground)
        }

        private fun publish(frame: WallpaperFrame, updateColors: Boolean = true, cacheGradient: Boolean = false): Boolean {
            val posted = drawAndPostCanvas(surfaceHolder) {
                frame.draw(app.renderer, it, width.toFloat(), height.toFloat(), renderContext, cacheGradient)
            }
            if (posted) {
                val time = SystemClock.elapsedRealtime()
                lastFrame = PublishedFrame(frame, time)
                if (!isPreview) LiveEngines.publish(this, frame, time)
                if (updateColors) publishedColors = settings?.let { colorSelection(it, launcherColorSky(frame)) }
            }
            return posted
        }

        // ---- unlock fade ------------------------------------------------------------------------

        /**
         * The screen is on again after a long time, with the surface still holding the old frame. If
         * the sky changed so much that no fade will be shown (see [UnlockFade.jumpsOnWake]), the
         * current one goes onto the surface right now, before the settings are resolved, so the old
         * sky is never seen. Anything else (a fade, the same sky, settings in flux) is left to the
         * normal path, which redraws afterwards in any case.
         */
        private fun jumpToCurrentSkyOnWake() {
            if (!loop.surfaceReady || width == 0 || height == 0 || !power.isInteractive) return
            val s = settings ?: return
            if (storedSettings != s) return
            val previous = lastFrame ?: return
            val age = SystemClock.elapsedRealtime() - previous.drawnAt
            if (age <= UnlockFade.MIN_AGE_MS) return
            val state = currentState(s)
            val current = WallpaperFrame.Still(state, s.renderOptions())
            val fadeAllowed = SkyMotion.resolve(s, state, app.renderer, true, power.isPowerSaveMode, animatorScale.enabled).unlockFade
            if (UnlockFade.jumpsOnWake(fadeAllowed, age, previous.frame.withoutShootingStars(), current)) {
                publish(current, updateColors = false)
            }
        }

        /**
         * Back on screen after more than a minute: the last sky melts into the current one for about
         * a second (a frame per vsync, only while visible). False when there is nothing to fade
         * (switch off, system animations off, sky unchanged...): the normal frame is drawn instead.
         */
        private fun startUnlockFade(): Boolean {
            val s = settings ?: return false
            if (!loop.configured || !loop.surfaceReady || !loop.screenOn || width == 0 || height == 0) return false
            val previous = lastFrame ?: return false
            val state = currentState(s)
            val layers = motionFor(s, state)
            val current = WallpaperFrame.Still(state, s.renderOptions(), MotionFrame(
                animT = loop.pulseTime.takeIf { layers.pulses },
                cloudT = loop.cloudTime.takeIf { layers.clouds },
            ))
            val now = SystemClock.elapsedRealtime()
            val age = now - previous.drawnAt
            if (!isPreview && LiveEngines.recentMatching(this, current, now)) return false
            val cleanPrevious = previous.frame.withoutShootingStars()
            if (!UnlockFade.worthFading(layers.unlockFade, age, cleanPrevious, current)) return false
            val source = cleanPrevious.flatten()
            lastFrame = previous.copy(frame = source)
            fadeFrom = source
            fadeTo = current
            useLiveGradients((source as? WallpaperFrame.Still)?.motion?.usesGradientCache == true || current.motion.usesGradientCache)
            val minFrameMs = if (layers.pulses) (1_000L + app.celestial.live.fps - 1) / app.celestial.live.fps
                else UnlockFade.MIN_FRAME_MS
            fade.start(System.nanoTime() / 1_000_000L, frameIntervalMs = minFrameMs)
            return true
        }

        private fun drawFadeFrame(progress: Float): Boolean {
            val from = fadeFrom ?: return false
            val to = fadeTo ?: return false
            val posted = publish(WallpaperFrame.blend(from, to, progress))
            if (posted) refreshColors()
            return posted
        }

        private fun cancelFade() {
            fade.cancel()
            fadeFrom = null
            fadeTo = null
        }

        private fun stopDrawing() {
            cancelFade()
            loop.cancel()
            useLiveGradients(false)
            renderContext.clear()
        }

        // ---- system colours --------------------------------------------------------------------

        private fun colorsSky(s: AppSettings, visibleSky: Sky): Sky {
            if (s.systemColorsFollow) return visibleSky
            s.frozenColorsSkyId?.let { app.palette[it] }?.let { return it }
            return frozenFallback?.let { app.palette[it] } ?: visibleSky
        }

        /**
         * "Colours stay put" freezes on the sky the wallpaper is on when it is really in use, not
         * on the one of the moment the switch was flipped, and a preview never saves anything.
         */
        private fun ensureFrozen(s: AppSettings) {
            if (s.frozenColorsSkyId != null) return
            val id = frozenFallback ?: (publishedColors?.sky ?: launcherColorSky(currentState(s))).id
            frozenFallback = id
            if (isPreview || freezeRequested) return
            freezeRequested = true
            scope.launch {
                app.settings.updateOrNull {
                    if (!it.systemColorsFollow && it.frozenColorsSkyId == null) it.copy(frozenColorsSkyId = id) else it
                }
                freezeRequested = false
            }
        }

        private fun colorSelection(s: AppSettings, visibleSky: Sky): ColorSelection =
            ColorSelection(colorsSky(s, visibleSky), visibleSky.darkText)

        /** Tells Android when the palette or the launcher text hint changes. */
        private fun refreshColors() {
            val selection = publishedColors ?: return
            if (lastColors != selection) {
                lastColors = selection
                notifyColorsChanged()
            }
        }

        override fun onComputeColors(): WallpaperColors? {
            val selection = publishedColors?.takeIf { loop.visible && loop.surfaceReady } ?: run {
                val s = (if (isPreview && loop.visible && loop.configured) settings else storedSettings) ?: return null
                colorSelection(s, launcherColorSky(currentState(s)))
            }
            lastColors = selection
            val c = selection.sky.colors
            val hints = if (selection.darkText) WallpaperColors.HINT_SUPPORTS_DARK_TEXT else 0
            return WallpaperColors(Color.valueOf(c[1]), Color.valueOf(c[0]), Color.valueOf(c[3]), hints)
        }

        // ---- visible system broadcasts ---------------------------------------------------------

        private fun registerReceiver() {
            if (receiverRegistered) return
            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_TIME_CHANGED)
                addAction(Intent.ACTION_TIMEZONE_CHANGED)
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
            }
            this@SkyWallpaperService.registerReceiver(visibleReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
            animatorScale.register()
            receiverRegistered = true
        }

        private fun unregisterReceiver() {
            if (!receiverRegistered) return
            animatorScale.unregister()
            runCatching { this@SkyWallpaperService.unregisterReceiver(visibleReceiver) }
            receiverRegistered = false
        }
    }
}

private data class PublishedFrame(val frame: WallpaperFrame, val drawnAt: Long)
private data class ColorSelection(val sky: Sky, val darkText: Boolean)

/** Once acquired, the canvas must be released even when drawing throws an Error. */
internal fun drawAndPostCanvas(holder: SurfaceHolder, draw: (Canvas) -> Unit): Boolean {
    val canvas = try {
        holder.lockHardwareCanvas()
    } catch (_: Exception) {
        null
    } ?: try {
        holder.lockCanvas()
    } catch (_: Exception) {
        null
    } ?: return false
    var drawFailure: Throwable? = null
    var posted = true
    try {
        draw(canvas)
    } catch (failure: Throwable) {
        drawFailure = failure
        if (failure !is Exception) throw failure
    } finally {
        try {
            holder.unlockCanvasAndPost(canvas)
        } catch (failure: Throwable) {
            posted = false
            val original = drawFailure
            if (original != null && original !is Exception) {
                if (original !== failure) original.addSuppressed(failure)
            } else if (failure !is Exception) {
                throw failure
            }
        }
    }
    return drawFailure == null && posted
}
