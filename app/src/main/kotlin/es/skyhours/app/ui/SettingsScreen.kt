package es.skyhours.app.ui

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.core.tween
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.AlertDialog
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import es.skyhours.app.BuildConfig
import es.skyhours.app.R
import es.skyhours.app.data.LockMode
import es.skyhours.app.wallpaper.StaticImageResult
import java.util.Locale
import kotlinx.coroutines.launch

internal fun privacyUrl(locale: Locale): String =
    if (locale.language == "es") "https://skyhours.mainshai.com/es/privacy/"
    else "https://skyhours.mainshai.com/privacy/"

private const val SOURCE_URL = "https://github.com/dferrandizmont/sky-hours"
private const val LICENSE_URL = "https://www.gnu.org/licenses/gpl-3.0.html"
/** Width from which Settings uses two columns (each column stays at least ~360 dp). */
private const val WIDE_SETTINGS_DP = 720
private const val FEEDBACK_EMAIL = "skyhours@mainshai.com"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    vm: SkyViewModel,
    onChooseCity: () -> Unit = {},
    onOpenCalendar: () -> Unit = {},
    onBack: () -> Unit,
) {
    val s = vm.settings.collectAsState().value ?: return
    val context = LocalContext.current
    val resources = LocalResources.current
    val locale = LocalConfiguration.current.locales[0]
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }

    var skyDialog by rememberSaveable { mutableStateOf(false) }
    val lockApplying by vm.lockApplying.collectAsState()
    val lockPicker = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        vm.finishWallpaperPicker(it.resultCode)
    }
    val moonNeedsPlace = s.moonReal && !s.hasPlace

    /**
     * Sets the chosen sky ([skyId]) as the lock screen image, one fixed picture of that sky (not a photo of
     * the moment). "Still sky" is saved only once the system took it.
     */
    fun applyLockStill(skyId: String) {
        vm.applyLockStill(context, s, skyId) { result ->
            scope.launch {
                snackbar.showSnackbar(resources.getString(lockStillMessage(result)))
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
        val window = LocalWindowInfo.current.containerSize
        val wide = window.width > window.height &&
            with(LocalDensity.current) { window.width.toDp() >= WIDE_SETTINGS_DP.dp }
        // Grouped by what the person sees. A child sits indented under its parent and is hidden, not greyed
        // out, while the parent is off (Reveal).
        fun LazyListScope.skyItems() {
            item { Header(R.string.settings_section_sky) }
            item {
                SwitchRow(R.string.settings_sun_moon, R.string.settings_sun_moon_hint, s.sunMoon) { on ->
                    vm.update { it.copy(sunMoon = on) }
                }
            }
            item {
                Reveal(s.sunMoon) {
                    SwitchRow(R.string.settings_sun_arc, R.string.settings_sun_arc_hint, s.sunArc, nested = true) { on ->
                        vm.update { it.copy(sunArc = on) }
                    }
                }
            }
            item {
                Reveal(s.sunMoon) {
                    SwitchRow(
                        R.string.settings_moon_real, R.string.settings_moon_real_hint, s.moonReal,
                        nested = true,
                        // It needs coordinates: without a place the moon keeps its midnight path, and the row says why.
                        activeNote = if (moonNeedsPlace) R.string.settings_moon_real_needs_place else null,
                        noteAction = if (moonNeedsPlace) {
                            { TextButton(onClick = onChooseCity) { Text(stringResource(R.string.settings_choose_city)) } }
                        } else null,
                    ) { on -> vm.update { it.copy(moonReal = on) } }
                }
            }
            item {
                SwitchRow(R.string.settings_stars, R.string.settings_stars_hint, s.stars) { on ->
                    vm.update { it.copy(stars = on) }
                }
            }
            item {
                Reveal(s.stars) {
                    SwitchRow(
                        R.string.settings_shooting_stars, R.string.settings_shooting_stars_hint, s.shootingStars,
                        enabled = !s.fixed, nested = true,
                        disabledNote = R.string.settings_live_sky_automatic, onChange = vm::setShootingStars,
                    )
                }
            }
            item {
                SwitchRow(R.string.settings_clouds, R.string.settings_clouds_hint, s.clouds, onChange = vm::setClouds)
            }
            item {
                SwitchRow(R.string.settings_events, R.string.settings_events_hint, s.skyEvents) { on ->
                    vm.update { it.copy(skyEvents = on) }
                }
            }
            // The calendar is a view, not a setting: it stays here, next to the switch, so it is found all year round.
            item {
                ListItem(
                    modifier = Modifier.clickable(role = Role.Button, onClick = onOpenCalendar),
                    headlineContent = { Text(stringResource(R.string.calendar_title)) },
                    supportingContent = { Text(stringResource(R.string.calendar_settings_hint)) },
                    trailingContent = { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null) },
                )
            }
        }

        fun LazyListScope.motionItems() {
            item { Header(R.string.settings_section_motion) }
            item {
                SwitchRow(
                    R.string.settings_live_sky, R.string.settings_live_sky_hint, s.liveSky,
                    enabled = !s.fixed,
                    disabledNote = R.string.settings_live_sky_automatic,
                ) { on ->
                    vm.update { it.copy(liveSky = on) }
                }
            }
            item {
                SwitchRow(R.string.settings_unlock_fade, R.string.settings_unlock_fade_hint, s.unlockFade) { on ->
                    vm.update { it.copy(unlockFade = on) }
                }
            }
        }

        fun LazyListScope.displayItems() {
            item { Header(R.string.settings_section_display) }
            item {
                SwitchRow(R.string.settings_oled, R.string.settings_oled_hint, s.oledNight) { on ->
                    vm.update { it.copy(oledNight = on) }
                }
            }
            item {
                SwitchRow(R.string.settings_grain, R.string.settings_grain_hint, s.grain) { on ->
                    vm.update { it.copy(grain = on) }
                }
            }
            item {
                SwitchRow(R.string.settings_system_colors, R.string.settings_system_colors_hint, s.systemColorsFollow) { on ->
                    // Off: the colours stay on the sky the wallpaper has when it is really applied (the
                    // engine saves it then; a preview never does). On: they follow again.
                    vm.update { it.copy(systemColorsFollow = on, frozenColorsSkyId = null) }
                }
            }
        }

        fun LazyListScope.lockItems() {
            item { Header(R.string.settings_section_lock) }
            item {
                LockRow(R.string.settings_lock_none, R.string.settings_lock_none_hint, s.lockMode == LockMode.NONE, enabled = !lockApplying) {
                    vm.cancelLockReconciliation()
                    vm.update { it.copy(lockMode = LockMode.NONE) }
                }
            }
            item {
                LockRow(R.string.settings_lock_static, R.string.settings_lock_static_hint, s.lockMode == LockMode.STATIC, enabled = !lockApplying) {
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
                        headlineContent = { Text(sky?.let { skyName(it) } ?: stringResource(R.string.sky_unknown)) },
                        trailingContent = { TextButton(enabled = !lockApplying, onClick = { skyDialog = true }) { Text(stringResource(R.string.settings_lock_sky_choose)) } },
                    )
                }
            }
            item {
                LockRow(R.string.settings_lock_animated, R.string.settings_lock_animated_hint, s.lockMode == LockMode.ANIMATED, enabled = !lockApplying) {
                    vm.openWallpaperPicker(context) { lockPicker.launch(it) }
                }
            }
            if (s.lockMode == LockMode.ANIMATED) {
                item {
                    FilledTonalButton(
                        onClick = { vm.openWallpaperPicker(context) { lockPicker.launch(it) } },
                        enabled = !lockApplying,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                    ) { Text(stringResource(R.string.home_set_wallpaper)) }
                }
            }
        }

        fun LazyListScope.aboutItems() {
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
                    modifier = Modifier.clickable(role = Role.Button) { openUrl(privacyUrl(locale)) },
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
            // The attributions are long and legal: they go last, after what people open this section for.
            item {
                ListItem(
                    headlineContent = { Text(stringResource(R.string.settings_attribution_events_title)) },
                    supportingContent = { Text(stringResource(R.string.settings_attribution_events)) },
                )
            }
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

        if (wide) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.TopCenter) {
                Row(Modifier.fillMaxSize().widthIn(max = 1100.dp)) {
                    LazyColumn(Modifier.weight(1f).fillMaxHeight()) { skyItems(); motionItems() }
                    LazyColumn(Modifier.weight(1f).fillMaxHeight()) { displayItems(); lockItems(); aboutItems() }
                }
            }
        } else {
            LazyColumn(Modifier.fillMaxSize(), contentPadding = padding) {
                skyItems(); motionItems(); displayItems(); lockItems(); aboutItems()
            }
        }
    }

    if (skyDialog) {
        LockSkyDialog(
            vm = vm,
            selectedId = s.lockSkyId,
            onApply = { skyId ->
                skyDialog = false
                applyLockStill(skyId)
            },
            onDismiss = { skyDialog = false },
        )
    }
}

