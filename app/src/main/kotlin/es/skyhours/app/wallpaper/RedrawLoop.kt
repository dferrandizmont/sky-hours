package es.skyhours.app.wallpaper

import es.skyhours.app.sky.LiveSkyClock
import es.skyhours.app.sky.MotionFrame
import es.skyhours.app.sky.MotionScene
import es.skyhours.app.sky.ShootingStarConditions
import es.skyhours.app.sky.ShootingStarFrame
import es.skyhours.app.sky.ShootingStarTimer
import es.skyhours.app.sky.SkyMotion
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The "when do I draw" half of the wallpaper engine, free of Android so it can be tested on the JVM.
 *
 * Rules (SPEC battery rules): draw only while [visible] and the surface exists; an automatic
 * schedule redraws every [intervalMs]; Fixed mode schedules only retries after a draw failure.
 */
internal class RedrawLoop(
    private val post: (Runnable, Long) -> Unit,
    private val cancelPost: (Runnable) -> Unit,
    /** Draws one frame. Returns false when the frame could not be drawn (transient failure). */
    private val drawFrame: (MotionFrame, refreshSky: Boolean) -> Boolean,
    private val onDrawn: () -> Unit = {},
    private val intervalMs: Long = REDRAW_INTERVAL_MS,
    private val retryMs: Long = RETRY_MS,
    private val maxRetries: Int = MAX_RETRIES,
    private val animation: Animation? = null,
    private val nowNanos: () -> Long = System::nanoTime,
) {
    class Animation(
        val fps: Int,
        val shootingStars: ShootingStarTimer,
        val readScene: () -> MotionScene,
        val readShootingStarConditions: () -> ShootingStarConditions,
        val postFrame: ((Long) -> Unit, delayMs: Long) -> Unit,
        val cancelFrame: () -> Unit,
    )

    var visible = false
    var surfaceReady = false
    var screenOn = true

    /** False in Fixed mode: no periodic redraw. */
    var automatic = true

    /** The settings have arrived (nothing to draw before). */
    var configured = false

    private var failures = 0
    private val tick = Runnable { advance() }
    private val onFrame: (Long) -> Unit = { advance(it) }
    private val cadence = LiveSkyClock()
    private val pulses = LiveSkyClock()
    private val clouds = LiveSkyClock()
    private val timer get() = animation?.shootingStars
    private val liveFps = animation?.fps?.coerceAtMost(24) ?: 24
    private var layers = SkyMotion()
    private var refreshAt: Long? = null
    private var updateColors = true
    private var drewBurst = false

    val canDraw get() = configured && visible && surfaceReady && screenOn
    val pulseTime get() = pulses.seconds
    val cloudTime get() = clouds.seconds

    /** Drops the pending redraw (hidden, surface gone, engine destroyed). */
    fun cancel() {
        clearCallbacks()
        timer?.pause(nowNanos())
        cadence.pause()
        pulses.pause()
        clouds.pause()
        drewBurst = false
    }

    fun redraw() {
        if (!canDraw) {
            cancel()
            return
        }
        clearCallbacks()
        refreshAt = null
        advance()
    }

    fun onDestinationChanged() {
        cancel()
        if (canDraw) redraw()
    }

    private fun clearCallbacks() {
        cancelPost(tick)
        animation?.cancelFrame?.invoke()
    }

    private fun advance(frameNanos: Long? = null) {
        if (!canDraw) return
        val now = nowNanos()
        val refresh = refreshAt?.let { now >= it } ?: true
        val meteorDue = timer?.nextStart?.let { now >= it } == true
        if (refresh) {
            val scene = animation?.readScene()
            layers = scene?.layers ?: SkyMotion()
            timer?.update(now, layers.shootingStars, scene?.showerSeed)
            if (!layers.pulses) pulses.pause()
            if (!layers.clouds) clouds.pause()
            if (!layers.shootingStars) drewBurst = false
            refreshAt = now + intervalMs * NANOS_PER_MS
            updateColors = true
        } else if (meteorDue) {
            val conditions = animation?.readShootingStarConditions?.invoke()
            timer?.update(now, conditions?.eligible == true, conditions?.showerSeed)
        }
        timer?.startIfDue(now)
        val burst = timer?.isBurstActive(now) == true
        val fps = when {
            burst || layers.pulses -> liveFps
            layers.clouds -> CLOUD_FPS
            else -> 0
        }
        // The frame that erases the last trail shares the burst's cadence.
        val frameFps = if (drewBurst) liveFps else fps
        if (meteorDue && !refresh && frameNanos == null && frameFps == 0) {
            scheduleWake()
            return
        }
        if (frameFps > 0) {
            if (frameNanos == null || !cadence.advance(frameNanos, frameFps)) {
                animation?.postFrame?.invoke(onFrame, 0L)
                return
            }
            if (layers.pulses) pulses.advance(frameNanos, liveFps)
            if (layers.clouds) clouds.advance(frameNanos, CLOUD_FPS)
        }
        val motion = MotionFrame(
            animT = pulseTime.takeIf { layers.pulses },
            cloudT = cloudTime.takeIf { layers.clouds },
            shootingStars = timer?.frame(now) ?: ShootingStarFrame.EMPTY,
        )
        if (!drawFrame(motion, updateColors)) {
            retry()
            return
        }
        drewBurst = burst
        failures = 0
        if (updateColors) onDrawn()
        updateColors = false
        if (fps > 0) {
            animation?.postFrame?.invoke(onFrame, if (fps == CLOUD_FPS) 1_000L / CLOUD_FPS else 0L)
            return
        }
        cadence.pause()
        scheduleWake()
    }

    private fun scheduleWake() {
        if (automatic) {
            val wakeAt = minOf(checkNotNull(refreshAt), timer?.nextStart ?: Long.MAX_VALUE)
            val delayMs = (wakeAt - nowNanos() + NANOS_PER_MS - 1) / NANOS_PER_MS
            post(tick, delayMs.coerceAtLeast(0L))
        }
    }

    private fun retry() {
        if (updateColors) refreshAt = null
        if (failures < maxRetries) {
            failures++
            post(tick, retryMs)
        } else if (automatic) {
            failures = 0
            refreshAt = null
            post(tick, intervalMs)
        } else {
            post(tick, FIXED_RECOVERY_MS)
        }
    }

    companion object {
        private const val NANOS_PER_MS = 1_000_000L
        private const val CLOUD_FPS = 4
        const val REDRAW_INTERVAL_MS = 3 * 60 * 1000L
        const val RETRY_MS = 5_000L
        const val MAX_RETRIES = 5
        const val FIXED_RECOVERY_MS = 60_000L
    }
}

