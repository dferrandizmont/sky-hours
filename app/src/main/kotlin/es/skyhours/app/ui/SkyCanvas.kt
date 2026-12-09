package es.skyhours.app.ui

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.PowerManager
import android.os.SystemClock
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import es.skyhours.app.SkyHoursApp
import es.skyhours.app.data.AppSettings
import es.skyhours.app.sky.AnimatorScaleObserver
import es.skyhours.app.sky.MotionFrame
import es.skyhours.app.sky.MotionScene
import es.skyhours.app.sky.RenderOptions
import es.skyhours.app.sky.ShootingStarConditions
import es.skyhours.app.sky.ShootingStarFrame
import es.skyhours.app.sky.ShootingStarTimer
import es.skyhours.app.sky.SkyMotion
import es.skyhours.app.sky.SkyState
import es.skyhours.app.wallpaper.RedrawLoop
import java.time.Clock
import java.time.ZonedDateTime
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** The same [es.skyhours.app.sky.SkyRenderer] the wallpaper uses, inside Compose. */
@Composable
internal fun SkyCanvas(
    state: SkyState,
    options: RenderOptions,
    modifier: Modifier = Modifier,
    motionSettings: AppSettings? = null,
    motionVisible: Boolean = true,
    allowShootingStars: Boolean = true,
    shootingStarTimer: ShootingStarTimer? = null,
) {
    val app = LocalContext.current.applicationContext as SkyHoursApp
    val latestState = rememberUpdatedState(state)
    val renderContext = if (motionSettings != null) remember(app) { app.renderer.DrawContext() } else null
    val animation = motionSettings?.let {
        val timer = shootingStarTimer ?: remember(app) {
            ShootingStarTimer(app.celestial.live, app.skyEvents.appearance.meteor)
        }
        rememberSkyAnimation(app, latestState, modifier, it, motionVisible, allowShootingStars, timer)
    }
    val animatedFrame = animation?.second
    Canvas(animation?.first ?: modifier) {
        val frame = animatedFrame?.value
        val sky = frame?.state ?: latestState.value
        drawIntoCanvas {
            if (renderContext == null) {
                app.renderer.draw(it.nativeCanvas, size.width, size.height, sky, options)
            } else {
                renderContext.draw(it.nativeCanvas, size.width, size.height, sky, options,
                    animT = frame?.motion?.animT,
                    shootingStars = frame?.motion?.shootingStars ?: ShootingStarFrame.EMPTY,
                    cloudT = frame?.motion?.cloudT,
                    cacheGradient = frame?.shootingStarBackground == true,
                )
            }
        }
    }
}

private data class PreviewFrame(val state: SkyState?, val motion: MotionFrame, val shootingStarBackground: Boolean)

