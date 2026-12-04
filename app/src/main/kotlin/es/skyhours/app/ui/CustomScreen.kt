package es.skyhours.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import es.skyhours.app.R
import es.skyhours.app.data.AppSettings
import es.skyhours.app.sky.CustomError
import es.skyhours.app.sky.Sky
import es.skyhours.app.sky.SkySchedule

/** One hour per sky, fixed all year. The ten hours must keep the order of the day. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CustomScreen(vm: SkyViewModel, onBack: () -> Unit) {
    val s = vm.settings.collectAsState().value ?: return
    var editingId by rememberSaveable { mutableStateOf<String?>(null) }
    val times = SkySchedule.customTimes(vm.palette, s.customMinutes)

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.custom_title)) },
                navigationIcon = { BackButton(onBack) },
                actions = {
                    TextButton(
                        onClick = { vm.update { it.withManualScheduleChoice().copy(customMinutes = emptyMap()) } },
                        enabled = s.customMinutes.isNotEmpty(),
                    ) { Text(stringResource(R.string.action_reset)) }
                },
            )
        },
    ) { padding ->
        LazyColumn(Modifier.fillMaxSize(), contentPadding = padding) {
            item {
                Text(
                    stringResource(R.string.custom_hint),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
            items(vm.palette.skies, key = { it.id }) { sky ->
                ListItem(
                    modifier = Modifier.clickable(role = Role.Button) { editingId = sky.id },
                    leadingContent = { SkySwatch(sky) },
                    headlineContent = { Text(skyName(sky)) },
                    trailingContent = {
                        Text(
                            formatMinutes(times.getValue(sky.id)),
                            style = MaterialTheme.typography.titleMedium,
                            color = if (s.customMinutes.containsKey(sky.id)) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurface,
                        )
                    },
                )
            }
        }
    }

    editingId?.let { id ->
        vm.palette[id]?.let { sky ->
            TimeDialog(vm, s, sky, times.getValue(id), onDismiss = { editingId = null })
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TimeDialog(vm: SkyViewModel, s: AppSettings, sky: Sky, current: Int, onDismiss: () -> Unit) {
    val is24Hour = use24HourClock()
    var draftMinutes by rememberSaveable { mutableIntStateOf(current) }
    // Material 3's clock format is not observable. Recreate the picker state with the same time.
    val state = key(is24Hour) {
        rememberTimePickerState(
            initialHour = draftMinutes / 60,
            initialMinute = draftMinutes % 60,
            is24Hour = is24Hour,
        )
    }
    val minutes = state.hour * 60 + state.minute
    SideEffect { draftMinutes = minutes }
    val candidate = SkySchedule.customTimes(vm.palette, s.customMinutes) + (sky.id to minutes)
    val error = SkySchedule.validateCustom(vm.palette, candidate)
    val message = when (error) {
        null -> null
        is CustomError.OutOfRange -> stringResource(R.string.custom_error_range)
        is CustomError.OutOfOrder ->
            if (error.sky.id == sky.id) {
                stringResource(R.string.custom_error_after, skyName(error.after), formatMinutes(candidate.getValue(error.after.id)))
            } else {
                stringResource(R.string.custom_error_before, skyName(error.sky), formatMinutes(candidate.getValue(error.sky.id)))
            }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.custom_time_dialog_title, skyName(sky))) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                TimePicker(state)
                if (message != null) {
                    Text(
                        message,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(top = 12.dp).semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = error == null,
                onClick = {
                    vm.update { cur ->
                        val changed = candidate.filter { (id, t) -> vm.palette.require(id).minutes != t }
                        cur.withManualScheduleChoice().copy(customMinutes = changed)
                    }
                    onDismiss()
                },
            ) { Text(stringResource(R.string.action_ok)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}
