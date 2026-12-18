package es.skyhours.app.ui

import android.content.Context
import android.content.Intent
import android.content.res.Resources
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Wallpaper
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import es.skyhours.app.R
import es.skyhours.app.data.AppSettings
import es.skyhours.app.sky.MoonLook
import es.skyhours.app.sky.MoonPhase
import es.skyhours.app.sky.PhaseName
import es.skyhours.app.sky.RenderOptions
import es.skyhours.app.sky.ScheduleKind
import es.skyhours.app.sky.ShootingStarTimer
import es.skyhours.app.sky.Sky
import es.skyhours.app.sky.SkyEvents
import es.skyhours.app.sky.SkySchedule
import es.skyhours.app.sky.SkyState
import es.skyhours.app.wallpaper.AppliedState
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Window widths from here on (a landscape phone, a tablet) get a grid of as many sky cards as fit. */
private const val WIDE_DP = 600
/** Window heights under this (a landscape phone) get a small title bar and a capped preview. */
private const val SHORT_DP = 480
private val SKY_TILE_MIN_WIDTH = 150.dp
private const val WIDE_TILE_RATIO = 1.25f
private const val SHORT_TILE_RATIO = 1.6f
private val SHORT_PHONE_HEIGHT = 168.dp

/** 10:08 and 22:08: two-digit hours, morning and afternoon (AM and PM differ in width on a 12-hour clock). */
private val HINT_SIZING_MINUTES = intArrayOf(10 * 60 + 8, 22 * 60 + 8)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    vm: SkyViewModel,
    onOpenSettings: () -> Unit,
    onOpenMode: () -> Unit,
    onOpenSun: () -> Unit,
    /** The day's event lookup for the line under the moon. */
    upcomingEvents: (AppSettings, LocalDate, ZoneId) -> (Instant) -> SkyEvents.Upcoming? = vm::upcomingEvents,
    /** Tapping the event line opens the sky calendar. */
    onOpenCalendar: () -> Unit = {},
) {
    val s = vm.settings.collectAsState().value ?: return
    val applied by vm.applied.collectAsState()
    val nowDt by rememberNow()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    // Landscape phones are only ~410 dp tall: there the title bar stays small and the page uses its width.
    val window = LocalWindowInfo.current.containerSize
    val wide = with(LocalDensity.current) { window.width.toDp() >= WIDE_DP.dp }
    val short = with(LocalDensity.current) { window.height.toDp() < SHORT_DP.dp }
    // Portrait cards on an upright phone. Wide windows get squarer ones, and a short window with only two columns
    // (a landscape window under 600 dp wide) gets flat ones: a portrait card there would be taller than the screen.
    val tileRatio = when {
        wide -> WIDE_TILE_RATIO
        short -> SHORT_TILE_RATIO
        else -> 0.8f
    }
    val largeBar = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val smallBar = TopAppBarDefaults.pinnedScrollBehavior()
    val scroll = if (short) smallBar else largeBar
    val layoutDirection = LocalLayoutDirection.current
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        vm.finishWallpaperPicker(it.resultCode)
    }
    val resources = LocalResources.current
    val welcome by vm.welcomeNotice.collectAsState()
    val lockAlsoPending by vm.lockAlsoNotice.collectAsState()
    val lockApplying by vm.lockApplying.collectAsState()
    var lockDialog by rememberSaveable { mutableStateOf(false) }

    // Only the hour the user chose with the slider survives a rotation; the hour the demo is passing through does not.
    var preview by rememberSaveable { mutableStateOf<Float?>(null) }
    var demoMinutes by remember { mutableStateOf<Double?>(null) }
    var detailId by rememberSaveable { mutableStateOf<String?>(null) }
    // The sky full screen: it shows the very same preview state as the card (one slider, one demo), over the page.
    var fullScreen by rememberSaveable { mutableStateOf(false) }
    var controlsShown by rememberSaveable { mutableStateOf(true) }
    // The message on screen and whether it has been true yet: when it stops being (back to automatic), it goes.
    var shown by remember { mutableStateOf<Notice?>(null) }
    var sawItTrue by remember { mutableStateOf(false) }
    LaunchedEffect(shown, s.fixed, s.fixedSkyId) {
        val notice = shown ?: return@LaunchedEffect
        if (notice.stillApplies(s)) sawItTrue = true
        else if (sawItTrue) {
            snackbar.currentSnackbarData?.dismiss()
            shown = null
        }
    }

    val date = nowDt.toLocalDate()
    val zone = nowDt.zone
    val palette = vm.palette
    val grid = remember(s, nowDt) { vm.skyGrid(s, nowDt) }
    val showToday = grid.showToday
    val skippedWithoutDate = grid.skippedWithoutDate
    val nowMinutes = nowDt.hour * 60.0 + nowDt.minute
    val minutes = demoMinutes ?: preview?.toDouble() ?: nowMinutes
    val isNow = demoMinutes == null && preview == null
    val now = nowDt.toInstant()
    val shownInstant = if (isNow) now else SkySchedule.civilInstant(date, zone, minutes)
    val nowState = remember(s, now, zone) { vm.stateAt(s, now, zone) }
    val options = rememberRenderOptions(s)
    val previewState = if (isNow) nowState else remember(s, shownInstant, zone) {
        vm.stateAt(s, shownInstant, zone)
    }
    val shownTime = shownInstant.atZone(zone)
    val eventLookup = remember(s.skyEvents, date, zone, s.latitude, s.longitude, upcomingEvents) {
        mutableStateOf<((Instant) -> SkyEvents.Upcoming?)?>(null)
    }

    // From here the user may ask for the home screen only, so the app watches whether the lock screen comes along.
    fun launchPicker() = vm.openWallpaperPicker(context, watchLock = true) { picker.launch(it) }

    /** A message at the bottom; with an action ("Undo", "See it") it stays longer and runs it on tap. */
    fun show(notice: Notice) {
        scope.launch {
            shown = notice
            sawItTrue = false
            val result = snackbar.showSnackbar(
                message = notice.message,
                actionLabel = notice.actionLabel,
                duration = if (notice.actionLabel != null) SnackbarDuration.Long else SnackbarDuration.Short,
            )
            if (result == SnackbarResult.ActionPerformed) notice.onAction()
        }
    }

    // "One day in ten seconds": the slider runs through the 24 hours by itself and stops on the real hour.
    var demoJob by remember { mutableStateOf<Job?>(null) }
    // Read again each time the screen comes back: the user may have changed the system setting meanwhile.
    var canDemo by remember { mutableStateOf(animationsEnabled(context)) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { canDemo = animationsEnabled(context) }
    fun stopDemo() {
        demoJob?.cancel()
        demoJob = null
        demoMinutes = null
    }
    fun playDay() {
        if (!animationsEnabled(context)) return
        demoJob?.cancel()
        preview = null
        demoJob = scope.launch {
            playDayDemo(nowMinutes) { demoMinutes = it.coerceIn(0.0, 1439.0) }
            // Only when it ran to the end: if the user took the slider or tapped "Back to now", that already decided.
            demoMinutes = null
        }
    }
    // The demo belongs to the card on screen: with the detail sheet open it must not keep running behind it.
    LaunchedEffect(detailId) { if (detailId != null) stopDemo() }

    // Coming from the welcome screen with the wallpaper just set: say where, once.
    LaunchedEffect(welcome) {
        val where = welcome ?: return@LaunchedEffect
        vm.consumeWelcomeNotice()
        show(welcomeNotice(resources, where, s.systemColorsFollow) { showLauncher(context) })
    }

    Box(Modifier.fillMaxSize()) {
        Scaffold(
            modifier = Modifier
                .nestedScroll(scroll.nestedScrollConnection)
                // Under the full screen sky the page is not there for TalkBack, the keyboard or a finger.
                .then(if (fullScreen) Modifier.semantics { hideFromAccessibility() }.focusProperties { canFocus = false } else Modifier),
            topBar = {
                val title = @Composable { Text(stringResource(R.string.home_title)) }
                val actions: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit = {
                    IconButton(onClick = onOpenSettings) {
                        Icon(Icons.Filled.Settings, contentDescription = stringResource(R.string.settings_title))
                    }
                }
                if (short) TopAppBar(title = title, actions = actions, scrollBehavior = smallBar)
                else LargeTopAppBar(title = title, actions = actions, scrollBehavior = largeBar)
            },
            snackbarHost = { SnackbarHost(snackbar) },
        ) { padding ->
            LazyVerticalGrid(
                // Two columns on a portrait phone; as many as fit by minimum width on wide windows.
                columns = if (wide) GridCells.Adaptive(SKY_TILE_MIN_WIDTH) else GridCells.Fixed(2),
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    start = 16.dp + padding.calculateStartPadding(layoutDirection),
                    end = 16.dp + padding.calculateEndPadding(layoutDirection),
                    top = padding.calculateTopPadding() + 4.dp,
                    bottom = padding.calculateBottomPadding() + 24.dp,
                ),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                // Not set yet: the one thing to do comes first, above everything else.
                if (!applied.any) {
                    item(span = { GridItemSpan(maxLineSpan) }) { AppliedRow(applied, onChange = ::launchPicker, wide = wide) }
                }
                if (s.fixed) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        PinnedStrip(
                            skyName = vm.palette[s.fixedSkyId]?.let { skyName(it) } ?: stringResource(R.string.sky_unknown),
                            onBack = { vm.update { it.backToAutomatic() } },
                            wide = wide,
                        )
                    }
                }
                item(span = { GridItemSpan(maxLineSpan) }) {
                    // Scrolled out of the list the card leaves composition: stop the demo with it.
                    DisposableEffect(Unit) { onDispose { stopDemo() } }
                        val moonEvent = rememberNextMoonEvent(shownInstant, s.latitude, s.longitude, options.sunMoon)
                    LaunchedEffect(eventLookup) {
                        if (s.skyEvents && eventLookup.value == null) {
                            eventLookup.value = withContext(Dispatchers.Default) { upcomingEvents(s, date, zone) }
                        }
                    }
                    val lookup = eventLookup.value
                    val minute = now.truncatedTo(ChronoUnit.MINUTES)
                    val skyEvent = remember(lookup, minute) { lookup?.invoke(minute) }
                    PreviewCard(
                        state = previewState,
                        options = options,
                        motionSettings = s,
                        // One animated sky at a time: the card rests while the sheet or the full screen sky is up.
                        motionVisible = detailId == null && !fullScreen,
                        shootingStarTimer = vm.headerShootingStars,
                        minutes = minutes,
                        shownMinutes = shownTime.hour * 60 + shownTime.minute,
                        shownTime = shownTime,
                        short = short,
                        moonEvent = moonEvent,
                        skyEvent = skyEvent?.let { skyEventLabel(it, date) },
                        skyEventDetail = skyEvent?.let { skyEventDetail(it) },
                        onOpenCalendar = onOpenCalendar,
                        autoPlace = if (s.schedule == ScheduleKind.SUN && !s.fixed) placeLabel(s, cityOnly = true) else null,
                        placeIsAuto = s.placeAuto,
                        onChangePlace = onOpenSun,
                        isNow = isNow,
                        demoRunning = demoMinutes != null,
                        // In Pinned mode the sky never changes: nothing to watch.
                        canDemo = canDemo && !s.fixed,
                        animations = canDemo,
                        onDemo = ::playDay,
                        onOpenFullScreen = {
                            controlsShown = true
                            fullScreen = true
                        },
                        onMinutes = {
                            stopDemo()
                            preview = it
                        },
                        onNow = {
                            stopDemo()
                            preview = null
                        },
                    )
                }
                if (applied.any) {
                    item(span = { GridItemSpan(maxLineSpan) }) { AppliedRow(applied, onChange = ::launchPicker, wide = wide) }
                }
                if (showLockAlsoNotice(lockAlsoPending, applied)) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        LockAlsoNotice(
                            onChoose = { lockDialog = true },
                            onDismiss = vm::dismissLockAlsoNotice,
                            enabled = !lockApplying,
                            wide = wide,
                        )
                    }
                }
                item(span = { GridItemSpan(maxLineSpan) }) {
                    ModeRow(vm, s, onClick = onOpenMode)
                }
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Column(Modifier.padding(start = 4.dp, top = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(stringResource(R.string.home_section_skies), style = MaterialTheme.typography.titleMedium)
                        // Said once, here, so no tile has to explain what its time is. Pinned: the skies do not blend, so not said.
                        if (!s.fixed) {
                            Text(
                                stringResource(R.string.home_skies_hint),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        // The tiles open the detail, where a sky can be pinned or its image kept; nothing on a tile says so.
                        Text(
                            stringResource(R.string.home_skies_tap_hint),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                items(palette.skies, key = { it.id }) { sky ->
                    val active = nowState.dominant.id == sky.id
                    val tile = grid.tiles.getValue(sky.id)
                    val event = tile.time
                    val label = event?.let {
                        if (active) formatMinutes(it.minutes) else formatEventTime(it, date, showToday)
                    }
                    val spokenLabel = label?.let {
                        if (!active && !showToday && event.date == date) stringResource(R.string.time_today, it) else it
                    }
                    SkyTile(
                        sky = sky,
                        state = tile.state,
                        options = options,
                        time = tileTime(sky, label, s, active, skippedWithoutDate, tile.clockGap),
                        description = tileDescription(sky, spokenLabel, s, active, skippedWithoutDate, tile.clockGap),
                        active = active,
                        ratio = tileRatio,
                        onClick = { detailId = sky.id },
                    )
                }
            }
        }
        if (fullScreen) {
            FullScreenSky(
                state = previewState,
                options = options,
                motionSettings = s,
                shootingStarTimer = vm.headerShootingStars,
                minutes = minutes,
                time = formatMinutes(shownTime.hour * 60 + shownTime.minute),
                controlsShown = controlsShown,
                onToggleControls = { controlsShown = !controlsShown },
                isNow = isNow,
                demoRunning = demoMinutes != null,
                canDemo = canDemo && !s.fixed,
                animations = canDemo,
                onMinutes = {
                    stopDemo()
                    preview = it
                },
                onDemo = ::playDay,
                onNow = {
                    stopDemo()
                    preview = null
                },
                onClose = { fullScreen = false },
            )
        }
    }

    if (lockDialog) {
        // The same still-sky flow as Settings: a generic image of the chosen sky goes on the lock screen only.
        LockSkyDialog(
            vm = vm,
            selectedId = s.lockSkyId,
            onApply = { skyId ->
                lockDialog = false
                vm.applyLockStill(context, s, skyId) { result -> show(Notice(resources.getString(lockStillMessage(result)))) }
            },
            onDismiss = { lockDialog = false },
        )
    }

    detailId?.let { id ->
        palette[id]?.let { sky ->
            SkyDetailSheet(
                vm = vm,
                sky = sky,
                settings = s,
                preview = grid.tiles.getValue(sky.id),
                date = date,
                onDismiss = { detailId = null },
                onMessage = ::show,
                active = nowState.dominant.id == sky.id,
                showToday = showToday,
                skippedWithoutDate = skippedWithoutDate,
            )
        }
    }
}

private class MoonEventSearch(private val from: Instant, val event: MoonPhase.Event?) {
    fun covers(instant: Instant): Boolean =
        instant == from || (instant > from && event != null && instant < event.at)
}

/**
 * The render options for these settings. [RenderOptions] has no equality of its own, so the key is the settings
 * themselves: any switch (OLED night, sky events, ...) gives the card and the grid a fresh one.
 */
@Composable
internal fun rememberRenderOptions(s: AppSettings): RenderOptions = remember(s) { s.renderOptions() }

/**
 * "Tomorrow: winter solstice": a quiet line under the moon, with a small mark so it reads as news, not as a moon fact.
 * It opens the sky calendar; the small chevron says so, and the row keeps a 48 dp touch target.
 */
@Composable
private fun SkyEventLine(text: String, detail: String? = null, onOpen: () -> Unit) {
    val open = stringResource(R.string.calendar_open_cd)
    Row(
        Modifier
            .heightIn(min = 48.dp)
            .clip(MaterialTheme.shapes.large)
            .clickable(onClickLabel = open, role = Role.Button, onClick = onOpen),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            Icons.Filled.AutoAwesome,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(16.dp).align(Alignment.Top).padding(top = 2.dp),
        )
        Column(Modifier.weight(1f).padding(vertical = 4.dp)) {
            Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (detail != null) Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Icon(
            Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp),
        )
    }
}