@Composable
private fun rememberSkyAnimation(
    app: SkyHoursApp,
    latestState: State<SkyState>,
    modifier: Modifier,
    settings: AppSettings,
    motionVisible: Boolean,
    allowShootingStars: Boolean,
    timer: ShootingStarTimer,
): Pair<Modifier, State<PreviewFrame?>> {
    var inViewport by remember { mutableStateOf(false) }
    val frame = remember { mutableStateOf<PreviewFrame?>(null) }
    val latestSettings by rememberUpdatedState(settings)
    val latestAllowShootingStars by rememberUpdatedState(allowShootingStars)
    val owner = LocalLifecycleOwner.current
    val showing = inViewport && motionVisible && !settings.fixed &&
        (settings.liveSky || (settings.stars && settings.shootingStars))
    LaunchedEffect(owner, app, showing, timer) {
        if (!showing) return@LaunchedEffect
        owner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            val power = app.getSystemService(PowerManager::class.java)
            var saving by mutableStateOf(power.isPowerSaveMode)
            var screenOn by mutableStateOf(power.isInteractive)
            var animationsEnabled by mutableStateOf(true)
            val scale = AnimatorScaleObserver(app) { animationsEnabled = it }
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) {
                    saving = power.isPowerSaveMode
                    screenOn = power.isInteractive
                }
            }
            val filter = IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED).apply {
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_SCREEN_ON)
            }
            app.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
            scale.register()
            animationsEnabled = scale.enabled

            fun readScene(): MotionScene {
                val s = latestSettings
                val sky = latestState.value
                val layers = SkyMotion.resolve(s, sky, app.renderer, screenOn, saving, animationsEnabled, latestAllowShootingStars)
                return MotionScene(layers, sky.showerSeed.takeIf { layers.shootingStars && s.skyEvents })
            }

            var wakeJob: Job? = null
            var frameJob: Job? = null
            var usingLiveGradients = false
            var shootingStarBackground = false
            fun useLiveGradients(active: Boolean) {
                if (active == usingLiveGradients) return
                usingLiveGradients = active
                if (active) app.renderer.acquireLiveGradients() else app.renderer.releaseLiveGradients()
            }

            val loop = RedrawLoop(
                post = { action, wait ->
                    wakeJob = launch {
                        delay(wait)
                        wakeJob = null
                        action.run()
                    }
                },
                cancelPost = { wakeJob?.cancel(); wakeJob = null },
                nowNanos = { SystemClock.uptimeMillis() * 1_000_000L },
                drawFrame = { motion, _ ->
                    useLiveGradients(motion.usesGradientCache || shootingStarBackground)
                    val moving = motion.usesGradientCache || motion.shootingStars.isNotEmpty()
                    frame.value = if (moving || shootingStarBackground) {
                        PreviewFrame(latestState.value.takeIf { moving }, motion, shootingStarBackground)
                    } else {
                        null
                    }
                    true
                },
                animation = RedrawLoop.Animation(
                    fps = app.celestial.live.fps,
                    shootingStars = timer,
                    readScene = { readScene().also { shootingStarBackground = it.layers.shootingStars } },
                    readShootingStarConditions = {
                        val sky = latestState.value
                        val s = latestSettings
                        val eligible = screenOn && !saving && animationsEnabled && !s.fixed &&
                            s.stars && s.shootingStars && latestAllowShootingStars && sky.isShootingStarNight
                        ShootingStarConditions(eligible, sky.showerSeed.takeIf { eligible && s.skyEvents })
                    },
                    postFrame = { callback, wait ->
                        frameJob = launch {
                            if (wait > 0) delay(wait)
                            withFrameNanos {
                                frameJob = null
                                callback(it)
                            }
                        }
                    },
                    cancelFrame = { frameJob?.cancel(); frameJob = null },
                ),
            ).apply {
                visible = true
                surfaceReady = true
                configured = true
            }
            try {
                snapshotFlow { screenOn to readScene() }.collect { (interactive, _) ->
                    loop.screenOn = interactive
                    loop.automatic = !latestSettings.fixed
                    if (interactive) loop.redraw() else {
                        loop.cancel()
                        frame.value = null
                        useLiveGradients(false)
                    }
                }
            } finally {
                loop.cancel()
                frame.value = null
                useLiveGradients(false)
                scale.unregister()
                app.unregisterReceiver(receiver)
            }
        }
    }
    return modifier.onGloballyPositioned { inViewport = !it.boundsInWindow().isEmpty } to frame
}

internal val LocalSkyClock = staticCompositionLocalOf<Clock?> { null }

/**
 * The wall clock with its time zone, alive only while the screen is STARTED (nothing wakes up in the
 * background). It refreshes on every minute change, when the screen comes back, and when the
 * system changes the time or the time zone.
 */
@Composable
fun rememberNow(): State<ZonedDateTime> {
    val clock = LocalSkyClock.current
    val now = remember(clock) { mutableStateOf(ZonedDateTime.now(clock ?: Clock.systemDefaultZone())) }
    val owner = LocalLifecycleOwner.current
    val context = LocalContext.current
    LaunchedEffect(owner, clock) {
        owner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            val changes = Channel<Unit>(Channel.CONFLATED)
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) {
                    changes.trySend(Unit)
                }
            }
            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_TIME_CHANGED)
                addAction(Intent.ACTION_TIMEZONE_CHANGED)
            }
            context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
            try {
                while (true) {
                    val t = ZonedDateTime.now(clock ?: Clock.systemDefaultZone())
                    now.value = t
                    withTimeoutOrNull((60 - t.second) * 1000L - t.nano / 1_000_000L + 50L) { changes.receive() }
                }
            } finally {
                context.unregisterReceiver(receiver)
            }
        }
    }
    return now
}
