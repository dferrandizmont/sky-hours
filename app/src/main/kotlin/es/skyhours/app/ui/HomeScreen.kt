package es.skyhours.app.ui

import android.content.Context
import android.content.Intent
import android.content.res.Resources
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    vm: SkyViewModel,
    onOpenSettings: () -> Unit,
    onOpenMode: () -> Unit,
    onOpenSun: () -> Unit,
    /** The day's event lookup for the line under the moon. */
    upcomingEvents: (AppSettings, LocalDate, ZoneId) -> (Instant) -> SkyEvents.Upcoming? = vm::upcomingEvents,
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

    // Only the hour the user chose with the slider survives a rotation; the hour the demo is passing through does not.
    var preview by rememberSaveable { mutableStateOf<Float?>(null) }
    var demoMinutes by remember { mutableStateOf<Double?>(null) }
    var detailId by rememberSaveable { mutableStateOf<String?>(null) }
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

    // Date and zone are part of every key: a change of day, of time zone or of clock must recompute.
    val date = nowDt.toLocalDate()
    val zone = nowDt.zone
    val config = s.toConfig()
    val anchors = remember(config, date, zone) { vm.anchors(s, date, zone) }
    val nowMinutes = nowDt.hour * 60.0 + nowDt.minute
    val minutes = demoMinutes ?: preview?.toDouble() ?: nowMinutes
    val isNow = demoMinutes == null && preview == null
    val palette = vm.palette
    val now = nowDt.toInstant()
    val shownInstant = if (isNow) now else SkySchedule.civilInstant(date, zone, minutes)
    val nowState = remember(s, now, zone) { vm.stateAt(s, now, zone) }
    val effective = remember(anchors, s.fixed) { SkySchedule.effectiveTimes(anchors, s.fixed) }
    val options = rememberRenderOptions(s)
    val eventLookup = remember(s.skyEvents, date, zone, s.latitude, s.longitude, upcomingEvents) {
        mutableStateOf<((Instant) -> SkyEvents.Upcoming?)?>(null)
    }

    fun launchPicker() = vm.openWallpaperPicker(context) { picker.launch(it) }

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

    Scaffold(
        modifier = Modifier.nestedScroll(scroll.nestedScrollConnection),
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
                        skyName = vm.palette[s.fixedSkyId]?.let { skyName(it) } ?: s.fixedSkyId,
                        onBack = { vm.update { it.backToAutomatic() } },
                        wide = wide,
                    )
                }
            }
            item(span = { GridItemSpan(maxLineSpan) }) {
                // Scrolled out of the list the card leaves composition: stop the demo with it.
                DisposableEffect(Unit) { onDispose { stopDemo() } }
                val previewState = if (isNow) nowState else remember(s, shownInstant, zone) {
                    vm.stateAt(s, shownInstant, zone)
                }
                val moonEvent = rememberNextMoonEvent(shownInstant, s.latitude, s.longitude, options.sunMoon)
                LaunchedEffect(eventLookup) {
                    if (s.skyEvents && eventLookup.value == null) {
                        eventLookup.value = withContext(Dispatchers.Default) { upcomingEvents(s, date, zone) }
                    }
                }
                val lookup = eventLookup.value
                val minute = now.truncatedTo(ChronoUnit.MINUTES)
                val skyEvent = remember(lookup, minute) { lookup?.invoke(minute) }
                val shownTime = shownInstant.atZone(zone)
                PreviewCard(
                    state = previewState,
                    options = options,
                    liveSky = s.liveSky && !s.fixed && detailId == null,
                    minutes = minutes,
                    shownMinutes = shownTime.hour * 60 + shownTime.minute,
                    shownTime = shownTime,
                    short = short,
                    moonEvent = moonEvent,
                    skyEvent = skyEvent?.let { skyEventLabel(it, date) },
                    autoPlace = if (s.schedule == ScheduleKind.SUN && !s.fixed) placeLabel(s) else null,
                    placeIsAuto = s.placeAuto,
                    onChangePlace = onOpenSun,
                    isNow = isNow,
                    demoRunning = demoMinutes != null,
                    // In Pinned mode the sky never changes: nothing to watch.
                    canDemo = canDemo && !s.fixed,
                    onDemo = ::playDay,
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
                SkyTile(
                    sky = sky,
                    state = remember(sky) { vm.fixedState(sky) },
                    options = options,
                    time = tileTime(sky, effective, s),
                    description = tileDescription(sky, effective, s, active),
                    active = active,
                    ratio = tileRatio,
                    onClick = { detailId = sky.id },
                )
            }
        }
    }

    detailId?.let { id ->
        palette[id]?.let { sky ->
            SkyDetailSheet(
                vm = vm,
                sky = sky,
                settings = s,
                effectiveMinutes = effective[sky.id],
                onDismiss = { detailId = null },
                onMessage = ::show,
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

/** "Tomorrow: winter solstice": a quiet line under the moon, with a small mark so it reads as news, not as a moon fact. */
@Composable
private fun SkyEventLine(text: String) {
    Row(Modifier.padding(top = 2.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Icon(
            Icons.Filled.AutoAwesome,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(top = 2.dp).size(16.dp),
        )
        Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
private fun tileTime(sky: Sky, effective: Map<String, Int>, s: AppSettings): String {
    if (s.fixed) {
        return if (s.fixedSkyId == sky.id) stringResource(R.string.mode_fixed) else formatMinutes(sky.minutes)
    }
    return effective[sky.id]?.let { formatMinutes(it) } ?: stringResource(R.string.skipped_today)
}

/** "Sunset Fire, today at 17:20, active": what a screen reader says for a tile (the picture says nothing). */
@Composable
private fun tileDescription(sky: Sky, effective: Map<String, Int>, s: AppSettings, active: Boolean): String {
    val name = skyName(sky)
    if (s.fixed) {
        return if (s.fixedSkyId == sky.id) stringResource(R.string.home_sky_desc_pinned, name)
        else stringResource(R.string.home_sky_desc_normally, name, formatMinutes(sky.minutes))
    }
    val m = effective[sky.id] ?: return stringResource(R.string.home_sky_desc_skipped, name)
    return if (active) stringResource(R.string.home_sky_desc_active, name, formatMinutes(m))
    else stringResource(R.string.home_sky_desc_time, name, formatMinutes(m))
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PreviewCard(
    state: SkyState,
    options: RenderOptions,
    liveSky: Boolean,
    minutes: Double,
    shownMinutes: Int,
    shownTime: ZonedDateTime,
    short: Boolean,
    moonEvent: MoonPhase.Event?,
    skyEvent: String?,
    autoPlace: String?,
    placeIsAuto: Boolean,
    onChangePlace: () -> Unit,
    isNow: Boolean,
    demoRunning: Boolean,
    canDemo: Boolean,
    onDemo: () -> Unit,
    onMinutes: (Float) -> Unit,
    onNow: () -> Unit,
) {
    val time = formatMinutes(shownMinutes)
    val name = skyName(state.dominant)
    // The little phone is 112 dp wide (242 tall); in a window shorter than that card it is capped by height instead.
    val phoneRatio = 9f / 19.5f
    val phoneSize = if (short) Modifier.height(SHORT_PHONE_HEIGHT).width(SHORT_PHONE_HEIGHT * phoneRatio)
    else Modifier.width(112.dp).aspectRatio(phoneRatio)
    Card(Modifier.fillMaxWidth()) {
        // The facts beside the little phone grow with the font size; the slider sits under both, full width.
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                SkyCanvas(
                    state, options,
                    phoneSize
                        .clip(RoundedCornerShape(20.dp))
                        .semantics { contentDescription = name },
                    liveSky = liveSky,
                )
                Column(Modifier.weight(1f)) {
                    Text(time, style = MaterialTheme.typography.displayMedium)
                    val blending = state.a !== state.b
                    val from = skyName(state.a)
                    val to = skyName(state.b)
                    val transitionDescription = if (blending) stringResource(R.string.sky_transition_cd, from, to) else name
                    // While two skies blend, say which; otherwise the sky's name.
                    Text(
                        if (blending) "$from → $to" else name,
                        style = MaterialTheme.typography.titleMedium,
                        modifier = if (blending) Modifier.clearAndSetSemantics { contentDescription = transitionDescription } else Modifier,
                    )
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
                    if (skyEvent != null) SkyEventLine(skyEvent)
                    if (autoPlace != null) AutoPlaceLine(autoPlace, onChangePlace, Modifier.offset(x = (-8).dp), auto = placeIsAuto)
                    if (!isNow && !demoRunning) {
                        Text(
                            stringResource(R.string.home_preview_hint, time),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                    }
                }
            }
            val slider = stringResource(R.string.home_preview_slider)
            // While the day runs the hour changes every frame: TalkBack gets one steady state, then the hour again.
            val sliderState = if (demoRunning) stringResource(R.string.home_watch_day) else time
            Slider(
                value = minutes.toFloat().coerceIn(0f, 1439f),
                onValueChange = onMinutes,
                valueRange = 0f..1439f,
                modifier = Modifier.semantics {
                    contentDescription = slider
                    stateDescription = sliderState
                },
            )
            Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                for (mark in 0..1440 step 360) {
                    Text(sliderTimeMark(mark), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                // Not shown with the system animations off: there would be nothing to see.
                if (canDemo) {
                    TextButton(onClick = onDemo) {
                        Icon(Icons.Filled.Replay, contentDescription = null)
                        Text(stringResource(R.string.home_watch_day), modifier = Modifier.padding(start = 8.dp))
                    }
                }
                // Hidden until the slider moves: nothing to go back to before that.
                AnimatedVisibility(visible = !isNow) {
                    FilledTonalButton(onClick = onNow) {
                        Icon(Icons.Filled.Schedule, contentDescription = null)
                        Text(stringResource(R.string.now), modifier = Modifier.padding(start = 8.dp))
                    }
                }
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
        stringResource(R.string.home_mode_fixed, vm.palette[s.fixedSkyId]?.let { skyName(it) } ?: s.fixedSkyId)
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
