package es.skyhours.app.ui

import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.Wallpaper
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import es.skyhours.app.R
import es.skyhours.app.sky.SkySchedule
import es.skyhours.app.wallpaper.AppliedState
import es.skyhours.app.wallpaper.WallpaperActions
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** What the welcome screen does when the user comes back from Android's wallpaper screen. */
internal enum class OnboardingOutcome {
    /** Sky Hours is on a screen: go on to Home and say where. */
    APPLIED,
    /** Android answered and it is not set (the user backed out): stay here and say so. */
    NOT_APPLIED,
    /** Android would not say: go on to Home, whose first card says it could not check. */
    UNKNOWN,
}

internal fun onboardingOutcome(applied: AppliedState): OnboardingOutcome = when {
    applied.any -> OnboardingOutcome.APPLIED
    applied.known -> OnboardingOutcome.NOT_APPLIED
    else -> OnboardingOutcome.UNKNOWN
}

/**
 * First run: today's sky, full screen, one button. No permission is asked here. The sky runs through
 * the 24 hours once when the screen opens (and again on request), so the first minute already shows
 * what the app does.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun OnboardingScreen(vm: SkyViewModel, onDone: () -> Unit) {
    val s = vm.settings.collectAsState().value ?: return
    val now by rememberNow()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var notApplied by rememberSaveable { mutableStateOf(false) }
    // Waiting for Android to say whether the wallpaper got set: survives a rotation and keeps watching `vm.applied`.
    var awaiting by rememberSaveable { mutableStateOf(false) }
    val applied by vm.applied.collectAsState()

    // The minute of the day on screen while the demo runs; null = the real hour.
    var demoMinutes by remember { mutableStateOf<Double?>(null) }
    var demoJob by remember { mutableStateOf<Job?>(null) }
    var autoPlayed by rememberSaveable { mutableStateOf(false) }
    // Read again when the screen comes back: the system animation setting may have changed meanwhile.
    var canReplay by remember { mutableStateOf(animationsEnabled(context)) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { canReplay = animationsEnabled(context) }
    fun stopDemo() {
        demoJob?.cancel()
        demoJob = null
        demoMinutes = null
    }

    fun playDay() {
        if (!animationsEnabled(context)) return
        demoJob?.cancel()
        val start = now.hour * 60.0 + now.minute + now.second / 60.0
        demoJob = scope.launch {
            playDayDemo(start) { demoMinutes = it }
            demoMinutes = null // ran to the end: back on the real hour (a replay in between keeps going)
        }
    }
    LaunchedEffect(Unit) {
        // Only the first time: a rotation must not run the day again.
        if (!autoPlayed) {
            autoPlayed = true
            playDay()
        }
    }

    val shownMinutes = demoMinutes
    val state = if (shownMinutes == null) {
        vm.stateAt(s, now.toInstant(), now.zone)
    } else {
        vm.stateAt(s, SkySchedule.civilInstant(now.toLocalDate(), now.zone, shownMinutes), now.zone)
    }

    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        // Back from Android's screen: it answers a moment later, so the answer is awaited (and watched) below.
        notApplied = false
        awaiting = true
    }
    LaunchedEffect(awaiting) {
        if (!awaiting) return@LaunchedEffect
        vm.refreshApplied()
        delay(700)
        vm.refreshApplied()
        delay(300)
        // Still nothing after waiting: the user backed out.
        if (awaiting && onboardingOutcome(vm.applied.value) == OnboardingOutcome.NOT_APPLIED) {
            awaiting = false
            notApplied = true
        }
    }
    LaunchedEffect(awaiting, applied) {
        if (!awaiting) return@LaunchedEffect
        when (onboardingOutcome(applied)) {
            OnboardingOutcome.APPLIED -> {
                awaiting = false
                vm.announceApplied(applied)
                onDone()
            }
            OnboardingOutcome.UNKNOWN -> {
                awaiting = false
                onDone()
            }
            OnboardingOutcome.NOT_APPLIED -> Unit // the other effect decides after its wait
        }
    }

    // Status bar icons follow the sky's own light/dark hint.
    val activity = LocalActivity.current
    val view = LocalView.current
    DisposableEffect(state.dominant.darkText) {
        val window = activity?.window
        val controller = window?.let { WindowCompat.getInsetsController(it, view) }
        val before = controller?.isAppearanceLightStatusBars
        controller?.isAppearanceLightStatusBars = state.dominant.darkText
        onDispose { if (before != null) controller.isAppearanceLightStatusBars = before }
    }

    Box(Modifier.fillMaxSize()) {
        SkyCanvas(state, s.renderOptions(), Modifier.fillMaxSize())
        // The hour the sky is at while the day runs; a label for the eyes only.
        AnimatedVisibility(
            visible = shownMinutes != null,
            // Top left, under the clock: the sun and the moon sit right of centre and must not meet it.
            modifier = Modifier.align(Alignment.TopStart).statusBarsPadding().padding(start = 24.dp, top = 16.dp),
            enter = fadeIn(),
            exit = fadeOut(),
        ) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.88f),
                // A translucent colour has no matching "on" colour of its own: without this the text is black, also at night.
                contentColor = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.clearAndSetSemantics { },
            ) {
                Text(
                    formatMinutes((shownMinutes ?: 0.0).toInt()),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                )
            }
        }
        // The sky is the picture; the words sit on a Material surface so they never fight the sun.
        Surface(
            modifier = Modifier.align(Alignment.BottomCenter).widthIn(max = 560.dp).fillMaxWidth(),
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
        ) {
            Column(
                Modifier
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
                    // A landscape phone is short: the text scrolls instead of being cut.
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 24.dp, vertical = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(stringResource(R.string.onboarding_title), style = MaterialTheme.typography.headlineMedium)
                Text(
                    stringResource(R.string.onboarding_body),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (notApplied) {
                    // Back from Android's screen without applying: say it, and offer the same buttons again.
                    Text(
                        stringResource(R.string.onboarding_not_applied),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
                Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 4.dp)) {
                    Button(
                        onClick = {
                            // Marked now, not on return: Android's gear icon opens the app on its own and must not show this again.
                            vm.update { it.copy(onboarded = true) }
                            // A new attempt replaces the old one; the sky stops moving while Android's screen is up.
                            awaiting = false
                            notApplied = false
                            stopDemo()
                            WallpaperActions.openPicker(context) { launcher.launch(it) }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(Icons.Filled.Wallpaper, contentDescription = null)
                        Text(stringResource(R.string.home_set_wallpaper), modifier = Modifier.padding(start = 8.dp))
                    }
                    Text(
                        stringResource(R.string.onboarding_picker_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
                }
                FlowRow(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                ) {
                    if (canReplay) {
                        TextButton(onClick = ::playDay) {
                            Icon(Icons.Filled.Replay, contentDescription = null)
                            Text(stringResource(R.string.onboarding_watch_day), modifier = Modifier.padding(start = 8.dp))
                        }
                    }
                    TextButton(onClick = {
                        awaiting = false
                        stopDemo()
                        onDone()
                    }) {
                        Text(stringResource(R.string.onboarding_skip))
                    }
                }
            }
        }
    }
}
