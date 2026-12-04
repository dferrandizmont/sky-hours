package es.skyhours.app.wallpaper

/**
 * The "when do I draw" half of the wallpaper engine, free of Android so it can be tested on the JVM.
 *
 * Rules (SPEC battery rules): draw only while [visible] and the surface exists; an automatic
 * schedule redraws every [intervalMs]; Fixed mode never schedules anything. A draw that fails
 * (the canvas could not be locked, the surface is being torn down) is retried a few times a few
 * seconds later instead of leaving the clock stopped, and then the normal rhythm resumes.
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
) {
    var visible = false
    var surfaceReady = false

    /** False in Fixed mode: no periodic redraw. */
    var automatic = true

    /** The settings have arrived (nothing to draw before). */
    var configured = false

    private var failures = 0
    private val tick = Runnable { redraw() }

    /** Drops the pending redraw (hidden, surface gone, engine destroyed). */
    fun cancel() = cancelPost(tick)

    fun redraw() {
        cancelPost(tick)
        if (!configured || !visible || !surfaceReady) return
        if (drawFrame()) {
            failures = 0
            onDrawn()
            if (automatic) post(tick, intervalMs)
        } else if (failures < maxRetries) {
            failures++
            post(tick, retryMs)
        } else {
            failures = 0
            if (automatic) post(tick, intervalMs)
        }
    }

    companion object {
        const val REDRAW_INTERVAL_MS = 3 * 60 * 1000L
        const val RETRY_MS = 5_000L
        const val MAX_RETRIES = 5
    }
}

/** Which screens the live (non-preview) engines of this process are serving right now. */
internal object LiveEngines {
    private val flags = java.util.concurrent.ConcurrentHashMap<Any, Int>()

    fun set(engine: Any, wallpaperFlags: Int) {
        flags[engine] = wallpaperFlags
    }

    fun remove(engine: Any) {
        flags.remove(engine)
    }

    /** OR of the FLAG_SYSTEM / FLAG_LOCK bits of every live engine. */
    fun union(): Int = flags.values.fold(0) { acc, f -> acc or f }
}
