package es.skyhours.app.ui

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import es.skyhours.app.SkyHoursApp
import es.skyhours.app.sky.RenderOptions
import es.skyhours.app.sky.SkyState
import java.time.ZonedDateTime
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withTimeoutOrNull

/** The same [es.skyhours.app.sky.SkyRenderer] the wallpaper uses, inside Compose. */
@Composable
fun SkyCanvas(state: SkyState, options: RenderOptions, modifier: Modifier = Modifier) {
    val app = LocalContext.current.applicationContext as SkyHoursApp
    Canvas(modifier) {
        drawIntoCanvas { app.renderer.draw(it.nativeCanvas, size.width, size.height, state, options) }
    }
}

/**
 * The wall clock with its time zone, alive only while the screen is STARTED (nothing wakes up in the
 * background). It refreshes on every minute change, when the screen comes back, and when the
 * system changes the time or the time zone.
 */
@Composable
fun rememberNow(): State<ZonedDateTime> {
    val now = remember { mutableStateOf(ZonedDateTime.now()) }
    val owner = LocalLifecycleOwner.current
    val context = LocalContext.current
    LaunchedEffect(owner) {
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
                    val t = ZonedDateTime.now()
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
