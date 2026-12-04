package es.skyhours.app.ui

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import es.skyhours.app.R
import es.skyhours.app.data.AppSettings
import es.skyhours.app.data.localizeCityLabel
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

/** Localizes the chosen place using the app's current language. */
@Composable
fun placeLabel(s: AppSettings): String? = when (val label = s.placeName) {
    null -> null
    AppSettings.PLACE_MINE -> stringResource(R.string.sun_place_mine)
    else -> localizeCityLabel(label, LocalConfiguration.current.locales[0])
}
