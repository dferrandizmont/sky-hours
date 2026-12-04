package es.skyhours.app.ui

import android.content.Intent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.AlertDialog
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Email
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import es.skyhours.app.BuildConfig
import es.skyhours.app.R
import es.skyhours.app.data.LockMode
import es.skyhours.app.sky.Sky
import es.skyhours.app.wallpaper.StaticImageResult
import es.skyhours.app.wallpaper.WallpaperActions
import kotlinx.coroutines.launch

private const val PRIVACY_URL = "https://skyhours.mainshai.com/privacy/"
private const val SOURCE_URL = "https://github.com/dferrandizmont/sky-hours"
private const val LICENSE_URL = "https://www.gnu.org/licenses/gpl-3.0.html"
private const val FEEDBACK_EMAIL = "skyhours@mainshai.com"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(vm: SkyViewModel, onBack: () -> Unit) {
    val s = vm.settings.collectAsState().value ?: return
    val context = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }

    var skyDialog by rememberSaveable { mutableStateOf(false) }
    val lockApplying by vm.lockApplying.collectAsState()

    /**
     * Sets the chosen sky ([skyId]) as the lock screen image, one fixed picture of that sky (not a photo of
     * the moment). "Still sky" is saved only once the system took it.
     */
    fun applyLockStill(skyId: String = s.lockSkyId) {
        vm.applyLockStill(context, s, skyId) { result ->
            scope.launch {
                val message = when (result) {
                    StaticImageResult.FAILED -> R.string.detail_image_failed
                    StaticImageResult.APPLIED -> R.string.settings_lock_static_done
                    StaticImageResult.APPLIED_WITH_UNSAVED_LOCK_CHOICE -> R.string.detail_image_lock_choice_unsaved
                }
                snackbar.showSnackbar(resources.getString(message))
            }
        }
    }

    fun openUrl(url: String) {
        val intent = Intent(Intent.ACTION_VIEW, url.toUri())
        if (runCatching { context.startActivity(intent) }.isFailure) {
            scope.launch { snackbar.showSnackbar(resources.getString(R.string.settings_browser_failed)) }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(title = { Text(stringResource(R.string.settings_title)) }, navigationIcon = { BackButton(onBack) })
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        LazyColumn(Modifier.fillMaxSize(), contentPadding = padding) {
            item { Header(R.string.settings_section_look) }
            item {
                SwitchRow(R.string.settings_sun_moon, R.string.settings_sun_moon_hint, s.sunMoon) { on ->
                    vm.update { it.copy(sunMoon = on) }
                }
            }
            item {
                SwitchRow(R.string.settings_stars, R.string.settings_stars_hint, s.stars) { on ->
                    vm.update { it.copy(stars = on) }
                }
            }
            item {
                SwitchRow(R.string.settings_unlock_fade, R.string.settings_unlock_fade_hint, s.unlockFade) { on ->
                    vm.update { it.copy(unlockFade = on) }
                }
            }
            item {
                SwitchRow(R.string.settings_grain, R.string.settings_grain_hint, s.grain) { on ->
                    vm.update { it.copy(grain = on) }
                }
            }

            item { Header(R.string.settings_section_system) }
            item {
                SwitchRow(R.string.settings_system_colors, R.string.settings_system_colors_hint, s.systemColorsFollow) { on ->
                    // Off: the colours stay on the sky the wallpaper has when it is really applied (the
                    // engine saves it then; a preview never does). On: they follow again.
                    vm.update { it.copy(systemColorsFollow = on, frozenColorsSkyId = null) }
                }
            }

            item { Header(R.string.settings_section_lock) }
            item {
                LockRow(R.string.settings_lock_none, R.string.settings_lock_none_hint, s.lockMode == LockMode.NONE, enabled = !lockApplying) {
                    vm.update { it.copy(lockMode = LockMode.NONE) }
                }
            }
            item {
                LockRow(R.string.settings_lock_static, R.string.settings_lock_static_hint, s.lockMode == LockMode.STATIC, enabled = !lockApplying) {
                    // Choosing it asks which sky; picking one sets the image.
                    skyDialog = true
                }
            }
            if (s.lockMode == LockMode.STATIC) {
                item {
                    val sky = vm.palette[s.lockSkyId]
                    ListItem(
                        modifier = Modifier.clickable(enabled = !lockApplying, role = Role.Button) { skyDialog = true },
                        leadingContent = { sky?.let { SkySwatch(it) } },
                        overlineContent = { Text(stringResource(R.string.settings_lock_sky)) },
                        headlineContent = { Text(sky?.let { skyName(it) } ?: s.lockSkyId) },
                        trailingContent = { TextButton(enabled = !lockApplying, onClick = { skyDialog = true }) { Text(stringResource(R.string.settings_lock_sky_choose)) } },
                    )
                }
                item {
                    FilledTonalButton(
                        onClick = { applyLockStill() },
                        enabled = !lockApplying,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                    ) { Text(stringResource(R.string.settings_lock_static_apply)) }
                }
            }
            item {
                LockRow(R.string.settings_lock_animated, R.string.settings_lock_animated_hint, s.lockMode == LockMode.ANIMATED, enabled = !lockApplying) {
                    vm.update { it.copy(lockMode = LockMode.ANIMATED) }
                }
            }
            if (s.lockMode == LockMode.ANIMATED) {
                item {
                    FilledTonalButton(
                        onClick = { WallpaperActions.openPicker(context) { context.startActivity(it) } },
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                    ) { Text(stringResource(R.string.home_set_wallpaper)) }
                }
            }

            item { Header(R.string.settings_section_about) }
            item {
                LinkRow(R.string.settings_feedback, R.string.settings_feedback_hint, mail = true) {
                    val intent = Intent(Intent.ACTION_SENDTO, "mailto:$FEEDBACK_EMAIL".toUri())
                        .putExtra(Intent.EXTRA_SUBJECT, "Sky Hours ${BuildConfig.VERSION_NAME}")
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    if (runCatching { context.startActivity(intent) }.isFailure) {
                        scope.launch { snackbar.showSnackbar(resources.getString(R.string.settings_feedback_failed)) }
                    }
                }
            }
            item {
                ListItem(
                    modifier = Modifier.clickable(role = Role.Button) { openUrl(PRIVACY_URL) },
                    headlineContent = { Text(stringResource(R.string.settings_privacy_title)) },
                    supportingContent = { Text(stringResource(R.string.settings_privacy)) },
                    trailingContent = { Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = stringResource(R.string.settings_privacy_open)) },
                )
            }
            item {
                LinkRow(R.string.settings_source, R.string.settings_source_hint, R.string.settings_privacy_open) { openUrl(SOURCE_URL) }
            }
            item {
                LinkRow(R.string.settings_license, R.string.settings_license_hint, R.string.settings_privacy_open) { openUrl(LICENSE_URL) }
            }
            item {
                ListItem(headlineContent = { Text(stringResource(R.string.settings_version, BuildConfig.VERSION_NAME)) })
            }
            // The attribution is long and legal: it goes last, after what people open this section for.
            item {
                ListItem(
                    headlineContent = { Text(stringResource(R.string.settings_attribution_title)) },
                    supportingContent = {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(stringResource(R.string.settings_attribution_body))
                            Column {
                                TextButton(onClick = { openUrl("https://www.geonames.org") }) {
                                    Text(stringResource(R.string.settings_attribution_link))
                                }
                                TextButton(onClick = { openUrl("https://creativecommons.org/licenses/by/4.0/") }) {
                                    Text(stringResource(R.string.settings_license_link))
                                }
                            }
                        }
                    },
                )
            }
        }
    }

    if (skyDialog) {
        LockSkyDialog(
            vm = vm,
            selectedId = s.lockSkyId,
            onPick = { sky ->
                skyDialog = false
                applyLockStill(sky.id)
            },
            onDismiss = { skyDialog = false },
        )
    }
}

