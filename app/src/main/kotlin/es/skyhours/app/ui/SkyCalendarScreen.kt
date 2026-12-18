package es.skyhours.app.ui

import android.icu.text.DateFormat
import android.icu.text.DisplayContext
import android.icu.util.TimeZone as IcuTimeZone
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import es.skyhours.app.R
import es.skyhours.app.data.AppSettings
import es.skyhours.app.sky.SkyEvents
import es.skyhours.app.sky.SkySchedule
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Test tags of the sky calendar: the list, one tag per event row (`calendar-event-<index>`) and the empty note. */
internal const val CALENDAR_LIST_TAG = "calendar-list"
internal const val CALENDAR_EMPTY_TAG = "calendar-empty"
internal const val CALENDAR_NO_PLACE_TAG = "calendar-no-place"
internal fun calendarEventTag(index: Int) = "calendar-event-$index"

/** The next twelve months of solstices, equinoxes, meteor showers and visible lunar eclipses, grouped by month. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SkyCalendarScreen(
    vm: SkyViewModel,
    onChooseCity: () -> Unit,
    onBack: () -> Unit,
    /** The events for these settings from this instant, in this zone: computed off the main thread. */
    load: (AppSettings, Instant, ZoneId) -> List<SkyEvents.Dated> = vm::upcomingYear,
) {
    val s = vm.settings.collectAsState().value ?: return
    val now by rememberNow()
    // Times are the place's own (like «Real sun»); without a place, or when it shares the phone's zone, the phone's.
    val zone = remember(s, now.zone) { SkySchedule.selectSunDay(s.toConfig(), now).zone }
    val hour = now.truncatedTo(ChronoUnit.HOURS).toInstant()
    val events: State<List<SkyEvents.Dated>?> = produceState<List<SkyEvents.Dated>?>(null, s.latitude, s.longitude, zone, hour) {
        value = withContext(Dispatchers.Default) { load(s, now.toInstant(), zone) }
    }
    val placeName = placeLabel(s, cityOnly = true)
    val zoneNote = s.hasPlace && showPhoneTimeZone(now, zone)

    Scaffold(
        topBar = {
            TopAppBar(title = { Text(stringResource(R.string.calendar_title)) }, navigationIcon = { BackButton(onBack) })
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.TopCenter) {
            LazyColumn(
                Modifier.widthIn(max = CALENDAR_MAX_WIDTH).fillMaxWidth().testTag(CALENDAR_LIST_TAG),
                contentPadding = PaddingValues(bottom = 24.dp),
            ) {
                item {
                    CalendarIntro(
                        s = s,
                        placeName = placeName,
                        zoneNote = zoneNote,
                        onChooseCity = onChooseCity,
                    )
                }
                val list = events.value
                if (list != null && list.isEmpty()) {
                    item {
                        Text(
                            stringResource(R.string.calendar_empty),
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 24.dp).testTag(CALENDAR_EMPTY_TAG),
                        )
                    }
                }
                if (list != null) calendarItems(list)
            }
        }
    }
}

private val CALENDAR_MAX_WIDTH = 640.dp

