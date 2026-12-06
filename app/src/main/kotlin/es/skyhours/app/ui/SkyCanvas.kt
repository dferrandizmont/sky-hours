package es.skyhours.app.ui

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.PowerManager
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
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
import es.skyhours.app.sky.LiveSkyClock
import es.skyhours.app.sky.RenderOptions
import es.skyhours.app.sky.SkyState
import java.time.Clock
import java.time.ZonedDateTime
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withTimeoutOrNull

/** The same [es.skyhours.app.sky.SkyRenderer] the wallpaper uses, inside Compose. */
@Composable
fun SkyCanvas(state: SkyState, options: RenderOptions, modifier: Modifier = Modifier, liveSky: Boolean = false) {
    val app = LocalContext.current.applicationContext as SkyHoursApp
    val latestState = rememberUpdatedState(state)
    val animation = if (liveSky) rememberSkyAnimation(app, latestState, modifier) else null
    val animatedFrame = animation?.second
    Canvas(animation?.first ?: modifier) {
        val frame = animatedFrame?.value
        val sky = frame?.state ?: latestState.value
        drawIntoCanvas { app.renderer.draw(it.nativeCanvas, size.width, size.height, sky, options, frame?.seconds) }
    }
}

private data class PreviewFrame(val state: SkyState, val seconds: Double)

@Composable
private fun rememberSkyAnimation(
    app: SkyHoursApp, latestState: State<SkyState>, modifier: Modifier,
): Pair<Modifier, State<PreviewFrame?>> {
    var inViewport by remember { mutableStateOf(false) }
    val frame = remember { mutableStateOf<PreviewFrame?>(null) }
    val clock = remember(app) { LiveSkyClock(app.celestial.live.fps) }
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(owner, app, inViewport) {
        if (!inViewport) return@LaunchedEffect
        owner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            val power = app.getSystemService(PowerManager::class.java)
            val changes = Channel<Boolean>(Channel.CONFLATED)
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) {
                    changes.trySend(power.isPowerSaveMode)
                }
            }
            app.registerReceiver(receiver, IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED), Context.RECEIVER_NOT_EXPORTED)
            try {
                changes.trySend(power.isPowerSaveMode)
                changes.receiveAsFlow().distinctUntilChanged().collectLatest { saving ->
                    if (saving) return@collectLatest
                    app.renderer.acquireLiveGradients()
                    try {
                        while (isActive) {
                            withFrameNanos { nanos ->
                                // The day demo can update at display rate. Sample its sky with the same clock as F9.
                                if (clock.advance(nanos)) frame.value = PreviewFrame(latestState.value, clock.seconds)
                            }
                        }
                    } finally {
                        frame.value = null
                        clock.pause()
                        app.renderer.releaseLiveGradients()
                    }
                }
            } finally {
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
