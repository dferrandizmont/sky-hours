package es.skyhours.app.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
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
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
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
import es.skyhours.app.sky.SkySchedule
import es.skyhours.app.sky.SkyState
import es.skyhours.app.sky.formatMinutes
import es.skyhours.app.wallpaper.AppliedState
import es.skyhours.app.wallpaper.WallpaperActions
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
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
fun HomeScreen(vm: SkyViewModel, onOpenSettings: () -> Unit, onOpenMode: () -> Unit, onOpenSun: () -> Unit) {
    val s = vm.settings.collectAsState().value ?: return
    val applied by vm.applied.collectAsState()
    val nowDt by rememberNow()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    // Landscape phones are only ~410 dp tall: there the title bar stays small and the page uses its width.
    val window = LocalConfiguration.current
    val wide = window.screenWidthDp >= WIDE_DP
    val short = window.screenHeightDp < SHORT_DP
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
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { vm.refreshApplied() }

    var preview by rememberSaveable { mutableStateOf<Float?>(null) }
    var detailId by rememberSaveable { mutableStateOf<String?>(null) }

    // Date and zone are part of every key: a change of day, of time zone or of clock must recompute.
    val date = nowDt.toLocalDate()
    val zone = nowDt.zone
    val config = s.toConfig()
    val anchors = remember(config, date, zone) { vm.anchors(s, date, zone) }
    val nowMinutes = nowDt.hour * 60.0 + nowDt.minute
    val minutes = preview?.toDouble() ?: nowMinutes
    val palette = vm.palette
    val now = nowDt.toInstant()
    val shownInstant = if (preview == null) now else SkySchedule.civilInstant(date, zone, minutes)
    val nowState = remember(s, now, zone) { vm.stateAt(s, now, zone) }
    val effective = remember(anchors, s.fixed) { SkySchedule.effectiveTimes(anchors, s.fixed) }
    val options = s.renderOptions()

    fun launchPicker() = picker.launch(WallpaperActions.pickerIntent(context))

    Scaffold(
        modifier = Modifier.nestedScroll(scroll.nestedScrollConnection),
        topBar = {
            val title = @Composable { Text(stringResource(R.string.home_title)) }
            val actions: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit = {
                IconButton(onClick = onOpenSettings) {
                    Icon(Icons.Filled.Settings, contentDescription = stringResource(R.string.action_settings))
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
            item(span = { GridItemSpan(maxLineSpan) }) {
                val previewState = if (preview == null) nowState else remember(s, shownInstant, zone) {
                    vm.stateAt(s, shownInstant, zone)
                }
                val moonEvent = rememberNextMoonEvent(shownInstant, s.latitude, s.longitude, options.sunMoon)
                val shownTime = shownInstant.atZone(zone)
                PreviewCard(
                    state = previewState,
                    options = options,
                    minutes = minutes,
                    shownMinutes = shownTime.hour * 60 + shownTime.minute,
                    zone = zone,
                    short = short,
                    moonEvent = moonEvent,
                    autoPlace = if (s.placeAuto && s.schedule == ScheduleKind.SUN && !s.fixed) placeLabel(s) else null,
                    onChangePlace = onOpenSun,
                    isNow = preview == null,
                    onMinutes = { preview = it },
                    onNow = { preview = null },
                )
            }
            item(span = { GridItemSpan(maxLineSpan) }) { AppliedRow(applied, onChange = ::launchPicker, wide = wide) }
            item(span = { GridItemSpan(maxLineSpan) }) {
                ModeRow(vm, s, onClick = onOpenMode)
            }
            item(span = { GridItemSpan(maxLineSpan) }) {
                Text(
                    stringResource(R.string.home_section_skies),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(start = 4.dp, top = 8.dp),
                )
            }
            items(palette.skies, key = { it.id }) { sky ->
                val active = nowState.dominant.id == sky.id
                SkyTile(
                    sky = sky,
                    state = vm.fixedState(sky),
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
                onMessage = { msg -> scope.launch { snackbar.showSnackbar(msg) } },
            )
        }
    }
}

private class MoonEventSearch(private val from: Instant, val event: MoonPhase.Event?) {
    fun covers(instant: Instant): Boolean =
        instant == from || (instant > from && event != null && instant < event.at)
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

@Composable
private fun PreviewCard(
    state: SkyState,
    options: RenderOptions,
    minutes: Double,
    shownMinutes: Int,
    zone: ZoneId,
    short: Boolean,
    moonEvent: MoonPhase.Event?,
    autoPlace: String?,
    onChangePlace: () -> Unit,
    isNow: Boolean,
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
                )
                Column(Modifier.weight(1f)) {
                    Text(time, style = MaterialTheme.typography.displayMedium)
                    // While two skies blend, say which; otherwise the sky's name.
                    Text(
                        if (state.a !== state.b) "${skyName(state.a)} → ${skyName(state.b)}" else name,
                        style = MaterialTheme.typography.titleMedium,
                    )
                    if (options.sunMoon) {
                        Text(
                            moonLine(state.moon),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 2.dp),
                        )
                        moonEvent?.let {
                            val at = formatMinutes(it.at.atZone(zone).let { z -> z.hour * 60 + z.minute })
                            Text(
                                stringResource(if (it.rising) R.string.moon_rises else R.string.moon_sets, at),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    if (autoPlace != null) AutoPlaceLine(autoPlace, onChangePlace, Modifier.offset(x = (-8).dp))
                    if (!isNow) {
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
            Slider(
                value = minutes.toFloat().coerceIn(0f, 1439f),
                onValueChange = onMinutes,
                valueRange = 0f..1439f,
                modifier = Modifier.semantics {
                    contentDescription = slider
                    stateDescription = time
                },
            )
            Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                for (label in listOf("00", "06", "12", "18", "24")) {
                    Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            // Hidden until the slider moves: nothing to go back to before that.
            AnimatedVisibility(visible = !isNow) {
                FilledTonalButton(onClick = onNow, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Filled.Schedule, contentDescription = null)
                    Text(stringResource(R.string.now), modifier = Modifier.padding(start = 8.dp))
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
        // Not applied (or not known): this row is the way in, so the button says what it does and there is no second one.
        val title = if (applied.known) R.string.home_applied_none else R.string.home_applied_unknown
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
                    AppliedNoneText(title, Modifier.weight(1f))
                    Button(onClick = onChange) { Text(stringResource(R.string.action_open_picker)) }
                }
            } else {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Wallpaper, contentDescription = null)
                        AppliedNoneText(title)
                    }
                    Button(onClick = onChange, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.action_open_picker))
                    }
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
    ListItem(
        modifier = Modifier.clip(MaterialTheme.shapes.large),
        colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        leadingContent = { Icon(Icons.Filled.Wallpaper, contentDescription = null) },
        headlineContent = { Text(stringResource(headline)) },
        trailingContent = { TextButton(onClick = onChange) { Text(stringResource(R.string.action_change)) } },
    )
}

@Composable
private fun AppliedNoneText(title: Int, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(stringResource(title), style = MaterialTheme.typography.titleMedium)
        Text(
            stringResource(R.string.home_applied_none_hint),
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
            ScheduleKind.SUN -> stringResource(R.string.mode_schedule_sun)
            ScheduleKind.CUSTOM -> stringResource(R.string.mode_schedule_custom)
        }
        stringResource(R.string.home_mode_auto, kind)
    }
    ListItem(
        modifier = Modifier.clip(MaterialTheme.shapes.large).clickable(onClick = onClick),
        colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        leadingContent = { Icon(Icons.Filled.Schedule, contentDescription = null) },
        headlineContent = { Text(stringResource(R.string.home_mode_title)) },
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
