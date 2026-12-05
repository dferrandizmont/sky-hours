package es.skyhours.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import es.skyhours.app.R
import es.skyhours.app.sky.Sky

/** A round chip of colour: the four stops of a sky, top to bottom. */
@Composable
fun SkySwatch(sky: Sky, modifier: Modifier = Modifier, size: Dp = 40.dp) {
    Box(
        modifier
            .size(size)
            .clip(CircleShape)
            .background(Brush.verticalGradient(sky.colors.map { Color(it) }))
            // A thin ring: the darkest skies (#04060F) would vanish on a dark surface without it.
            .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.6f), CircleShape),
    )
}

/**
 * A message for the snackbar, with an optional action ("Undo"). [stillApplies] tells whether it is still true of the
 * settings: once it stops being (the user went back to automatic), the message is taken down.
 */
data class Notice(
    val message: String,
    val actionLabel: String? = null,
    val onAction: () -> Unit = {},
    val stillApplies: (es.skyhours.app.data.AppSettings) -> Boolean = { true },
)

/** "Using Madrid · Change": where the sun is taken from (deduced from the time zone, or chosen); one tap to pick another. */
@Composable
fun AutoPlaceLine(placeName: String, onChange: () -> Unit, modifier: Modifier = Modifier, auto: Boolean = true) {
    val short = placeName.substringBefore(", ")
    val description = stringResource(if (auto) R.string.place_auto_using_cd else R.string.place_using_cd, short)
    TextButton(
        onClick = onChange,
        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
        modifier = modifier.semantics { contentDescription = description },
    ) {
        val label = if (auto) R.string.place_auto_using else R.string.place_using
        Text(stringResource(label, short), style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
fun BackButton(onBack: () -> Unit) {
    IconButton(onClick = onBack) {
        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.action_back))
    }
}
