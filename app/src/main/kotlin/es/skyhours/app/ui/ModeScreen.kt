package es.skyhours.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import es.skyhours.app.R
import es.skyhours.app.data.AppSettings
import es.skyhours.app.sky.ScheduleKind

/** Automatic (three schedules) or Fixed (one sky). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModeScreen(vm: SkyViewModel, onBack: () -> Unit, onOpenCustom: () -> Unit, onOpenSun: () -> Unit) {
    val s = vm.settings.collectAsState().value ?: return
    Scaffold(
        topBar = {
            TopAppBar(title = { Text(stringResource(R.string.mode_title)) }, navigationIcon = { BackButton(onBack) })
        },
    ) { padding ->
        LazyColumn(Modifier.fillMaxSize(), contentPadding = padding, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            item {
                val labels = listOf(R.string.mode_auto, R.string.mode_fixed)
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                    labels.forEachIndexed { index, label ->
                        SegmentedButton(
                            selected = (index == 1) == s.fixed,
                            onClick = { vm.update { if (index == 1) it.withManualScheduleChoice().copy(fixed = true) else it.backToAutomatic() } },
                            shape = SegmentedButtonDefaults.itemShape(index, labels.size),
                            label = { Text(stringResource(label)) },
                        )
                    }
                }
            }
            if (!s.fixed) {
                item {
                    // The hours it really uses: the first light and the dusk of the built-in schedule.
                    val sunrise = formatMinutes(vm.palette["sky-0647"]?.minutes ?: (6 * 60 + 47))
                    val dusk = formatMinutes(vm.palette["sky-1848"]?.minutes ?: (18 * 60 + 48))
                    ScheduleOption(
                        s, ScheduleKind.ORIGINAL, R.string.mode_schedule_original,
                        stringResource(R.string.mode_schedule_original_hint, sunrise, dusk), vm, null,
                    )
                }
                item {
                    val hint = placeLabel(s)?.let { stringResource(R.string.mode_schedule_sun_hint_place, it) }
                        ?: stringResource(R.string.mode_schedule_sun_hint)
                    ScheduleOption(s, ScheduleKind.SUN, R.string.sun_title, hint, vm, onOpenSun)
                }
                item { ScheduleOption(s, ScheduleKind.CUSTOM, R.string.mode_schedule_custom, stringResource(R.string.mode_schedule_custom_hint), vm, onOpenCustom) }
            } else {
                item {
                    Text(
                        stringResource(R.string.mode_fixed_hint),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                    )
                    Text(
                        stringResource(R.string.mode_fixed_pick),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                    )
                }
                items(vm.palette.skies, key = { it.id }) { sky ->
                    ListItem(
                        modifier = Modifier.selectable(
                            selected = s.fixedSkyId == sky.id,
                            role = Role.RadioButton,
                            onClick = { vm.update { it.withManualScheduleChoice().copy(fixedSkyId = sky.id) } },
                        ),
                        leadingContent = { SkySwatch(sky) },
                        headlineContent = { Text(skyName(sky)) },
                        trailingContent = { RadioButton(selected = s.fixedSkyId == sky.id, onClick = null) },
                    )
                }
            }
        }
    }
}

@Composable
private fun ScheduleOption(
    s: AppSettings,
    kind: ScheduleKind,
    @androidx.annotation.StringRes title: Int,
    hint: String,
    vm: SkyViewModel,
    onConfigure: (() -> Unit)?,
) {
    ListItem(
        modifier = Modifier.selectable(
            selected = s.schedule == kind,
            role = Role.RadioButton,
            onClick = {
                vm.update { it.withManualScheduleChoice().copy(schedule = kind) }
                if (kind == ScheduleKind.SUN && !s.hasPlace) onConfigure?.invoke()
            },
        ),
        leadingContent = { RadioButton(selected = s.schedule == kind, onClick = null) },
        headlineContent = { Text(stringResource(title)) },
        supportingContent = { Text(hint) },
        trailingContent = onConfigure?.let { open ->
            { TextButton(onClick = {
                vm.update { it.withManualScheduleChoice().copy(schedule = kind) }
                open()
            }) { Text(stringResource(R.string.mode_configure)) } }
        },
    )
}