/** What to say once a still lock screen image was tried (here and on Home). */
internal fun lockStillMessage(result: StaticImageResult): Int = when (result) {
    StaticImageResult.FAILED -> R.string.detail_image_failed
    StaticImageResult.APPLIED -> R.string.settings_lock_static_done
    StaticImageResult.APPLIED_WITH_UNSAVED_LOCK_CHOICE -> R.string.detail_image_lock_choice_unsaved
}

/** Which sky is the lock screen picture of: the ten, with their colours and times. */
@Composable
internal fun LockSkyDialog(vm: SkyViewModel, selectedId: String, onApply: (String) -> Unit, onDismiss: () -> Unit) {
    var pendingId by rememberSaveable { mutableStateOf(selectedId) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.settings_lock_sky_title)) },
        text = {
            Column {
                Text(stringResource(R.string.settings_lock_static_warning))
                LazyColumn(Modifier.weight(1f, fill = false)) {
                    items(vm.palette.skies, key = { it.id }) { sky ->
                        ListItem(
                            modifier = Modifier.selectable(selected = pendingId == sky.id, role = Role.RadioButton, onClick = { pendingId = sky.id }),
                            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                            leadingContent = { SkySwatch(sky) },
                            headlineContent = { Text(skyName(sky)) },
                            supportingContent = { Text(formatMinutes(sky.minutes)) },
                            trailingContent = { RadioButton(selected = pendingId == sky.id, onClick = null) },
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onApply(pendingId) }) { Text(stringResource(R.string.settings_lock_static_apply)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@Composable
private fun Header(@androidx.annotation.StringRes title: Int) {
    Text(
        stringResource(title),
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 24.dp, bottom = 4.dp).semantics { heading() },
    )
}

/**
 * Shows [content] while [visible]; when it goes false the row folds away (brief fade and fold) and leaves
 * the composition, so it also leaves the accessibility tree. With the system animations off it just
 * appears and disappears.
 */
@Composable
private fun Reveal(visible: Boolean, content: @Composable () -> Unit) {
    val context = LocalContext.current
    val animate = remember(visible) { animationsEnabled(context) }
    AnimatedVisibility(
        visible = visible,
        enter = if (animate) fadeIn(tween(180)) + expandVertically(tween(220)) else EnterTransition.None,
        exit = if (animate) fadeOut(tween(120)) + shrinkVertically(tween(180)) else ExitTransition.None,
    ) {
        Box(
            Modifier
                .then(
                    if (visible) Modifier else Modifier
                        .clearAndSetSemantics { }
                        .focusProperties { canFocus = false }
                        .pointerInput(Unit) {
                            awaitEachGesture {
                                awaitFirstDown(requireUnconsumed = true, pass = PointerEventPass.Initial).consume()
                                do {
                                    val event = awaitPointerEvent(PointerEventPass.Initial)
                                    event.changes.forEach { it.consume() }
                                } while (event.changes.any { it.pressed })
                            }
                        },
                ),
        ) { content() }
    }
}

/**
 * A row with a switch. [nested] indents it under its parent row, with a thin guide line in the gutter that
 * joins consecutive children; [enabled] false dims it and adds
 * [disabledNote] (why it is off), and [activeNote] is a warning that applies only while it is on.
 */
@Composable
private fun SwitchRow(
    @androidx.annotation.StringRes title: Int,
    @androidx.annotation.StringRes hint: Int,
    checked: Boolean,
    enabled: Boolean = true,
    nested: Boolean = false,
    @androidx.annotation.StringRes disabledNote: Int? = null,
    @androidx.annotation.StringRes activeNote: Int? = null,
    noteAction: (@Composable () -> Unit)? = null,
    onChange: (Boolean) -> Unit,
) {
    val dim = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
    val guide = MaterialTheme.colorScheme.outlineVariant
    val note = when {
        !enabled -> disabledNote
        else -> activeNote
    }
    ListItem(
        modifier = Modifier
            .toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onChange)
            .then(
                if (!nested) Modifier else Modifier.drawBehind {
                    val x = 20.dp.toPx()
                    drawLine(guide, Offset(x, 0f), Offset(x, size.height), strokeWidth = 1.5.dp.toPx())
                },
            )
            .padding(start = if (nested) 24.dp else 0.dp),
        colors = if (enabled) ListItemDefaults.colors() else ListItemDefaults.colors(
            headlineColor = dim,
            supportingColor = dim,
        ),
        headlineContent = { Text(stringResource(title)) },
        supportingContent = {
            if (note == null) Text(stringResource(hint))
            else Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(stringResource(hint))
                Text(
                    stringResource(note),
                    style = MaterialTheme.typography.bodyMedium,
                    // The reason a row is dimmed stays readable; a live warning takes the accent colour.
                    color = if (enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (enabled) noteAction?.invoke()
            }
        },
        trailingContent = { Switch(checked = checked, onCheckedChange = null, enabled = enabled) },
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