/** Which screens the live (non-preview) engines of this process are serving right now. */
internal object LiveEngines {
    private data class Frame(val destination: WallpaperFrame.Still, val drawnAt: Long)

    private val flags = mutableMapOf<Any, Int>()
    private val frames = mutableMapOf<Any, Frame>()
    private val applied = MutableStateFlow(0)
    val changes = applied.asStateFlow()

    @Synchronized
    fun publish(engine: Any, frame: WallpaperFrame, time: Long) {
        val destination = when (frame) {
            is WallpaperFrame.Still -> frame
            is WallpaperFrame.Blend -> frame.to
        }
        frames[engine] = Frame(destination, time)
    }

    @Synchronized
    fun recentMatching(engine: Any, frame: WallpaperFrame.Still, time: Long): Boolean =
        frames.any { (source, previous) ->
            val other = previous.destination.withoutShootingStars()
            // Separate lock and home engines have their own animation clocks.
            val comparable = frame.copy(motion = frame.motion.copy(
                animT = if (frame.motion.animT != null) other.motion.animT ?: frame.motion.animT else null,
                cloudT = if (frame.motion.cloudT != null) other.motion.cloudT ?: frame.motion.cloudT else null,
            ))
            source !== engine && time - previous.drawnAt in 0 until UnlockFade.MIN_AGE_MS &&
                UnlockFade.sameImage(other, comparable)
        }

    @Synchronized
    fun set(engine: Any, wallpaperFlags: Int) {
        flags[engine] = wallpaperFlags
        applied.value = flags.values.fold(0) { acc, f -> acc or f }
    }

    @Synchronized
    fun remove(engine: Any) {
        frames.remove(engine)
        flags.remove(engine)
        applied.value = flags.values.fold(0) { acc, f -> acc or f }
    }

    /** OR of the FLAG_SYSTEM / FLAG_LOCK bits of every live engine. */
    fun union(): Int = changes.value
}
