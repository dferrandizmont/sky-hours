package es.skyhours.app.ui

import android.app.Application
import android.content.ClipboardManager
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import es.skyhours.app.R
import es.skyhours.app.SkyHoursApp
import es.skyhours.app.data.AppSettings
import es.skyhours.app.sky.ScheduleKind
import es.skyhours.app.ui.theme.SkyHoursTheme
import es.skyhours.app.wallpaper.AppliedState
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The first-day screens: welcome, unset card, pinning and Undo, still images. */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h2400dp-port-xhdpi")
class FirstDayScreensTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val app get() = ApplicationProvider.getApplicationContext<Application>() as SkyHoursApp
    private fun str(id: Int) = rule.activity.getString(id)
    private fun saved() = runBlocking { app.settings.flow.first() }

    private fun configure(onboarded: Boolean = true, transform: (AppSettings) -> AppSettings = { it }) = runBlocking {
        app.settings.update {
            transform(
                AppSettings(
                    onboarded = onboarded, schedule = ScheduleKind.SUN, latitude = 39.4699, longitude = -0.3763,
                    placeName = "@city:ES:Valencia", placeZone = "Europe/Madrid",
                    scheduleChosen = false,
                ),
            )
        }
    }

    /** DataStore answers from its own thread while the main looper is paused: idle it while polling. */
    private fun await(timeoutMs: Long = 10_000, condition: () -> Boolean) {
        val end = System.currentTimeMillis() + timeoutMs
        while (!condition()) {
            check(System.currentTimeMillis() < end) { "condition not met in $timeoutMs ms" }
            rule.waitForIdle()
            Thread.sleep(25)
        }
    }

    private fun show(content: @androidx.compose.runtime.Composable (SkyViewModel) -> Unit) {
        lateinit var vm: SkyViewModel
        rule.setContent {
            vm = androidx.lifecycle.viewmodel.compose.viewModel()
            SkyHoursTheme { content(vm) }
        }
        rule.waitUntil(5_000) { vm.settings.value != null }
        rule.waitForIdle()
    }

    // ---- Home ----

    @Test fun theUnsetCardComesBeforeThePreviewAndUsesTheWelcomeButton() {
        configure()
        show { HomeScreen(it, {}, {}, {}) }
        val button = rule.onNodeWithText(str(R.string.home_set_wallpaper)).getBoundsInRoot()
        val slider = rule.onNodeWithContentDescription(str(R.string.home_preview_slider)).getBoundsInRoot()
        assertTrue("the unset card must be above the preview: $button vs $slider", button.top < slider.top)
        rule.onNodeWithText(str(R.string.home_applied_none_hint)).assertIsDisplayed()
    }

    @Test fun thePreviewOffersToWatchTheDay() {
        configure()
        show { HomeScreen(it, {}, {}, {}) }
        rule.onNodeWithText(str(R.string.home_watch_day)).assertIsDisplayed()
    }

    @Test fun withoutSystemAnimationsThereIsNoDayToWatch() {
        Settings.Global.putFloat(app.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        configure()
        show { HomeScreen(it, {}, {}, {}) }
        rule.onAllNodes(hasText(str(R.string.home_watch_day))).assertCountEquals(0)
    }

    @Test fun aPinnedSkyIsSaidOnHomeAndOneTapGoesBackToAutomatic() {
        configure { it.pinned("sky-1822") }
        show { HomeScreen(it, {}, {}, {}) }
        val strip = rule.activity.getString(R.string.home_pinned_strip, "Sunset Fire")
        rule.onNodeWithText(strip).assertIsDisplayed()
        rule.onNodeWithText(str(R.string.home_pinned_back)).performClick()
        await { !saved().fixed }
        rule.onAllNodes(hasText(str(R.string.home_pinned_back))).assertCountEquals(0)
    }

    @Test fun pinnedHomeDoesNotSayThatTheSkiesBlend() {
        configure { it.pinned("sky-1822") }
        show { HomeScreen(it, {}, {}, {}) }
        rule.onAllNodes(hasText(str(R.string.home_skies_hint))).assertCountEquals(0)
        // What a tap leads to is said whether the skies blend or not.
        rule.onNodeWithText(str(R.string.home_skies_tap_hint)).assertIsDisplayed()
    }

    @Test fun theAppliedRowKeepsItsTitleAboveTheActionInsteadOfWrappingBesideIt() {
        configure()
        show {
            androidx.compose.material3.Surface {
                AppliedRow(AppliedState(home = true, lock = true), {})
            }
        }
        val title = rule.onNodeWithText(str(R.string.home_applied_both)).getBoundsInRoot()
        val action = rule.onNodeWithText(str(R.string.home_applied_change)).getBoundsInRoot()
        assertTrue("the action must sit under the title: $title vs $action", action.top >= title.bottom)
        // Two lines at the most at the normal font size.
        assertTrue("title too tall: $title", (title.bottom - title.top).value < 60f)
    }

    @Test fun backToAutomaticTakesDownTheOldPinnedMessage() {
        configure()
        show { HomeScreen(it, {}, {}, {}) }
        // Pin from a sky's sheet: the message with Undo appears on Home.
        rule.onAllNodes(hasText("High Noon")).onFirst().performClick()
        rule.onNodeWithText(str(R.string.detail_pin)).performClick()
        val pinned = rule.activity.getString(R.string.detail_pinned, "High Noon")
        await(15_000) { rule.onAllNodes(hasText(pinned)).fetchSemanticsNodes().isNotEmpty() }
        // Then back to automatic from Home's strip.
        await(15_000) { rule.onAllNodes(hasText(str(R.string.home_pinned_back))).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText(str(R.string.home_pinned_back)).performClick()
        await(15_000) { rule.onAllNodes(hasText(pinned)).fetchSemanticsNodes().isEmpty() }
    }

    @Test fun withAnAutomaticSkyNothingIsSaidAboutPinning() {
        configure()
        show { HomeScreen(it, {}, {}, {}) }
        rule.onAllNodes(hasText(str(R.string.home_pinned_back))).assertCountEquals(0)
    }

    // ---- the sheet of a sky ----

    @Test fun theStillImageGoesToTheLockScreenByDefault() {
        configure()
        show { vm ->
            val s = vm.settings.collectAsState().value ?: return@show
            SkyDetailBody(vm, vm.palette.require("sky-1204"), s, 720, {})
        }
        rule.onNodeWithContentDescription(str(R.string.detail_target_lock_cd)).assertIsSelected()
    }

    @Test fun pinningSaysSoAndUndoPutsBackTheAutomaticSky() {
        configure()
        val before = saved()
        val notices = mutableListOf<Notice>()
        show { vm ->
            val s = vm.settings.collectAsState().value ?: return@show
            SkyDetailBody(vm, vm.palette.require("sky-1204"), s, 720, onMessage = { notices += it })
        }
        rule.onNodeWithText(str(R.string.detail_pin)).performClick()
        await { saved().fixed && notices.isNotEmpty() }
        val notice = notices.single()
        assertEquals(rule.activity.getString(R.string.detail_pinned, "High Noon"), notice.message)
        assertEquals(str(R.string.action_undo), notice.actionLabel)

        notice.onAction()
        await { !saved().fixed }
        assertEquals(before, saved())
    }

    @Test fun anOldUndoDoesNotRevertALaterPinOfTheSameSky() {
        configure()
        lateinit var model: SkyViewModel
        val notices = mutableListOf<Notice>()
        show { vm ->
            model = vm
            val s = vm.settings.collectAsState().value ?: return@show
            SkyDetailBody(vm, vm.palette.require("sky-1204"), s, 720, onMessage = { notices += it })
        }
        rule.onNodeWithText(str(R.string.detail_pin)).performClick()
        await { saved().fixed && notices.size == 1 }
        // Switch to Automatic from the banner, then keep the same sky again.
        model.update { it.backToAutomatic() }
        await { !saved().fixed }
        rule.onNodeWithText(str(R.string.detail_pin)).performClick()
        await { saved().fixed && notices.size == 2 }

        notices[0].onAction() // the first notice is stale now
        rule.waitForIdle()
        Thread.sleep(300)
        rule.waitForIdle()
        assertTrue("an old Undo must not undo the second pin", saved().fixed)

        notices[1].onAction()
        await { !saved().fixed }
    }

    @Test fun aPinnedSkyOffersToGoBackToAutomaticInsteadOfPinningAgain() {
        configure { it.pinned("sky-1204") }
        val notices = mutableListOf<Notice>()
        show { vm ->
            val s = vm.settings.collectAsState().value ?: return@show
            SkyDetailBody(vm, vm.palette.require("sky-1204"), s, null, onMessage = { notices += it })
        }
        rule.onAllNodes(hasText(str(R.string.detail_pin))).assertCountEquals(0)
        rule.onNodeWithText(str(R.string.detail_unpin)).performClick()
        await { !saved().fixed }
        assertNull(notices.single().actionLabel)
    }

    @Test fun theColoursAreOneRowOfSwatchesThatCopy() {
        configure()
        show { vm ->
            val s = vm.settings.collectAsState().value ?: return@show
            SkyDetailBody(vm, vm.palette.require("sky-2330"), s, 720, {})
        }
        val sky = app.palette.require("sky-2330")
        for (c in sky.colors) {
            val hex = "#%06X".format(c and 0xFFFFFF)
            rule.onNodeWithContentDescription(rule.activity.getString(R.string.detail_color_copy_cd, hex)).assertIsDisplayed()
        }
    }

    @Test fun theTopOledMidnightSwatchCopiesPureBlack() {
        configure { it.copy(oledNight = true) }
        show { vm ->
            val s = vm.settings.collectAsState().value ?: return@show
            SkyDetailBody(vm, vm.palette.require("sky-2330"), s, 720, {})
        }
        val copyBlack = rule.activity.getString(R.string.detail_color_copy_cd, "#000000")
        val copyColor = rule.activity.getString(R.string.detail_color_copy_cd, "").trim()
        rule.onAllNodes(hasContentDescription(copyColor, substring = true)).onFirst()
            .assertContentDescriptionEquals(copyBlack).assertIsDisplayed().performClick()
        val clipboard = rule.activity.getSystemService(ClipboardManager::class.java)
        rule.runOnIdle { assertEquals("#000000", clipboard.primaryClip?.getItemAt(0)?.text?.toString()) }
    }

    // ---- the welcome screen ----

    @Test fun theWelcomeOffersTheDayAgainAndExplainsAndroidsScreen() {
        configure(onboarded = false)
        show { OnboardingScreen(it) {} }
        rule.onNodeWithText(str(R.string.onboarding_watch_day)).assertIsDisplayed()
        rule.onNodeWithText(str(R.string.onboarding_picker_hint)).assertIsDisplayed()
        rule.onAllNodes(hasText(str(R.string.onboarding_not_applied))).assertCountEquals(0)
    }

    @Test fun withoutSystemAnimationsTheWelcomeStaysOnTheCurrentHour() {
        Settings.Global.putFloat(app.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        configure(onboarded = false)
        show { OnboardingScreen(it) {} }
        rule.onAllNodes(hasText(str(R.string.onboarding_watch_day))).assertCountEquals(0)
        rule.onNodeWithText(str(R.string.onboarding_skip)).assertIsDisplayed()
    }

    @Test fun launchingAndroidsScreenMarksTheWelcomeAsSeen() {
        configure(onboarded = false)
        show { OnboardingScreen(it) {} }
        assertFalse(saved().onboarded)
        rule.onNodeWithText(str(R.string.home_set_wallpaper)).performClick()
        // Android's own gear icon opens the app by itself: it must find the welcome already done.
        await { saved().onboarded }
    }

    // ---- the notice on Home after the welcome ----

    @Test fun theNoticeSaysWhereAndOnlyTheHomeScreenCanBeSeen() {
        val res = rule.activity.resources
        val home = welcomeNotice(res, AppliedState(home = true, lock = false), followColors = true) {}
        assertEquals(str(R.string.welcome_see), home.actionLabel)
        assertTrue(home.message.startsWith(str(R.string.welcome_done_home)))
        assertTrue(home.message.endsWith(str(R.string.welcome_done_colors)))

        val lock = welcomeNotice(res, AppliedState(home = false, lock = true), followColors = true) {}
        assertNull(lock.actionLabel)
        assertTrue(lock.message.startsWith(str(R.string.welcome_done_lock)))

        val both = welcomeNotice(res, AppliedState(home = true, lock = true), followColors = false) {}
        assertEquals(str(R.string.welcome_done_both), both.message)
        assertEquals(str(R.string.welcome_see), both.actionLabel)
    }
}
