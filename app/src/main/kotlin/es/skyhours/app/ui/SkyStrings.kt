package es.skyhours.app.ui

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import es.skyhours.app.R
import es.skyhours.app.sky.Sky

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

fun skyName(context: android.content.Context, sky: Sky): String =
    nameRes(sky.id)?.let { context.getString(it) } ?: sky.name

/** Name of the chosen place, or null when none: "My location" is translated here, not stored. */
@Composable
fun placeLabel(s: es.skyhours.app.data.AppSettings): String? = when (s.placeName) {
    null -> null
    es.skyhours.app.data.AppSettings.PLACE_MINE -> stringResource(es.skyhours.app.R.string.sun_place_mine)
    else -> s.placeName
}
