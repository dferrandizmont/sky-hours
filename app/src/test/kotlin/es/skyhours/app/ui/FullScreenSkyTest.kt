package es.skyhours.app.ui

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.Density
import androidx.test.core.app.ApplicationProvider
import es.skyhours.app.R
import es.skyhours.app.SkyHoursApp
import es.skyhours.app.data.AppSettings
import es.skyhours.app.data.LockMode
import es.skyhours.app.sky.ScheduleKind
import es.skyhours.app.ui.theme.SkyHoursTheme
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The sky full screen opened from the Home preview thumbnail: it shows the card's own state (one slider, both ways),
 * one tap on the sky hides and shows its controls (and takes them away from TalkBack and focus), back closes, only
 * one sky animates at a time and nothing is kept once it is closed.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "en-rUS-w411dp-h900dp-port-xhdpi")
class FullScreenSkyTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val app get() = ApplicationProvider.getApplicationContext<Application>() as SkyHoursApp
    private val zone = ZoneId.systemDefault()
    private val clock = Clock.fixed(Instant.parse("2026-12-05T11:20:00Z"), zone)
    private val fontScale = mutableStateOf(1f)

    private fun str(id: Int) = rule.activity.getString(id)

    private fun start(settings: AppSettings = base(), manualClock: Boolean = false) {
        runBlocking { app.settings.update { settings } }
        // A living sky never lets Compose rest: the clock is then driven by hand.
        if (manualClock) rule.mainClock.autoAdvance = false
        lateinit var vm: SkyViewModel
        rule.setContent {
            vm = androidx.lifecycle.viewmodel.compose.viewModel()
            val d = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(d.density, fontScale.value), LocalSkyClock provides clock) {
                SkyHoursTheme { HomeScreen(vm, {}, {}, {}) }
            }
        }
        rule.waitUntil(5_000) { vm.settings.value != null }
        if (manualClock) frames() else rule.waitForIdle()
    }

    private fun base() = AppSettings(
        onboarded = true, schedule = ScheduleKind.SUN, latitude = 39.4699, longitude = -0.3763,
        placeName = "Valencia, Spain", placeAuto = true, placeZone = zone.id,
        lockMode = LockMode.STATIC, scheduleChosen = false,
    )

    private fun clickLabeled(label: String) = SemanticsMatcher("click label «$label»") {
        it.config.getOrNull(SemanticsActions.OnClick)?.label == label
    }

    /** The page under the full screen sky is hidden from accessibility (the test tree still holds it): what is left is what TalkBack gets. */
    private val reachable = SemanticsMatcher("not under a node hidden from accessibility") { node ->
        generateSequence(node) { it.parent }.none { it.config.contains(SemanticsProperties.HideFromAccessibility) }
    }
    private fun reachable(matcher: SemanticsMatcher) = rule.onAllNodes(matcher and reachable)
    private fun text(label: String) = reachable(hasText(label))

    private fun thumbnail() = reachable(clickLabeled(str(R.string.home_preview_fullscreen)))
    private fun sky() = reachable(
        clickLabeled(str(R.string.sky_fullscreen_hide_controls)) or clickLabeled(str(R.string.sky_fullscreen_show_controls)),
    )
    private fun closeButton() = reachable(hasContentDescription(str(R.string.sky_fullscreen_close)))
    private fun sliders() = reachable(hasContentDescription(str(R.string.home_preview_slider)))

    private fun open() {
        thumbnail().onFirst().performClick()
        rule.waitForIdle()
    }

    private fun pressBack() {
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()
    }

    private fun setHour(minute: Int, slider: SemanticsNodeInteraction) {
        slider.performSemanticsAction(SemanticsActions.SetProgress) { it(minute.toFloat()) }
        rule.waitForIdle()
    }

    private fun sliderState(slider: SemanticsNodeInteraction) =
        slider.fetchSemanticsNode().config[SemanticsProperties.StateDescription]

    private fun clickLabel(sky: SemanticsNodeInteraction) = sky.fetchSemanticsNode().config[SemanticsActions.OnClick].label

    /** The card's slider, or the one in the panel (the page's own is still in the test tree, under the hidden page). */
    private fun cardSlider() = rule.onAllNodes(hasContentDescription(str(R.string.home_preview_slider))).onFirst()
    private fun panelSlider() = sliders().onFirst()

    @Test fun thumbnailOpensTheSkyWithItsControls() {
        start()
        closeButton().assertCountEquals(0)
        open()
        closeButton().assertCountEquals(1)
        sky().assertCountEquals(1)
        text(str(R.string.home_watch_day)).assertCountEquals(1)
        sliders().assertCountEquals(1)
    }

    @Test fun thumbnailSaysWhatItDoesToTalkBack() {
        start()
        // The click label is what TalkBack reads after the sky's name: «Show the sky full screen».
        val node = thumbnail().onFirst().fetchSemanticsNode()
        assertEquals(str(R.string.home_preview_fullscreen), node.config[SemanticsActions.OnClick].label)
        assertTrue(node.config.contains(SemanticsProperties.ContentDescription))
        assertEquals(androidx.compose.ui.semantics.Role.Button, node.config[SemanticsProperties.Role])
    }

    @Test fun theSliderIsTheCardsOwnInBothDirections() {
        start()
        // Home to full screen: the hour dragged on the card is the hour the full screen sky opens at.
        setHour(23 * 60 + 5, cardSlider())
        val onCard = sliderState(cardSlider())
        open()
        assertEquals(onCard, sliderState(panelSlider()))
        // Full screen to Home: moving it here moves the card, which is still there under it.
        setHour(6 * 60 + 40, panelSlider())
        val moved = sliderState(panelSlider())
        assertTrue("the hour changed", moved != onCard)
        assertEquals(moved, sliderState(cardSlider()))
        pressBack()
        closeButton().assertCountEquals(0)
        assertEquals("the card kept the hour set full screen", moved, sliderState(cardSlider()))
    }

    @Test fun currentTimeAppearsOnlyAwayFromNowAndGoesBackToNow() {
        start()
        open()
        text(str(R.string.now)).assertCountEquals(0)
        setHour(100, panelSlider())
        text(str(R.string.now)).assertCountEquals(1)
        text(str(R.string.now)).onFirst().performClick()
        rule.waitForIdle()
        text(str(R.string.now)).assertCountEquals(0)
        pressBack()
        // The card is on «now» too: it has no «Current time» either.
        text(str(R.string.now)).assertCountEquals(0)
    }

    @Test fun oneTapOnTheSkyHidesAndShowsTheControls() {
        start()
        open()
        assertEquals(str(R.string.sky_fullscreen_hide_controls), clickLabel(sky().onFirst()))
        sky().onFirst().performClick()
        rule.waitForIdle()
        // Hidden is not composed: no close button, no slider, no buttons for touch, focus or TalkBack.
        closeButton().assertCountEquals(0)
        sliders().assertCountEquals(0)
        text(str(R.string.home_watch_day)).assertCountEquals(0)
        rule.onAllNodes(hasClickAction() and reachable).assertCountEquals(1) // the sky itself, nothing else
        assertEquals(str(R.string.sky_fullscreen_show_controls), clickLabel(sky().onFirst()))
        sky().onFirst().performClick()
        rule.waitForIdle()
        closeButton().assertCountEquals(1)
        sliders().assertCountEquals(1)
        text(str(R.string.home_watch_day)).assertCountEquals(1)
        assertEquals(str(R.string.sky_fullscreen_hide_controls), clickLabel(sky().onFirst()))
    }

    @Test fun hiddenControlsStayHiddenWhenTheFontScaleChanges() {
        start()
        open()
        sky().onFirst().performClick()
        rule.waitForIdle()
        fontScale.value = 2f
        rule.waitForIdle()
        closeButton().assertCountEquals(0)
        sky().assertCountEquals(1)
    }

    @Test fun backClosesAndOpensAgainWithTheControlsShown() {
        start()
        open()
        sky().onFirst().performClick() // hide them
        rule.waitForIdle()
        pressBack()
        sky().assertCountEquals(0)
        thumbnail().assertCountEquals(1)
        open()
        closeButton().assertCountEquals(1)
    }

    @Test fun theCloseButtonCloses() {
        start()
        open()
        closeButton().onFirst().performClick()
        rule.waitForIdle()
        sky().assertCountEquals(0)
        thumbnail().assertCountEquals(1)
    }

    @Test fun aTapOnThePanelDoesNotHideIt() {
        start()
        open()
        // Words in the panel are not the sky: a tap there must not reach the sky behind.
        text(str(R.string.home_watch_day)).onFirst().performClick()
        rule.waitForIdle()
        closeButton().assertCountEquals(1)
        assertEquals(str(R.string.sky_fullscreen_hide_controls), clickLabel(sky().onFirst()))
    }

    @Test fun thePageUnderTheFullScreenSkyIsGoneForTalkBack() {
        start()
        thumbnail().assertCountEquals(1)
        open()
        // Only the full screen sky's own controls are offered: not the thumbnail, the tiles, the settings button.
        thumbnail().assertCountEquals(0)
        // The sky, the close button, «Preview a full day»: and the slider, which is not a click action.
        rule.onAllNodes(hasClickAction() and reachable).assertCountEquals(3)
    }

    /** How many users hold the renderer's live gradients: each one is a full-screen bitmap or two while a sky animates. */
    private fun liveGradientUsers(): Int {
        var users = 0
        while (true) {
            try { app.renderer.releaseLiveGradients() } catch (_: IllegalStateException) { break }
            users++
        }
        repeat(users) { app.renderer.acquireLiveGradients() }
        return users
    }

    private fun frames(ms: Long = 1_000) {
        var left = ms
        while (left > 0) { rule.mainClock.advanceTimeBy(100); left -= 100 }
    }

    @Test fun onlyOneSkyAnimatesAndTheFullScreenOneLetsGoOnClose() {
        // 11:20 on the clock: a day sky with clouds, which move.
        start(base().copy(liveSky = true, clouds = true), manualClock = true)
        assertEquals("the card's sky alone", 1, liveGradientUsers())
        thumbnail().onFirst().performClick()
        frames()
        closeButton().assertCountEquals(1)
        assertEquals("the card rests while the full screen sky runs", 1, liveGradientUsers())
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        frames()
        closeButton().assertCountEquals(0)
        assertEquals("closing hands the full screen sky's gradients back, the card runs again", 1, liveGradientUsers())
    }
}
