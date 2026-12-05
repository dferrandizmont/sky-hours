package es.skyhours.app.ui

import android.content.Context
import android.provider.Settings
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween

/** How long the "one day in ten seconds" demo takes. */
internal const val DAY_DEMO_MS = 10_000

/**
 * Minute of the day shown [progress] (0..1) of the way through a full turn of the clock that starts at
 * [startMinutes]: it begins on the hour the user really has, goes round the 24 hours and ends there again.
 */
internal fun dayDemoMinutes(startMinutes: Double, progress: Float): Double =
    (startMinutes + 1440.0 * progress.coerceIn(0f, 1f)).mod(1440.0)

/**
 * False when the user turned the system animations off: the demo then stays on the current hour.
 * (Android's animator scale is 0 in that case; the slider is still there to explore by hand.)
 */
internal fun animationsEnabled(context: Context): Boolean =
    Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f

/**
 * Runs the whole day once: [onMinutes] gets the minute of the day to draw, frame by frame, ending
 * on [startMinutes]. Cancel the calling coroutine to stop it (the caller puts things back).
 */
internal suspend fun playDayDemo(startMinutes: Double, durationMs: Int = DAY_DEMO_MS, onMinutes: (Double) -> Unit) {
    Animatable(0f).animateTo(1f, tween(durationMs, easing = FastOutSlowInEasing)) {
        onMinutes(dayDemoMinutes(startMinutes, value))
    }
}
