package es.skyhours.app.ui

import android.text.format.DateFormat
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import es.skyhours.app.R
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

private val Local24HourClock = compositionLocalOf<Boolean?> { null }

@Composable
internal fun ProvideClockFormat(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    var is24Hour by remember(context, configuration) { mutableStateOf(DateFormat.is24HourFormat(context)) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        is24Hour = DateFormat.is24HourFormat(context)
    }
    CompositionLocalProvider(Local24HourClock provides is24Hour, content = content)
}

@Composable
internal fun use24HourClock(): Boolean = Local24HourClock.current ?: DateFormat.is24HourFormat(LocalContext.current)

@Composable
internal fun formatMinutes(minutes: Int): String = es.skyhours.app.sky.formatMinutes(
    minutes, use24HourClock(), LocalConfiguration.current.locales[0],
)

@Composable
internal fun formatDatedTime(minutes: Int, date: LocalDate, reference: LocalDate): String =
    formatEventTime(DatedTime(minutes, date), reference)

@Composable
internal fun formatEventTime(event: DatedTime, reference: LocalDate, showToday: Boolean = false): String {
    val time = formatMinutes(event.minutes)
    if (!showToday && event.date == reference) return time
    val relativeLabel = relativeTimeLabel(event.date, reference)
    if (relativeLabel != null) return stringResource(relativeLabel, time)
    val label = event.date.format(
        DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(LocalConfiguration.current.locales[0]),
    )
    return stringResource(R.string.time_with_date, label, time)
}

internal fun relativeTimeLabel(date: LocalDate, reference: LocalDate): Int? = when (date.toEpochDay() - reference.toEpochDay()) {
    -1L -> R.string.time_yesterday
    0L -> R.string.time_today
    1L -> R.string.time_tomorrow
    else -> null
}

internal data class DatedTime(val minutes: Int, val date: LocalDate)

/** Round the instant first so a minute on the clock always exists, even at a DST transition. */
internal fun datedTime(epochMinutes: Double, zone: ZoneId): DatedTime {
    val time = Instant.ofEpochSecond(Math.round(epochMinutes) * 60L).atZone(zone)
    return DatedTime(time.hour * 60 + time.minute, time.toLocalDate())
}

/** Split the rounded civil minute, which can fall outside the reference date. */
internal fun datedTime(minutes: Double, reference: LocalDate): DatedTime {
    val rounded = Math.round(minutes)
    return DatedTime(rounded.mod(1440), reference.plusDays(Math.floorDiv(rounded, 1440L)))
}

@Composable
internal fun sliderTimeMark(minutes: Int): String {
    if (use24HourClock()) return (minutes / 60).toString().padStart(2, '0')
    val locale = LocalConfiguration.current.locales[0]
    return LocalTime.ofSecondOfDay(minutes.mod(1440) * 60L).format(DateTimeFormatter.ofPattern("h a", locale))
}