/** Where the times come from: the chosen place (change it in one tap), or a kind invitation to choose one. */
@Composable
private fun CalendarIntro(s: AppSettings, placeName: String?, zoneNote: Boolean, onChooseCity: () -> Unit) {
    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            stringResource(R.string.calendar_scope),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (s.hasPlace && placeName != null) {
            AutoPlaceLine(placeName, onChange = onChooseCity, Modifier.offset(x = (-8).dp), auto = s.placeAuto)
            if (zoneNote) {
                Text(
                    stringResource(R.string.calendar_zone_note, placeName),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else if (!s.hasPlace) {
            Column(Modifier.testTag(CALENDAR_NO_PLACE_TAG)) {
                Text(
                    stringResource(R.string.calendar_no_place),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                TextButton(onClick = onChooseCity, modifier = Modifier.offset(x = (-12).dp)) {
                    Text(stringResource(R.string.settings_choose_city))
                }
            }
        }
    }
}

private fun LazyListScope.calendarItems(list: List<SkyEvents.Dated>) {
    var previous: YearMonth? = null
    list.forEachIndexed { index, dated ->
        val month = YearMonth.from(dated.date)
        if (month != previous) {
            previous = month
            item(key = "month-$month") { MonthHeader(month) }
        }
        item(key = "event-$index") { CalendarRow(dated, next = index == 0, Modifier.testTag(calendarEventTag(index))) }
    }
}

@Composable
private fun MonthHeader(month: YearMonth) {
    val locale = LocalConfiguration.current.locales[0]
    Text(
        monthLabel(month, locale),
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 24.dp, bottom = 4.dp).semantics { heading() },
    )
}

/** «December 2026» / «diciembre de 2026», capitalised as a heading. */
internal fun monthLabel(month: YearMonth, locale: Locale): String {
    val format = DateFormat.getInstanceForSkeleton("yMMMM", locale)
    format.setContext(DisplayContext.CAPITALIZATION_FOR_STANDALONE)
    format.timeZone = IcuTimeZone.GMT_ZONE
    return format.format(java.util.Date(month.atDay(1).atStartOfDay(java.time.ZoneOffset.UTC).toInstant().toEpochMilli()))
}

/**
 * One event: its day on the left, then what happens, when, and (as on Home) the observing window. The next
 * event is a tonal block with its own «Next · …» line; an event that is today says so too.
 */
@Composable
private fun CalendarRow(dated: SkyEvents.Dated, next: Boolean, modifier: Modifier = Modifier) {
    val event = dated.event
    val locale = LocalConfiguration.current.locales[0]
    val title = skyEventTitle(event, locale)
    val timeLine = skyEventTime(event)
    val detail = skyEventDetail(event)
    val marker = when {
        next -> nextMarker(event)
        event.days == 0 -> stringResource(if (event.tonight) R.string.calendar_tonight else R.string.calendar_today)
        else -> null
    }
    val fullDate = remember(dated.date, locale) { dated.date.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.FULL).withLocale(locale)) }
    val weekday = remember(dated.date, locale) { dated.date.format(DateTimeFormatter.ofPattern("EEE", locale)) }
    // The middle dot is a pause for the eye; a screen reader says a comma.
    val spoken = listOfNotNull(marker?.replace(" · ", ", "), fullDate, title, timeLine, detail).joinToString(". ")
    val container = if (next) MaterialTheme.colorScheme.primaryContainer else Color.Transparent
    val onContainer = if (next) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface
    val quiet = if (next) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
    Surface(
        modifier = modifier.fillMaxWidth().padding(horizontal = 8.dp).clearAndSetSemantics { contentDescription = spoken },
        shape = MaterialTheme.shapes.large,
        color = container,
        contentColor = onContainer,
    ) {
        // The tonal block bleeds 8 dp past the text column, so every row's text starts at the 16 dp of the headings.
        Row(Modifier.padding(horizontal = 8.dp, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            // Wide enough for «Mon» at any font size, and the same for every row, so the text columns line up.
            Column(Modifier.width(44.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(weekday, style = MaterialTheme.typography.labelMedium, color = quiet, textAlign = TextAlign.Center)
                Text(dated.date.dayOfMonth.toString(), style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                if (marker != null) {
                    Text(
                        marker,
                        style = MaterialTheme.typography.labelMedium,
                        color = if (next) onContainer else MaterialTheme.colorScheme.primary,
                    )
                }
                Text(title, style = MaterialTheme.typography.titleMedium)
                if (timeLine != null) Text(timeLine, style = MaterialTheme.typography.bodyMedium, color = quiet)
                if (detail != null) Text(detail, style = MaterialTheme.typography.bodySmall, color = quiet)
            }
        }
    }
}

@Composable
private fun nextMarker(event: SkyEvents.Upcoming): String = when (event.days) {
    0 -> stringResource(if (event.tonight) R.string.calendar_next_tonight else R.string.calendar_next_today)
    1 -> stringResource(R.string.calendar_next_tomorrow)
    else -> pluralStringResource(R.plurals.calendar_next_in_days, event.days, event.days)
}

/** What happens, as a sentence start: «Winter solstice», «The Geminids meteor shower peaks». */
@Composable
internal fun skyEventTitle(event: SkyEvents.Upcoming, locale: Locale): String {
    val name = stringResource(eventNameRes(event.nameKey))
    val subject = if (event.type == SkyEvents.Type.METEOR_SHOWER) stringResource(R.string.event_meteor_peak, name) else name
    return subject.replaceFirstChar { it.titlecase(locale) }
}

/** «At 21:48», «Peaks at 02:00», or «Peaks on Dec 14, 2026 at 02:00» when the peak is after the listed evening. */
@Composable
internal fun skyEventTime(event: SkyEvents.Upcoming): String? {
    val time = event.time ?: return null
    val clock = formatMinutes(time.hour * 60 + time.minute)
    if (event.type == SkyEvents.Type.SOLSTICE || event.type == SkyEvents.Type.EQUINOX) {
        return stringResource(R.string.calendar_at, clock)
    }
    val peakDate = event.peakDate ?: return stringResource(R.string.calendar_peaks_at, clock)
    val label = peakDate.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(LocalConfiguration.current.locales[0]))
    return stringResource(R.string.calendar_peaks_on, stringResource(R.string.time_with_date, label, clock))
}