@Composable
internal fun rememberNextMoonEvent(
    instant: Instant,
    latitude: Double?,
    longitude: Double?,
    show: Boolean,
    find: (Instant, Double, Double, () -> Unit) -> MoonPhase.Event? = MoonPhase::nextEvent,
): MoonPhase.Event? {
    if (!show || latitude == null || longitude == null) return null
    var search by remember(latitude, longitude) { mutableStateOf<MoonEventSearch?>(null) }
    val valid = search?.takeIf { it.covers(instant) }
    LaunchedEffect(instant, latitude, longitude) {
        if (valid == null) {
            val event = withContext(Dispatchers.Default) {
                find(instant, latitude, longitude) { coroutineContext.ensureActive() }
            }
            search = MoonEventSearch(instant, event)
        }
    }
    return valid?.event
}

@Composable
private fun tileTime(
    sky: Sky, label: String?, s: AppSettings, active: Boolean, skippedWithoutDate: Boolean, clockGap: Boolean,
): String {
    if (s.fixed) {
        return if (s.fixedSkyId == sky.id) stringResource(R.string.mode_fixed) else formatMinutes(sky.minutes)
    }
    return label ?: stringResource(
        when {
            active -> R.string.no_time
            clockGap -> R.string.no_time_today
            skippedWithoutDate -> R.string.skipped
            else -> R.string.skipped_today
        },
    )
}