/** Which sky is the lock screen picture of: the ten, with their colours and times. */
@Composable
private fun LockSkyDialog(vm: SkyViewModel, selectedId: String, onPick: (Sky) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.settings_lock_sky_title)) },
        text = {
            LazyColumn {
                items(vm.palette.skies, key = { it.id }) { sky ->
                    ListItem(
                        modifier = Modifier.selectable(selected = selectedId == sky.id, role = Role.RadioButton, onClick = { onPick(sky) }),
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                        leadingContent = { SkySwatch(sky) },
                        headlineContent = { Text(skyName(sky)) },
                        supportingContent = { Text(formatMinutes(sky.minutes)) },
                        trailingContent = { RadioButton(selected = selectedId == sky.id, onClick = null) },
                    )
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@Composable
private fun Header(@androidx.annotation.StringRes title: Int) {
    Text(
        stringResource(title),
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 24.dp, bottom = 4.dp),
    )
}

@Composable
private fun SwitchRow(
    @androidx.annotation.StringRes title: Int,
    @androidx.annotation.StringRes hint: Int,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
) {
    ListItem(
        modifier = Modifier.toggleable(value = checked, role = Role.Switch, onValueChange = onChange),
        headlineContent = { Text(stringResource(title)) },
        supportingContent = { Text(stringResource(hint)) },
        trailingContent = { Switch(checked = checked, onCheckedChange = null) },
    )
}

/** A row that opens something outside the app: a web page or the email app. */
@Composable
private fun LinkRow(
    @androidx.annotation.StringRes title: Int,
    @androidx.annotation.StringRes hint: Int,
    @androidx.annotation.StringRes opens: Int? = null,
    mail: Boolean = false,
    onClick: () -> Unit,
) {
    ListItem(
        modifier = Modifier.clickable(role = Role.Button, onClick = onClick),
        headlineContent = { Text(stringResource(title)) },
        supportingContent = { Text(stringResource(hint)) },
        trailingContent = {
            Icon(
                if (mail) Icons.Filled.Email else Icons.AutoMirrored.Filled.OpenInNew,
                contentDescription = opens?.let { stringResource(it) },
            )
        },
    )
}

@Composable
private fun LockRow(
    @androidx.annotation.StringRes title: Int,
    @androidx.annotation.StringRes hint: Int,
    selected: Boolean,
    enabled: Boolean,
    onSelect: () -> Unit,
) {
    ListItem(
        modifier = Modifier.selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onSelect),
        leadingContent = { RadioButton(selected = selected, enabled = enabled, onClick = null) },
        headlineContent = { Text(stringResource(title)) },
        supportingContent = { Text(stringResource(hint)) },
    )
}
