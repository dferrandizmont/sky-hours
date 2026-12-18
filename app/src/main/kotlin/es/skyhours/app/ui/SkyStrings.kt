package es.skyhours.app.ui

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import es.skyhours.app.R
import es.skyhours.app.SkyHoursApp
import es.skyhours.app.data.AppSettings
import es.skyhours.app.data.SavedPlace
import es.skyhours.app.data.localizeCityLabel
import es.skyhours.app.sky.MoonPhase
import es.skyhours.app.sky.Sky
import es.skyhours.app.sky.SkyEvents
import java.time.LocalDate
import java.time.ZonedDateTime
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@StringRes
private fun nameRes(id: String): Int? = when (id) {
    "sky-0458" -> R.string.sky_0458
    "sky-0612" -> R.string.sky_0612
    "sky-0647" -> R.string.sky_0647
    "sky-0830" -> R.string.sky_0830
    "sky-1204" -> R.string.sky_1204
    "sky-1540" -> R.string.sky_1540
    "sky-1755" -> R.string.sky_1755
    "sky-1822" -> R.string.sky_1822
    "sky-1848" -> R.string.sky_1848
    "sky-2330" -> R.string.sky_2330
    else -> null
}

/** Localised name of a sky; falls back to the palette's English name. */
@Composable
fun skyName(sky: Sky): String = nameRes(sky.id)?.let { stringResource(it) } ?: sky.name

/** Android resolves this resource with the same locale fallback as the surrounding text. */
@Composable
internal fun appTextLocale(): Locale = Locale.forLanguageTag(stringResource(R.string.app_text_language))

/** Localizes the chosen place using the app's current language. */
@Composable
fun placeLabel(s: AppSettings, cityOnly: Boolean = false): String? {
    val label = s.placeName ?: return null
    if (label == AppSettings.PLACE_MINE) return stringResource(R.string.sun_place_mine)
    if (!label.startsWith("@city:")) return if (cityOnly) label.substringBeforeLast(", ") else label
    val locale = appTextLocale()
    val lat = s.latitude
    val lon = s.longitude
    val city = if (lat != null && lon != null) {
        val lookup = (LocalContext.current.applicationContext as SkyHoursApp).savedCities
        val place = SavedPlace(label, lat, lon)
        key(lookup, place) {
            val cached = lookup.cached(place)
            val state = produceState((cached != null) to cached) {
                val timer = launch { delay(250); value = true to value.second }
                val resolved = lookup.resolve(place)
                timer.cancel()
                value = true to resolved
            }.value
            if (!state.first) return null
            state.second
        }
    } else {
        null
    }
    return localizeCityLabel(label, locale, city, cityOnly)
}

/** Localised line for the next event, using the device's clock format for eclipse maximum. */
@Composable
fun skyEventLabel(event: SkyEvents.Upcoming, today: LocalDate): String {
    if (event.tonight && event.nameKey == "event_lunar_partial_only") {
        return stringResource(R.string.event_lunar_partial_only_tonight)
    }
    val name = stringResource(eventNameRes(event.nameKey))
    val subject = if (event.type == SkyEvents.Type.METEOR_SHOWER) stringResource(R.string.event_meteor_peak, name) else name
    val timed = event.time?.let {
        val minutes = it.hour * 60 + it.minute
        val time = event.peakDate?.let { date ->
            formatDatedTime(minutes, date, today)
        } ?: formatMinutes(minutes)
        if (event.peakDate == null) stringResource(R.string.event_with_time, subject, time)
        else stringResource(R.string.event_with_dated_peak, subject, time)
    } ?: subject
    return when {
        event.tonight -> stringResource(R.string.event_tonight, timed)
        event.days == 0 -> stringResource(R.string.event_today, timed)
        event.days == 1 -> stringResource(R.string.event_tomorrow, timed)
        else -> pluralStringResource(R.plurals.event_in_days, event.days, event.days, timed)
    }
}

/** Localised observing window for the selected event, when a place is known. */
@Composable
fun skyEventDetail(event: SkyEvents.Upcoming): String? {
    if (event.type == SkyEvents.Type.METEOR_SHOWER) {
        if (event.moonUpAllNight) return stringResource(R.string.event_moon_up_all_night)
        if (event.moonDownAllNight) return stringResource(R.string.event_moon_down_all_night)
    }
    val start = when (event.type) {
        SkyEvents.Type.LUNAR_ECLIPSE -> event.visibleStart
        SkyEvents.Type.METEOR_SHOWER -> event.darkStart
        else -> null
    } ?: return null
    val end = when (event.type) {
        SkyEvents.Type.LUNAR_ECLIPSE -> event.visibleEnd
        SkyEvents.Type.METEOR_SHOWER -> event.darkEnd
        else -> null
    } ?: return null
    val label = if (event.type == SkyEvents.Type.LUNAR_ECLIPSE) R.string.event_visible_window else R.string.event_dark_window
    return stringResource(label, formatMinutes(start.hour * 60 + start.minute), formatMinutes(end.hour * 60 + end.minute))
}

@Composable
internal fun moonEventLabel(event: MoonPhase.Event, reference: ZonedDateTime): String {
    val local = event.at.atZone(reference.zone)
    val minutes = local.hour * 60 + local.minute
    val date = local.toLocalDate()
    val today = reference.toLocalDate()
    if (date == today.plusDays(1)) {
        val label = if (event.rising) R.string.moon_rises_tomorrow else R.string.moon_sets_tomorrow
        return stringResource(label, formatMinutes(minutes))
    }
    val label = if (event.rising) R.string.moon_rises else R.string.moon_sets
    return stringResource(label, formatDatedTime(minutes, date, today))
}

@StringRes
internal fun eventNameRes(key: String): Int = when (key) {
    "event_solstice_summer" -> R.string.event_solstice_summer
    "event_solstice_winter" -> R.string.event_solstice_winter
    "event_solstice_june" -> R.string.event_solstice_june
    "event_solstice_december" -> R.string.event_solstice_december
    "event_equinox_spring" -> R.string.event_equinox_spring
    "event_equinox_autumn" -> R.string.event_equinox_autumn
    "event_equinox_march" -> R.string.event_equinox_march
    "event_equinox_september" -> R.string.event_equinox_september
    "event_lunar_total" -> R.string.event_lunar_total
    "event_lunar_partial" -> R.string.event_lunar_partial
    "event_lunar_partial_only" -> R.string.event_lunar_partial_only
    "shower_quadrantids" -> R.string.shower_quadrantids
    "shower_lyrids" -> R.string.shower_lyrids
    "shower_eta_aquariids" -> R.string.shower_eta_aquariids
    "shower_southern_delta_aquariids" -> R.string.shower_southern_delta_aquariids
    "shower_perseids" -> R.string.shower_perseids
    "shower_orionids" -> R.string.shower_orionids
    "shower_leonids" -> R.string.shower_leonids
    "shower_geminids" -> R.string.shower_geminids
    "shower_ursids" -> R.string.shower_ursids
    else -> error("Unknown sky event name: $key")
}