/** A tile announces its sky, schedule and current status. */
@Composable
private fun tileDescription(
    sky: Sky, label: String?, s: AppSettings, active: Boolean, skippedWithoutDate: Boolean, clockGap: Boolean = false,
): String {
    val name = skyName(sky)
    if (s.fixed) {
        return if (s.fixedSkyId == sky.id) stringResource(R.string.home_sky_desc_pinned, name)
        else stringResource(R.string.home_sky_desc_normally, name, formatMinutes(sky.minutes))
    }
    if (label == null) {
        return stringResource(
            when {
                active -> R.string.home_sky_desc_no_time_active
                clockGap -> R.string.home_sky_desc_no_time
                skippedWithoutDate -> R.string.home_sky_desc_skipped_without_date
                else -> R.string.home_sky_desc_skipped
            },
            name,
        )
    }
    return stringResource(if (active) R.string.home_sky_desc_active else R.string.home_sky_desc_time, name, label)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PreviewCard(
    state: SkyState,
    options: RenderOptions,
    motionSettings: AppSettings,
    motionVisible: Boolean,
    shootingStarTimer: ShootingStarTimer,
    minutes: Double,
    shownMinutes: Int,
    shownTime: ZonedDateTime,
    short: Boolean,
    moonEvent: MoonPhase.Event?,
    skyEvent: String?,
    skyEventDetail: String? = null,
    onOpenCalendar: () -> Unit = {},
    autoPlace: String?,
    placeIsAuto: Boolean,
    onChangePlace: () -> Unit,
    isNow: Boolean,
    demoRunning: Boolean,
    canDemo: Boolean,
    animations: Boolean,
    onDemo: () -> Unit,
    onMinutes: (Float) -> Unit,
    onNow: () -> Unit,
    onOpenFullScreen: () -> Unit = {},
) {
    val time = formatMinutes(shownMinutes)
    val name = skyName(state.dominant)
    val sliderInteractions = remember { MutableInteractionSource() }
    val sliderDragging by sliderInteractions.collectIsDraggedAsState()
    // The little phone is 112 dp wide (242 tall); in a window shorter than that card it is capped by height instead.
    val phoneRatio = 9f / 19.5f
    val phoneSize = if (short) Modifier.height(SHORT_PHONE_HEIGHT).width(SHORT_PHONE_HEIGHT * phoneRatio)
    else Modifier.width(112.dp).aspectRatio(phoneRatio)
    Card(Modifier.fillMaxWidth()) {
        // The facts beside the little phone grow with the font size; the slider sits under both, full width.
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            // While the preview is off «now», the row never gets shorter: other lines of the facts column come and go
            // as the hour moves (the next moonrise is searched again for each new hour, a sky name or its blend may
            // wrap), and with a big font the column sets the row's height, so the slider would follow them.
            val rowFloor = remember(LocalDensity.current) { HeightFloor() }
            Row(Modifier.keepHeight(rowFloor, !isNow), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                // The little phone opens the same sky full screen; the corner mark says so for those who see it.
                Box(
                    phoneSize
                        .clip(RoundedCornerShape(20.dp))
                        .clickable(
                            onClickLabel = stringResource(R.string.home_preview_fullscreen),
                            role = Role.Button,
                            onClick = onOpenFullScreen,
                        ),
                ) {
                    SkyCanvas(
                        state, options,
                        Modifier.fillMaxSize().semantics { contentDescription = name },
                        motionSettings = motionSettings,
                        motionVisible = motionVisible,
                        allowShootingStars = !sliderDragging && !demoRunning,
                        shootingStarTimer = shootingStarTimer,
                    )
                    FullScreenMark(Modifier.align(Alignment.BottomEnd).padding(6.dp))
                }
                Column(Modifier.weight(1f)) {
                    Text(time, style = MaterialTheme.typography.displayMedium)
                    SkyTitle(state)
                    if (options.sunMoon) {
                        Text(
                            moonLine(state.moon),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 2.dp),
                        )
                        moonEvent?.let {
                            Text(
                                moonEventLabel(it, shownTime),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    if (skyEvent != null) SkyEventLine(skyEvent, skyEventDetail, onOpenCalendar)
                    if (autoPlace != null) AutoPlaceLine(autoPlace, onChangePlace, Modifier.offset(x = (-8).dp), auto = placeIsAuto)
                    PreviewHint(time, shown = !isNow && !demoRunning)
                }
            }
            PreviewSlider(minutes, time, demoRunning, sliderInteractions, onMinutes)
            PreviewActions(isNow = isNow, canDemo = canDemo, animations = animations, onDemo = onDemo, onNow = onNow)
        }
    }
}

/**
 * The sky's name, or «A → B» while two skies blend (TalkBack hears «From A to B»). The card and the full screen sky
 * say it the same way.
 */
@Composable
internal fun SkyTitle(state: SkyState, modifier: Modifier = Modifier) {
    val name = skyName(state.dominant)
    val blending = state.a !== state.b
    val from = skyName(state.a)
    val to = skyName(state.b)
    val transitionDescription = if (blending) stringResource(R.string.sky_transition_cd, from, to) else name
    Text(
        if (blending) "$from → $to" else name,
        style = MaterialTheme.typography.titleMedium,
        modifier = if (blending) modifier.clearAndSetSemantics { contentDescription = transitionDescription } else modifier,
    )
}

/**
 * The 24 h slider with its hour marks, under the card's little phone and in the full screen sky. [interactions] tells
 * the caller when a finger is on it (shooting stars wait).
 */
@Composable
internal fun PreviewSlider(
    minutes: Double,
    time: String,
    demoRunning: Boolean,
    interactions: MutableInteractionSource,
    onMinutes: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    val slider = stringResource(R.string.home_preview_slider)
    // While the day runs the hour changes every frame: TalkBack gets one steady state, then the hour again.
    val sliderState = if (demoRunning) stringResource(R.string.home_watch_day) else time
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Slider(
            value = minutes.toFloat().coerceIn(0f, 1439f),
            onValueChange = onMinutes,
            interactionSource = interactions,
            valueRange = 0f..1439f,
            modifier = Modifier.semantics {
                contentDescription = slider
                stateDescription = sliderState
            },
        )
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            // Five marks side by side no longer fit with a big font («12 AM6 AM12 PM»): the ends and the middle say enough.
            val step = if (LocalDensity.current.fontScale >= 1.5f) 720 else 360
            for (mark in 0..1440 step step) {
                Text(sliderTimeMark(mark), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** What [keepHeight] remembers: the row's last height and the width it was measured at. */
private class HeightFloor {
    var width = -1
    var height = 0
}

/**
 * Lays the content out at its own height, but while [active] never shorter than it already was, so what is placed
 * below it stays where it is. Inactive, it just follows the content (and remembers its height for the next time).
 * Not state: the layout pass reads and writes it, and nothing needs to recompose.
 */
private fun Modifier.keepHeight(floor: HeightFloor, active: Boolean): Modifier = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints)
    if (floor.width != constraints.maxWidth) floor.height = 0
    floor.width = constraints.maxWidth
    val height = if (active) maxOf(floor.height, placeable.height).coerceAtMost(constraints.maxHeight) else placeable.height
    floor.height = height
    layout(placeable.width, height) { placeable.placeRelative(0, 0) }
}

/**
 * «Preview for 05:17. Your phone's clock stays the same.» beside the little phone. Its room is always kept, shown or
 * not: the facts column sets the height of the card whenever it is taller than the phone (big fonts, a small
 * window), so a hint that came and went would push the slider, the hour marks and the buttons down under the
 * finger that is dragging. A hidden hint is not composed at all, so TalkBack never reads it. The room is the
 * tallest of the hint written with each digit in every place (00:00 … 99:99, morning and afternoon): some system
 * fonts ignore tabular figures, so «16:28» can be wider than «10:08» and wrap to one more line.
 */
@Composable
private fun PreviewHint(time: String, shown: Boolean) {
    // Tabular figures where the font has them: every hour is then as wide as the next.
    val style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum")
    val sizing = HINT_SIZING_MINUTES.map { formatMinutes(it) }
    Box(Modifier.padding(top = 4.dp)) {
        for (base in sizing) {
            for (digit in '0'..'9') {
                Text(
                    stringResource(R.string.home_preview_hint, base.map { if (it.isDigit()) digit else it }.joinToString("")),
                    style = style,
                    modifier = Modifier.alpha(0f).clearAndSetSemantics { },
                )
            }
        }
        if (shown) {
            Text(
                stringResource(R.string.home_preview_hint, time),
                style = style,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * The buttons under the preview slider. «Current time» takes room only while there is somewhere to go back to: on
 * «now» (and in Fixed mode, where the day button is not there either) the row is as short as its one button, or
 * empty, so the card has no dead band at the bottom. When the slider leaves «now» the button grows in (height and
 * fade). It is always the last in the flow, so the day button, the slider and everything above stay where they
 * are, also when it wraps to a line of its own on a narrow screen or a big font: the card only gets longer at its
 * foot, away from the finger that drags the slider. Gone, it is also gone for touch, focus and TalkBack.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PreviewActions(
    isNow: Boolean,
    canDemo: Boolean,
    onDemo: () -> Unit,
    onNow: () -> Unit,
    modifier: Modifier = Modifier,
    animations: Boolean = canDemo,
) {
    // With the system animations off it just switches.
    val enter = if (animations) fadeIn(tween(180)) + expandVertically(tween(220)) else EnterTransition.None
    val exit = if (animations) fadeOut(tween(120)) + shrinkVertically(tween(180)) else ExitTransition.None
    FlowRow(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        // Not shown in Fixed mode or with the system animations off: there would be nothing to watch.
        if (canDemo) {
            TextButton(onClick = onDemo) {
                Icon(Icons.Filled.Replay, contentDescription = null)
                Text(stringResource(R.string.home_watch_day), modifier = Modifier.padding(start = 8.dp))
            }
        }
        AnimatedVisibility(visible = !isNow, enter = enter, exit = exit) {
            FilledTonalButton(onClick = onNow) {
                Icon(Icons.Filled.Schedule, contentDescription = null)
                Text(stringResource(R.string.now), modifier = Modifier.padding(start = 8.dp))
            }
        }
    }
}

@Composable
private fun moonLine(look: MoonLook): String {
    val name = when (MoonPhase.nameOf(look)) {
        PhaseName.NEW -> R.string.moon_new
        PhaseName.WAXING_CRESCENT -> R.string.moon_waxing_crescent
        PhaseName.FIRST_QUARTER -> R.string.moon_first_quarter
        PhaseName.WAXING_GIBBOUS -> R.string.moon_waxing_gibbous
        PhaseName.FULL -> R.string.moon_full
        PhaseName.WANING_GIBBOUS -> R.string.moon_waning_gibbous
        PhaseName.LAST_QUARTER -> R.string.moon_last_quarter
        PhaseName.WANING_CRESCENT -> R.string.moon_waning_crescent
    }
    return stringResource(R.string.home_moon_line, stringResource(name), Math.round(look.illumination * 100f))
}

@Composable
internal fun AppliedRow(applied: AppliedState, onChange: () -> Unit, wide: Boolean = false) {
    if (!applied.any) {
        // Not applied (or not known): this row is the way in, so the button says what it does (the same words
        // and icon as the welcome screen) and there is no second one.
        val title = if (applied.known) R.string.home_applied_none else R.string.home_applied_unknown
        val hint = if (applied.known) R.string.home_applied_none_hint else R.string.home_applied_unknown_hint
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
            modifier = Modifier.fillMaxWidth(),
        ) {
            if (wide) {
                // Wide window: the button sits beside the words instead of under them, so the row stays short.
                Row(
                    Modifier.padding(16.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Filled.Wallpaper, contentDescription = null)
                    AppliedNoneText(title, hint, Modifier.weight(1f))
                    SetWallpaperButton(onChange)
                }
            } else {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Wallpaper, contentDescription = null)
                        AppliedNoneText(title, hint)
                    }
                    SetWallpaperButton(onChange, Modifier.fillMaxWidth())
                }
            }
        }
        return
    }
    val headline = when {
        applied.home && applied.lock -> R.string.home_applied_both
        applied.home -> R.string.home_applied_home
        else -> R.string.home_applied_lock
    }
    // Icon and words first, the action under them (aligned right): a long title never fights the button for width.
    Card(
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        modifier = Modifier.fillMaxWidth(),
    ) {
        if (wide) {
            Row(
                Modifier.padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Filled.Wallpaper, contentDescription = null)
                Text(stringResource(headline), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                TextButton(onClick = onChange) { Text(stringResource(R.string.home_applied_change)) }
            }
        } else {
            Column(Modifier.padding(start = 16.dp, end = 8.dp, top = 16.dp, bottom = 4.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Wallpaper, contentDescription = null)
                    Text(stringResource(headline), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                }
                Box(Modifier.align(Alignment.End)) {
                    TextButton(onClick = onChange) { Text(stringResource(R.string.home_applied_change)) }
                }
            }
        }
    }
}

/**
 * "Your phone also put it on the lock screen": said once under the status row when the lock screen came along with a
 * home-screen apply. Calm, dismissible, with one way out: a still image of another sky for the lock screen.
 */
@Composable
internal fun LockAlsoNotice(onChoose: () -> Unit, onDismiss: () -> Unit, enabled: Boolean = true, wide: Boolean = false) {
    Card(
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        modifier = Modifier.fillMaxWidth(),
    ) {
        val icon = @Composable { Icon(Icons.Filled.Lock, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant) }
        // Announced when it appears (the picker has just closed and nothing else on screen says it).
        val text = @Composable { modifier: Modifier ->
            Text(
                stringResource(R.string.home_lock_also),
                style = MaterialTheme.typography.bodyLarge,
                modifier = modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        val choose = @Composable {
            TextButton(onClick = onChoose, enabled = enabled) { Text(stringResource(R.string.home_lock_also_choose)) }
        }
        val dismiss = @Composable {
            IconButton(onClick = onDismiss) {
                Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.home_lock_also_dismiss))
            }
        }
        if (wide) {
            Row(
                Modifier.padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                icon()
                text(Modifier.weight(1f))
                choose()
                dismiss()
            }
        } else {
            Column(Modifier.padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    icon()
                    text(Modifier.weight(1f))
                    dismiss()
                }
                Box(Modifier.align(Alignment.End).padding(end = 4.dp)) { choose() }
            }
        }
    }
}

@Composable
private fun SetWallpaperButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    Button(onClick = onClick, modifier = modifier) {
        Icon(Icons.Filled.Wallpaper, contentDescription = null)
        Text(stringResource(R.string.home_set_wallpaper), modifier = Modifier.padding(start = 8.dp))
    }
}

/** Mode Pinned, said on Home: the sky does not change on purpose, and one tap puts it back. */
@Composable
private fun PinnedStrip(skyName: String, onBack: () -> Unit, wide: Boolean) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
        modifier = Modifier.fillMaxWidth(),
    ) {
        val text = @Composable { modifier: Modifier ->
            Text(
                stringResource(R.string.home_pinned_strip, skyName),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = modifier,
            )
        }
        val button = @Composable {
            TextButton(onClick = onBack) { Text(stringResource(R.string.home_pinned_back)) }
        }
        if (wide) {
            Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.PushPin, contentDescription = null, tint = MaterialTheme.colorScheme.onSecondaryContainer)
                text(Modifier.weight(1f))
                button()
            }
        } else {
            Column(Modifier.padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 4.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.PushPin, contentDescription = null, tint = MaterialTheme.colorScheme.onSecondaryContainer)
                    text(Modifier.weight(1f))
                }
                Box(Modifier.align(Alignment.End)) { button() }
            }
        }
    }
}

