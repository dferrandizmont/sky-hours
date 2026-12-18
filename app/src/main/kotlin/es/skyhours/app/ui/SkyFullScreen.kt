package es.skyhours.app.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import es.skyhours.app.R
import es.skyhours.app.data.AppSettings
import es.skyhours.app.sky.RenderOptions
import es.skyhours.app.sky.ShootingStarTimer
import es.skyhours.app.sky.SkyState

/** The panel never takes more than this share of the window's height: a landscape phone keeps most of its sky. */
private const val PANEL_MAX_HEIGHT_SHARE = 0.62f
private const val PANEL_MAX_HEIGHT_SHARE_SHORT = 0.5f

/**
 * The sky of the Home preview card, edge to edge. It is handed the card's own state (the hour, the demo, «now»), so
 * moving the slider here moves the card too and nothing is computed twice. One tap on the sky hides the controls and
 * shows them again; back or the close button leave. Only one sky animates at a time: while this one is composed the
 * card's is paused, and leaving it disposes the canvas, which hands back its live gradients.
 */
@Composable
internal fun FullScreenSky(
    state: SkyState,
    options: RenderOptions,
    motionSettings: AppSettings,
    shootingStarTimer: ShootingStarTimer,
    minutes: Double,
    time: String,
    controlsShown: Boolean,
    onToggleControls: () -> Unit,
    isNow: Boolean,
    demoRunning: Boolean,
    canDemo: Boolean,
    animations: Boolean,
    onMinutes: (Float) -> Unit,
    onDemo: () -> Unit,
    onNow: () -> Unit,
    onClose: () -> Unit,
) {
    BackHandler(onBack = onClose)
    SystemBarIcons(state.dominant.darkText, controlsShown)

    val name = skyName(state.dominant)
    val toggle = stringResource(if (controlsShown) R.string.sky_fullscreen_hide_controls else R.string.sky_fullscreen_show_controls)
    val interactions = remember { MutableInteractionSource() }
    val dragging by interactions.collectIsDraggedAsState()
    val enter = if (animations) fadeIn(tween(180)) else EnterTransition.None
    val exit = if (animations) fadeOut(tween(140)) else ExitTransition.None
    val windowHeight = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() }

    Box(Modifier.fillMaxSize()) {
        SkyCanvas(
            state, options,
            Modifier
                .fillMaxSize()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClickLabel = toggle,
                    role = Role.Button,
                    onClick = onToggleControls,
                )
                .semantics { contentDescription = name },
            motionSettings = motionSettings,
            allowShootingStars = !dragging && !demoRunning,
            shootingStarTimer = shootingStarTimer,
        )
        // Gone means gone: a hidden control is not composed, so touch, focus and TalkBack never reach it.
        AnimatedVisibility(
            visible = controlsShown,
            modifier = Modifier.align(Alignment.TopStart),
            enter = enter,
            exit = exit,
        ) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.88f),
                contentColor = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                    .padding(12.dp),
            ) {
                IconButton(onClick = onClose) {
                    Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.sky_fullscreen_close))
                }
            }
        }
        AnimatedVisibility(
            visible = controlsShown,
            modifier = Modifier.align(Alignment.BottomCenter).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)),
            enter = if (animations) enter + slideInVertically(tween(220)) { it / 3 } else EnterTransition.None,
            exit = if (animations) exit + slideOutVertically(tween(160)) { it / 3 } else ExitTransition.None,
        ) {
            // The sky is the picture; the words sit on a Material surface so they never fight the sun.
            Surface(
                modifier = Modifier.widthIn(max = 560.dp).fillMaxWidth(),
                shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                contentColor = MaterialTheme.colorScheme.onSurface,
            ) {
                Column(
                    Modifier
                        .heightIn(max = windowHeight * (if (windowHeight < 480.dp) PANEL_MAX_HEIGHT_SHARE_SHORT else PANEL_MAX_HEIGHT_SHARE))
                        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom))
                        // A landscape phone or a big font: the panel scrolls instead of being cut.
                        .verticalScroll(rememberScrollState())
                        .padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        // Tabular figures: the hour is as wide as the next, so the title beside it does not wrap differently while dragging.
                        Text(time, style = MaterialTheme.typography.headlineMedium.copy(fontFeatureSettings = "tnum"))
                        SkyTitle(state, Modifier.weight(1f))
                    }
                    PreviewSlider(minutes, time, demoRunning, interactions, onMinutes)
                    PreviewActions(isNow = isNow, canDemo = canDemo, animations = animations, onDemo = onDemo, onNow = onNow)
                }
            }
        }
    }
}

/** A small mark in the corner of the card's little phone: it opens the sky full screen. Decoration; the phone itself is the button. */
@Composable
internal fun FullScreenMark(modifier: Modifier = Modifier) {
    // A dark chip with a white glyph reads on any of the ten skies, the pale ones included.
    Box(
        modifier
            .size(28.dp)
            .clip(CircleShape)
            .background(Color.Black.copy(alpha = 0.45f))
            .clearAndSetSemantics { },
        contentAlignment = Alignment.Center,
    ) {
        Icon(Icons.Filled.Fullscreen, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
    }
}

/**
 * Status and navigation bar icons over the sky: the sky's own hint for the status bar (the clock sits on the sky);
 * the navigation bar sits on the panel while it is shown, so it follows the panel's brightness. Put back on leaving.
 */
@Composable
private fun SystemBarIcons(darkSkyText: Boolean, controlsShown: Boolean) {
    val activity = LocalActivity.current
    val view = LocalView.current
    val lightPanel = MaterialTheme.colorScheme.surfaceContainerLow.luminance() > 0.5f
    DisposableEffect(darkSkyText, controlsShown, lightPanel) {
        val window = activity?.window
        val controller = window?.let { WindowCompat.getInsetsController(it, view) }
        val statusBefore = controller?.isAppearanceLightStatusBars
        val navigationBefore = controller?.isAppearanceLightNavigationBars
        controller?.isAppearanceLightStatusBars = darkSkyText
        controller?.isAppearanceLightNavigationBars = if (controlsShown) lightPanel else darkSkyText
        onDispose {
            if (statusBefore != null) controller.isAppearanceLightStatusBars = statusBefore
            if (navigationBefore != null) controller.isAppearanceLightNavigationBars = navigationBefore
        }
    }
}
