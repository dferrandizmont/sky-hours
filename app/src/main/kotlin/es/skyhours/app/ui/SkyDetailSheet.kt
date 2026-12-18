package es.skyhours.app.ui

import android.content.ClipData
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.TextButton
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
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
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import es.skyhours.app.R
import es.skyhours.app.data.AppSettings
import es.skyhours.app.sky.ScheduleKind
import es.skyhours.app.sky.Sky
import es.skyhours.app.sky.SkyState
import es.skyhours.app.wallpaper.StaticImageResult
import es.skyhours.app.wallpaper.AppliedState
import es.skyhours.app.wallpaper.Target
import es.skyhours.app.wallpaper.WallpaperActions
import java.time.LocalDate
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch

/** One sky: pin it for good (with Undo), or put it on the home / lock screen as a still image. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SkyDetailSheet(
    vm: SkyViewModel,
    sky: Sky,
    settings: AppSettings,
    preview: SkyTilePreview,
    date: LocalDate,
    onDismiss: () -> Unit,
    onMessage: (Notice) -> Unit,
    active: Boolean = false,
    showToday: Boolean = false,
    skippedWithoutDate: Boolean = false,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    val effectiveTime = preview.time
    val datedLabel = effectiveTime?.takeIf { !active && settings.schedule == ScheduleKind.SUN && settings.hasPlace }
        ?.let { formatEventTime(it, date, showToday) }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        SkyDetailBody(
            vm, sky, settings, effectiveTime?.minutes,
            // The snackbar lives under the sheet's window: close the sheet first so the result can be seen.
            onMessage = { notice ->
                scope.launch { sheetState.hide() }.invokeOnCompletion {
                    onDismiss()
                    onMessage(notice)
                }
            },
            datedLabel = datedLabel,
            active = active,
            skippedWithoutDate = skippedWithoutDate,
            preview = preview,
        )
    }
}

/** The sheet's content, apart from its window so that tests can render it at any font size. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SkyDetailBody(
    vm: SkyViewModel,
    sky: Sky,
    settings: AppSettings,
    effectiveMinutes: Int?,
    onMessage: (Notice) -> Unit,
    datedLabel: String? = null,
    skippedWithoutDate: Boolean = false,
    preview: SkyTilePreview? = null,
    active: Boolean = false,
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    // Lock is the natural place for a still image (the animated wallpaper stays on Home) and destroys nothing there.
    var target by rememberSaveable { mutableStateOf(DEFAULT_IMAGE_TARGET) }
    var busy by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    val pngSaver = remember(vm.palette) { PngRequest.saver(vm.palette) }
    var pendingPng by rememberSaveable(stateSaver = pngSaver) { mutableStateOf<PngRequest?>(null) }
    val applied by vm.applied.collectAsState()
    // The screen the user is about to replace the animated wallpaper on, until they confirm.
    var confirm by rememberSaveable { mutableStateOf<Target?>(null) }
    val clipboard = LocalClipboard.current
    val name = skyName(sky)
    val options = rememberRenderOptions(settings)
    val genericState = remember(sky) { vm.fixedState(sky) }
    val todayState = preview?.state ?: genericState
    // Today's sky and the still image only get a switch when they look different: the image that will be applied is
    // then one tap away from being seen. The choice is kept across rotation.
    val canSwitchPreview = remember(todayState, genericState) { previewDiffers(todayState, genericState) }
    var showStill by rememberSaveable { mutableStateOf(false) }
    val stillShown = canSwitchPreview && showStill
    val previewState = if (stillShown) genericState else todayState

    // A window held in landscape (the sheet is then at most 640 dp wide, still room for two panes): the sky and its
    // facts on the left, what to do with it on the right, so the buttons are in view without scrolling.
    // Upright, also on a 600-840 dp tablet, everything stacks as before.
    val window = LocalWindowInfo.current.containerSize
    val landscape = window.width > window.height && with(LocalDensity.current) { window.width.toDp() >= 560.dp }
    // Under ~400 dp tall (a small landscape window) the gaps shrink so the last button still fits.
    val tight = landscape && with(LocalDensity.current) { window.height.toDp() < 400.dp }
    val phoneRatio = 9f / 19.5f
    val bodyPadding = Modifier
        .navigationBarsPadding()
        .padding(horizontal = 24.dp)
        .padding(bottom = if (tight) 12.dp else 24.dp)
    val scrollBody = Modifier.verticalScroll(rememberScrollState()).then(bodyPadding)
    // Landscape: each pane scrolls on its own, so the sky stays in view while the buttons scroll (and the other way).
    val headerScroll = rememberScrollState()
    val actionsScroll = rememberScrollState()

    fun applyImage(chosen: Target) {
        busy = true
        val applying = vm.applyStillImage(context, genericState, options, chosen)
        scope.launch {
            val result = try {
                applying.await()
            } finally {
                busy = false
            }
            val message = when (result) {
                StaticImageResult.FAILED -> R.string.detail_image_failed
                StaticImageResult.APPLIED_WITH_UNSAVED_LOCK_CHOICE -> R.string.detail_image_lock_choice_unsaved
                StaticImageResult.APPLIED -> when (chosen) {
                    Target.HOME -> R.string.detail_image_done_home
                    Target.LOCK -> R.string.detail_image_done_lock
                    Target.BOTH -> R.string.detail_image_done_both
                }
            }
            onMessage(Notice(resources.getString(message)))
        }
    }

    // The system file picker (no permission, nothing shared with other apps); no document chosen = nothing to say.
    val savePng = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/png")) { uri ->
        val request = pendingPng
        pendingPng = null
        if (uri == null || request == null) return@rememberLauncherForActivityResult
        saving = true
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            val saved = try {
                WallpaperActions.savePng(context, request.state, request.options, uri, request.size)
            } finally {
                saving = false
            }
            onMessage(Notice(resources.getString(if (saved) R.string.detail_save_done else R.string.detail_save_failed)))
        }
    }

    val header = @Composable {
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(if (landscape) 16.dp else 20.dp)) {
            SkyCanvas(
                previewState, options,
                (if (landscape) Modifier.height(180.dp).width(180.dp * phoneRatio) else Modifier.width(132.dp).aspectRatio(phoneRatio))
                    .clip(RoundedCornerShape(24.dp))
                    .semantics {
                        contentDescription = when {
                            !canSwitchPreview -> name
                            stillShown -> resources.getString(R.string.detail_preview_cd_still, name)
                            else -> resources.getString(R.string.detail_preview_cd_today, name)
                        }
                    },
            )
            // The sky's name, schedule and four colours fill the column.
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(name, style = if (landscape) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.headlineMedium)
                val pinned = settings.fixed && settings.fixedSkyId == sky.id
                // Show the standard time for comparison when a custom time differs.
                val custom = settings.schedule == ScheduleKind.CUSTOM
                val primary = when {
                    pinned -> stringResource(R.string.detail_sky_pinned)
                    settings.fixed -> null
                    active -> stringResource(
                        R.string.home_sky_time_active,
                        effectiveMinutes?.let { formatMinutes(it) } ?: stringResource(R.string.no_time),
                    )
                    effectiveMinutes != null -> datedLabel
                        ?: stringResource(R.string.detail_time_effective, formatMinutes(effectiveMinutes))
                    else -> stringResource(
                        when {
                            preview?.clockGap == true -> R.string.no_time_today
                            skippedWithoutDate -> R.string.skipped
                            else -> R.string.skipped_today
                        },
                    )
                }
                if (primary != null) Text(primary, style = MaterialTheme.typography.bodyLarge)
                if (custom && effectiveMinutes != sky.minutes) {
                    Text(
                        stringResource(R.string.detail_time_original, formatMinutes(sky.minutes)),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (!settings.fixed && effectiveMinutes == null) {
                    Text(
                        stringResource(
                            when {
                                preview?.clockGap == true || settings.schedule != ScheduleKind.SUN || !settings.hasPlace ->
                                    R.string.detail_skipped_clock_change
                                skippedWithoutDate -> R.string.detail_skipped_why_without_date
                                else -> R.string.detail_skipped_why
                            },
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                val colors = sky.colors(options.oledNight)
                // The four colours, top to bottom, as one row of swatches; a tap copies the code.
                FlowRow(Modifier.padding(top = 8.dp).offset(x = (-8).dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    colors.forEach { c ->
                        val hex = "#%06X".format(c and 0xFFFFFF)
                        val copy = stringResource(R.string.detail_color_copy_cd, hex)
                        Box(
                            Modifier
                                .minimumInteractiveComponentSize()
                                .clip(CircleShape)
                                .clickable(role = Role.Button, onClickLabel = copy) {
                                    scope.launch { clipboard.setClipEntry(ClipEntry(ClipData.newPlainText(hex, hex))) }
                                }
                                .semantics { contentDescription = copy },
                            contentAlignment = Alignment.Center,
                        ) {
                            Box(
                                Modifier
                                    .size(32.dp)
                                    .clip(CircleShape)
                                    .background(Color(c))
                                    // A visible ring: the darkest sky (#04060F) would vanish on the dark sheet.
                                    .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape),
                            )
                        }
                    }
                }
                Text(
                    stringResource(R.string.detail_colors_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (canSwitchPreview) {
            // What is shown above is what "Set as still wallpaper" applies when "Still image" is chosen.
            val previews = listOf(false to R.string.detail_preview_today, true to R.string.detail_preview_still)
            val group = stringResource(R.string.detail_preview_group_cd)
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().semantics { contentDescription = group }) {
                previews.forEachIndexed { index, (still, label) ->
                    SegmentedButton(
                        selected = showStill == still,
                        onClick = { showStill = still },
                        shape = SegmentedButtonDefaults.itemShape(index, previews.size),
                        label = { Text(stringResource(label)) },
                    )
                }
            }
        }
        }
    }

    val actions = @Composable {
        val pinnedHere = settings.fixed && settings.fixedSkyId == sky.id
        if (pinnedHere) {
            // Already pinned on this sky: the one thing to do is to let go.
            FilledTonalButton(
                onClick = {
                    vm.update { it.backToAutomatic() }
                    onMessage(Notice(resources.getString(R.string.detail_unpinned)))
                },
                modifier = Modifier.fillMaxWidth(),
            ) { Text(stringResource(R.string.detail_unpin)) }
        } else {
            FilledTonalButton(
                onClick = {
                    scope.launch {
                        val undo = vm.pin(sky.id)
                        onMessage(
                            Notice(
                                resources.getString(R.string.detail_pinned, name),
                                resources.getString(R.string.action_undo),
                                onAction = { vm.undoPin(undo, sky.id) },
                                stillApplies = { it.fixed && it.fixedSkyId == sky.id },
                            ),
                        )
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            ) { Text(stringResource(R.string.detail_pin)) }
        }

        HorizontalDivider()

        Text(stringResource(R.string.detail_image_title), style = MaterialTheme.typography.titleMedium)
        Text(
            stringResource(if (preview?.time != null && !stillShown) R.string.detail_image_hint_today else R.string.detail_image_hint),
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
                val description = stringResource(when (t) {
                    Target.HOME -> R.string.detail_target_home_cd
                    Target.LOCK -> R.string.detail_target_lock_cd
                    Target.BOTH -> R.string.detail_target_both_cd
                })
                SegmentedButton(
                    modifier = Modifier.semantics { contentDescription = description },
                    selected = target == t,
                    onClick = { target = t },
                    enabled = !busy && !saving,
                    shape = SegmentedButtonDefaults.itemShape(index, targets.size),
                    label = { Text(stringResource(label)) },
                )
            }
        }
        val applying = stringResource(R.string.detail_applying)
        val imageAction = stringResource(R.string.detail_as_image)
        FilledTonalButton(
            onClick = {
                // Ask Android again: what is set may have changed since the sheet opened. The destination is the one
                // chosen at this tap, also for the confirmation.
                vm.refreshApplied()
                if (replacedLive(vm.applied.value, target).any) confirm = target else applyImage(target)
            },
            enabled = !busy && !saving,
            modifier = Modifier.fillMaxWidth().semantics {
                if (busy) {
                    contentDescription = imageAction
                    stateDescription = applying
                }
            },
        ) {
            if (busy) CircularProgressIndicator(Modifier.width(20.dp).aspectRatio(1f), strokeWidth = 2.dp)
            else Text(imageAction)
        }
        // Saving a copy leaves the wallpaper and selected screens as they are.
        HorizontalDivider()
        val saveAction = stringResource(R.string.detail_save_png)
        val savingImage = stringResource(R.string.detail_saving)
        TextButton(
            onClick = {
                val size = WallpaperActions.imageSize(context)
                pendingPng = PngRequest(sky.id, if (stillShown) null else preview?.instant, previewState, options, size)
                val (width, height) = size
                savePng.launch(WallpaperActions.pngFileName(name, width, height))
            },
            enabled = !busy && !saving && pendingPng == null,
            modifier = Modifier.fillMaxWidth().semantics {
                if (saving) {
                    contentDescription = saveAction
                    stateDescription = savingImage
                }
            },
        ) {
            if (saving) CircularProgressIndicator(Modifier.width(20.dp).aspectRatio(1f), strokeWidth = 2.dp)
            else Text(saveAction)
        }
        Text(
            stringResource(if (preview?.time != null && !stillShown) R.string.detail_save_png_hint_today else R.string.detail_save_png_hint),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.fillMaxWidth(),
            textAlign = TextAlign.Center,
        )
    }

    if (landscape) {
        Row(bodyPadding, horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            // Each pane is a traversal group: TalkBack finishes the sky's facts before it reaches «Pin this sky».
            Box(Modifier.weight(1f).verticalScroll(headerScroll).semantics { isTraversalGroup = true }) { header() }
            Column(
                Modifier.weight(1f).verticalScroll(actionsScroll).semantics { isTraversalGroup = true },
                verticalArrangement = Arrangement.spacedBy(if (tight) 8.dp else 16.dp),
            ) { actions() }
        }
    } else {
        Column(scrollBody, verticalArrangement = Arrangement.spacedBy(16.dp)) {
            header()
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) { actions() }
        }
    }

    // If, while the question is open, the screen it is about stops having the animated wallpaper, there is nothing to ask.
    LaunchedEffect(applied, confirm) {
        val asked = confirm ?: return@LaunchedEffect
        if (!replacedLive(vm.applied.value, asked).any) confirm = null
    }

    confirm?.let { chosen ->
        // What would be lost, said for the screens where Sky Hours is set now.
        val lost = replacedLive(applied, chosen)
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text(stringResource(R.string.detail_replace_title)) },
            text = {
                Text(
                    stringResource(
                        when {
                            lost.home && lost.lock -> R.string.detail_replace_both
                            lost.home -> R.string.detail_replace_home
                            else -> R.string.detail_replace_lock
                        },
                    ),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirm = null
                    applyImage(chosen)
                }) { Text(stringResource(R.string.detail_replace_confirm)) }
            },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
}

/** True when the sky of today and the still image differ in something visible (moon, sun, stars or colours). */
internal fun previewDiffers(today: SkyState, still: SkyState): Boolean {
    fun far(a: Float, b: Float) = kotlin.math.abs(a - b) > 0.02f
    val colours = today.a.id != still.a.id || today.b.id != still.b.id || far(today.mix, still.mix) ||
        far(today.starsOpacity, still.starsOpacity)
    val sun = (today.sunOpacity > 0f || still.sunOpacity > 0f) &&
        (far(today.sunOpacity, still.sunOpacity) || far(today.sunX, still.sunX) || far(today.sunElevation, still.sunElevation) ||
            far(today.sunWarmth, still.sunWarmth))
    val moon = (today.moonOpacity > 0f || still.moonOpacity > 0f) &&
        (far(today.moonOpacity, still.moonOpacity) || far(today.moonX, still.moonX) || far(today.moonY, still.moonY) ||
            far(today.moonWarmth, still.moonWarmth) || today.moon != still.moon || today.dayMoon != still.dayMoon)
    return colours || sun || moon
}

/** The screen a still image goes to when the sheet opens. */
internal val DEFAULT_IMAGE_TARGET = Target.LOCK

/** Of the screens in [target], the ones where the animated Sky Hours is set now, so a still image would replace it. */
internal fun replacedLive(applied: AppliedState, target: Target): AppliedState = AppliedState(
    home = applied.home && target != Target.LOCK,
    lock = applied.lock && target != Target.HOME,
    known = applied.known,
)
