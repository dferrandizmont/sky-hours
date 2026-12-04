package es.skyhours.app.wallpaper

import android.app.WallpaperColors
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.animation.ValueAnimator
import android.content.IntentFilter
import android.graphics.Canvas
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.service.wallpaper.WallpaperService
import android.view.Choreographer
import android.view.SurfaceHolder
import es.skyhours.app.SkyHoursApp
import es.skyhours.app.data.AppSettings
import es.skyhours.app.sky.Sky
import es.skyhours.app.sky.SkySchedule
import es.skyhours.app.sky.SkyState
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * The live wallpaper. Battery rules (SPEC): draws only while visible, at most every 3 minutes,
 * not at all in Fixed mode, nothing with the screen off, no wake locks, no alarms, no services.
 */
class SkyWallpaperService : WallpaperService() {
    override fun onCreateEngine(): Engine = SkyEngine()

    private inner class SkyEngine : Engine() {
        private val app get() = application as SkyHoursApp
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        private val handler = Handler(Looper.getMainLooper())
        private var autoPlaceJob: Job? = null

        private var storedSettings: AppSettings? = null
        private var settings: AppSettings? = null
        private var width = 0
        private var height = 0
        private var receiverRegistered = false
        private var lastColors: ColorSelection? = null
        private var publishedColors: ColorSelection? = null
        private var frozenFallback: String? = null
        private var freezeRequested = false
        private var lastFrame: PublishedFrame? = null
        private var resumePending = false
        private var frameCallback: Choreographer.FrameCallback? = null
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
                loop.redraw() // the normal frame, and the 3-minute rhythm again
            },
        )

        private val loop = RedrawLoop(
            post = { r, delay -> handler.postDelayed(r, delay) },
            cancelPost = { handler.removeCallbacks(it) },
            drawFrame = ::drawFrame,
            onDrawn = ::refreshColors,
        )

        private val timeReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (intent.action == Intent.ACTION_TIMEZONE_CHANGED) refreshSettings()
                else redrawNow()
            }
        }

        override fun onCreate(surfaceHolder: SurfaceHolder) {
            super.onCreate(surfaceHolder)
            if (!isPreview) LiveEngines.set(this, wallpaperFlags)
            scope.launch {
                app.settings.flow.collect { next ->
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
            cancelFade()
            loop.cancel()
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
            if (!isPreview) LiveEngines.set(this, wallpaperFlags)
        }

        override fun onDestroy() {
            cancelFade()
            lastFrame = null
            loop.cancel()
            unregisterReceiver()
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
            cancelFade()
            loop.cancel()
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
            loop.visible = visible
            if (visible) {
                registerReceiver()
                resumePending = true
                refreshSettings()
            } else {
                autoPlaceJob?.cancel()
                resumePending = false
                publishedColors = null
                cancelFade()
                loop.cancel()
                unregisterReceiver()
            }
        }

        // ---- drawing ---------------------------------------------------------------------------

        private fun currentState(s: AppSettings): SkyState =
            SkySchedule.resolveAt(app.palette, app.celestial, s.toConfig(), Instant.now(), ZoneId.systemDefault())

        /** A normal frame now (any fade in progress is dropped). */
        private fun redrawNow() {
            cancelFade()
            loop.redraw()
        }

        /** One frame. False when the canvas could not be locked or posted: the loop retries. */
        private fun drawFrame(): Boolean {
            val s = settings ?: return false
            if (width == 0 || height == 0) return false
            return publish(WallpaperFrame.Still(currentState(s), s.renderOptions()))
        }

        private fun publish(frame: WallpaperFrame): Boolean {
            val posted = drawAndPostCanvas(surfaceHolder) {
                frame.draw(app.renderer, it, width.toFloat(), height.toFloat())
            }
            if (posted) {
                val time = SystemClock.elapsedRealtime()
                lastFrame = PublishedFrame(frame, time)
                if (!isPreview) LiveEngines.publish(this, frame, time)
                publishedColors = settings?.let { colorSelection(it, launcherColorSky(frame)) }
            }
            return posted
        }

        // ---- unlock fade ------------------------------------------------------------------------

        /**
         * Back on screen after more than a minute: the last sky melts into the current one for about
         * a second (a frame per vsync, only while visible). False when there is nothing to fade
         * (switch off, system animations off, sky unchanged...): the normal frame is drawn instead.
         */
        private fun startUnlockFade(): Boolean {
            val s = settings ?: return false
            if (!loop.configured || !loop.surfaceReady || width == 0 || height == 0) return false
            val previous = lastFrame ?: return false
            val current = WallpaperFrame.Still(currentState(s), s.renderOptions())
            val now = SystemClock.elapsedRealtime()
            val age = now - previous.drawnAt
            if (!isPreview && LiveEngines.recentMatching(this, current, now)) return false
            if (!UnlockFade.worthFading(s.unlockFade, ValueAnimator.areAnimatorsEnabled(), age, previous.frame, current)) return false
            val source = previous.frame.flatten()
            if (source !== previous.frame) lastFrame = previous.copy(frame = source)
            fadeFrom = source
            fadeTo = current
            fade.start(System.nanoTime() / 1_000_000L)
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

        // ---- time changes ----------------------------------------------------------------------

        private fun registerReceiver() {
            if (receiverRegistered) return
            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_TIME_CHANGED)
                addAction(Intent.ACTION_TIMEZONE_CHANGED)
            }
            this@SkyWallpaperService.registerReceiver(timeReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
            receiverRegistered = true
        }

        private fun unregisterReceiver() {
            if (!receiverRegistered) return
            runCatching { this@SkyWallpaperService.unregisterReceiver(timeReceiver) }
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
