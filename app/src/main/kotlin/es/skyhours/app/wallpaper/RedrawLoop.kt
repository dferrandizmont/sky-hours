package es.skyhours.app.wallpaper

import es.skyhours.app.sky.LiveSkyClock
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
    private val drawFrame: () -> Boolean,
    private val onDrawn: () -> Unit = {},
    private val intervalMs: Long = REDRAW_INTERVAL_MS,
    private val retryMs: Long = RETRY_MS,
    private val maxRetries: Int = MAX_RETRIES,
    private val animation: Animation? = null,
) {
    class Animation(
        val fps: Int,
        val postFrame: ((Long) -> Unit) -> Unit,
        val cancelFrame: () -> Unit,
        val drawFrame: (seconds: Double, refreshSky: Boolean) -> Boolean,
    )

    var visible = false
    var surfaceReady = false
    var screenOn = true
    var powerSave = false
    var liveSky = false

    /** False in Fixed mode: no periodic redraw. */
    var automatic = true

    /** The settings have arrived (nothing to draw before). */
    var configured = false

    private var failures = 0
    private val tick = Runnable { redraw() }
    private val clock = animation?.let { LiveSkyClock(it.fps) }
    private var refreshAt = Long.MIN_VALUE
    private var retryAt = Long.MIN_VALUE
    private val onFrame: (Long) -> Unit = ::animate

    val animated: Boolean get() = animation != null && automatic && liveSky && !powerSave
    val animationTime: Double? get() = clock?.seconds?.takeIf { animated }
    val canDraw get() = configured && visible && surfaceReady && screenOn

    /** Drops the pending redraw (hidden, surface gone, engine destroyed). */
    fun cancel() {
        cancelPost(tick)
        animation?.cancelFrame?.invoke()
        clock?.pause()
    }

    fun redraw() {
        cancelPost(tick)
        animation?.cancelFrame?.invoke()
        if (!canDraw) {
            clock?.pause()
            return
        }
        if (animated && animation != null) {
            refreshAt = Long.MIN_VALUE
            retryAt = Long.MIN_VALUE
            animation.postFrame(onFrame)
            return
        }
        clock?.pause()
        if (drawFrame()) {
            failures = 0
            onDrawn()
            if (automatic) post(tick, intervalMs)
        } else if (failures < maxRetries) {
            failures++
            post(tick, retryMs)
        } else if (automatic) {
            failures = 0
            post(tick, intervalMs)
        } else {
            post(tick, FIXED_RECOVERY_MS)
        }
    }

    private fun animate(nanos: Long) {
        if (!canDraw || !animated || clock == null || animation == null) return
        if (nanos >= retryAt && clock.advance(nanos)) {
            val refresh = nanos >= refreshAt
            if (animation.drawFrame(clock.seconds, refresh)) {
                if (refresh) {
                    refreshAt = nanos + intervalMs * 1_000_000L
                    onDrawn()
                }
            } else {
                retryAt = nanos + retryMs * 1_000_000L
            }
        }
        animation.postFrame(onFrame)
    }

    companion object {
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
            val other = previous.destination
            // Separate lock and home engines have their own animation clocks.
            val comparable = if (other.animT != null && frame.animT != null) frame.copy(animT = other.animT) else frame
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