@Composable
private fun AppliedNoneText(title: Int, hint: Int, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(stringResource(title), style = MaterialTheme.typography.titleMedium)
        Text(
            stringResource(hint),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun ModeRow(vm: SkyViewModel, s: AppSettings, onClick: () -> Unit) {
    val summary = if (s.fixed) {
        val name = vm.palette[s.fixedSkyId]?.let { skyName(it) } ?: stringResource(R.string.sky_unknown)
        stringResource(R.string.home_mode_fixed, name)
    } else {
        val kind = when (s.schedule) {
            ScheduleKind.ORIGINAL -> stringResource(R.string.mode_schedule_original)
            ScheduleKind.SUN -> stringResource(R.string.sun_title)
            ScheduleKind.CUSTOM -> stringResource(R.string.mode_schedule_custom)
        }
        stringResource(R.string.home_mode_auto, kind)
    }
    ListItem(
        modifier = Modifier.clip(MaterialTheme.shapes.large).clickable(onClick = onClick),
        colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        leadingContent = { Icon(Icons.Filled.Schedule, contentDescription = null) },
        headlineContent = { Text(stringResource(R.string.mode_title)) },
        supportingContent = { Text(summary) },
        trailingContent = { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null) },
    )
}

@Composable
private fun SkyTile(
    sky: Sky,
    state: SkyState,
    options: RenderOptions,
    time: String,
    description: String,
    active: Boolean,
    ratio: Float,
    onClick: () -> Unit,
) {
    val name = skyName(sky)
    val label = if (active) stringResource(R.string.home_sky_time_active, time) else time
    Card(
        onClick = onClick,
        border = if (active) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        modifier = Modifier.semantics(mergeDescendants = true) { contentDescription = description },
    ) {
        SkyCanvas(state, options, Modifier.fillMaxWidth().aspectRatio(ratio))
        Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
            Text(name, style = MaterialTheme.typography.titleSmall)
            Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** "Done. Sky Hours is on your home screen." with, when it applies, what the system colors will do and a way to see it. */
internal fun welcomeNotice(resources: Resources, where: AppliedState, followColors: Boolean, onSee: () -> Unit): Notice {
    val base = when {
        where.home && where.lock -> R.string.welcome_done_both
        where.home -> R.string.welcome_done_home
        else -> R.string.welcome_done_lock
    }
    val message = buildString {
        append(resources.getString(base))
        if (followColors) append(' ').append(resources.getString(R.string.welcome_done_colors))
    }
    // The lock screen cannot be opened from here: only the home screen gets "See it".
    return if (where.home) Notice(message, resources.getString(R.string.welcome_see), onSee) else Notice(message)
}

/** The launcher: the app goes to the background and the user sees the home screen. */
private fun showLauncher(context: Context) {
    val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { context.startActivity(home) }
}
