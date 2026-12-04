package es.skyhours.app.ui

import android.content.res.Configuration
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import es.skyhours.app.R
import es.skyhours.app.data.AppSettings
import es.skyhours.app.sky.RenderOptions
import es.skyhours.app.sky.Sky
import es.skyhours.app.sky.formatMinutes
import es.skyhours.app.wallpaper.Target
import es.skyhours.app.wallpaper.WallpaperActions
import kotlinx.coroutines.launch

/** One sky: pin it for ever, or put it on the home / lock screen as a still image. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SkyDetailSheet(
    vm: SkyViewModel,
    sky: Sky,
    settings: AppSettings,
    effectiveMinutes: Int?,
    onDismiss: () -> Unit,
    onMessage: (String) -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        SkyDetailBody(
            vm, sky, settings, effectiveMinutes,
            onPinned = { scope.launch { sheetState.hide() }.invokeOnCompletion { onDismiss() } },
            // The snackbar lives under the sheet's window: close the sheet first so the result can be seen.
            onMessage = { msg ->
                scope.launch { sheetState.hide() }.invokeOnCompletion {
                    onDismiss()
                    onMessage(msg)
                }
            },
        )
    }
}

/** The sheet's content, apart from its window so that tests can render it at any font size. */
@Composable
internal fun SkyDetailBody(
    vm: SkyViewModel,
    sky: Sky,
    settings: AppSettings,
    effectiveMinutes: Int?,
    onPinned: () -> Unit,
    onMessage: (String) -> Unit,
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    var target by rememberSaveable { mutableStateOf(Target.HOME) }
    var busy by remember { mutableStateOf(false) }
    val name = skyName(sky)
    val options = settings.renderOptions()

    // A window held in landscape (the sheet is then at most 640 dp wide, still room for two panes): the sky and its
    // facts on the left, what to do with it on the right, so the buttons are in view without scrolling.
    // Upright, also on a 600-840 dp tablet, everything stacks as before.
    val window = LocalConfiguration.current
    val landscape = window.orientation == Configuration.ORIENTATION_LANDSCAPE && window.screenWidthDp >= 560
    // Under ~400 dp tall (a small landscape window) the gaps shrink so the last button still fits.
    val tight = landscape && window.screenHeightDp < 400
    val phoneRatio = 9f / 19.5f
    val scrollBody = Modifier
        .verticalScroll(rememberScrollState())
        .navigationBarsPadding()
        .padding(horizontal = 24.dp)
        .padding(bottom = if (tight) 12.dp else 24.dp)

    val header = @Composable {
        Row(horizontalArrangement = Arrangement.spacedBy(if (landscape) 16.dp else 20.dp)) {
            SkyCanvas(
                vm.fixedState(sky), options,
                (if (landscape) Modifier.height(180.dp).width(180.dp * phoneRatio) else Modifier.width(132.dp).aspectRatio(phoneRatio))
                    .clip(RoundedCornerShape(24.dp))
                    .semantics { contentDescription = name },
            )
            // The sky's own facts fill the column: its name, its time today and its four colours.
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(name, style = if (landscape) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.headlineMedium)
                val original = stringResource(R.string.detail_time_original, formatMinutes(sky.minutes))
                val pinned = settings.fixed && settings.fixedSkyId == sky.id
                Text(
                    when {
                        pinned -> stringResource(R.string.detail_sky_pinned)
                        settings.fixed -> original
                        effectiveMinutes != null -> stringResource(R.string.detail_time_effective, formatMinutes(effectiveMinutes))
                        else -> stringResource(R.string.skipped_today)
                    },
                    style = MaterialTheme.typography.bodyLarge,
                )
                if (pinned || (!settings.fixed && effectiveMinutes != sky.minutes)) {
                    Text(
                        original,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                val hexes = sky.colors.map { "#%06X".format(it and 0xFFFFFF) }
                val colorsDescription = stringResource(R.string.detail_colors_cd, hexes.joinToString(", "))
                Column(
                    Modifier.padding(top = 8.dp).semantics(mergeDescendants = true) { contentDescription = colorsDescription },
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    sky.colors.forEachIndexed { i, c ->
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                Modifier
                                    .size(24.dp)
                                    .clip(CircleShape)
                                    .background(Color(c))
                                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape),
                            )
                            Text(hexes[i], style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }

    val actions = @Composable {
        // The main action of this sheet.
        Button(
            onClick = {
                vm.update { it.withManualScheduleChoice().copy(fixed = true, fixedSkyId = sky.id) }
                onMessage(resources.getString(R.string.detail_pinned, name))
                onPinned()
            },
            modifier = Modifier.fillMaxWidth(),
        ) { Text(stringResource(R.string.detail_pin)) }

        HorizontalDivider()

        Text(stringResource(R.string.detail_image_title), style = MaterialTheme.typography.titleMedium)
        Text(
            stringResource(R.string.detail_image_hint),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        val targets = listOf(
            Target.HOME to R.string.detail_target_home,
            Target.LOCK to R.string.detail_target_lock,
            Target.BOTH to R.string.detail_target_both,
        )
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            targets.forEachIndexed { index, (t, label) ->
                SegmentedButton(
                    selected = target == t,
                    onClick = { target = t },
                    enabled = !busy,
                    shape = SegmentedButtonDefaults.itemShape(index, targets.size),
                    label = { Text(stringResource(label)) },
                )
            }
        }
        FilledTonalButton(
            onClick = {
                // The destination is the one chosen at this tap, also for the confirmation.
                val chosen = target
                busy = true
                scope.launch {
                    val ok = try {
                        WallpaperActions.setStaticImage(context, vm.fixedState(sky), options, chosen)
                    } finally {
                        busy = false
                    }
                    val where = resources.getString(targets.first { it.first == chosen }.second)
                    onMessage(
                        if (ok) resources.getString(R.string.detail_image_done, where)
                        else resources.getString(R.string.detail_image_failed),
                    )
                    if (ok) vm.refreshApplied()
                }
            },
            enabled = !busy,
            modifier = Modifier.fillMaxWidth(),
        ) {
            if (busy) CircularProgressIndicator(Modifier.width(20.dp).aspectRatio(1f), strokeWidth = 2.dp)
            else Text(stringResource(R.string.detail_as_image))
        }
    }

    if (landscape) {
        Row(scrollBody, horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            // Each pane is a traversal group: TalkBack finishes the sky's facts before it reaches «Pin this sky».
            Box(Modifier.weight(1f).semantics { isTraversalGroup = true }) { header() }
            Column(
                Modifier.weight(1f).semantics { isTraversalGroup = true },
                verticalArrangement = Arrangement.spacedBy(if (tight) 8.dp else 16.dp),
            ) { actions() }
        }
    } else {
        Column(scrollBody, verticalArrangement = Arrangement.spacedBy(16.dp)) {
            header()
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) { actions() }
        }
    }
}
