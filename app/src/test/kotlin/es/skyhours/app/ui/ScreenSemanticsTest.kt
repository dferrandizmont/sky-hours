package es.skyhours.app.ui

import android.app.Application
import android.os.Looper
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ApplicationProvider
import es.skyhours.app.R
import es.skyhours.app.SkyHoursApp
import es.skyhours.app.data.AppSettings
import es.skyhours.app.data.LockMode
import es.skyhours.app.sky.MoonPhase
import es.skyhours.app.sky.ScheduleKind
import es.skyhours.app.sky.formatMinutes
import es.skyhours.app.ui.theme.SkyHoursTheme
import java.time.Instant
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.first
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** What the screens say to a screen reader and what they show or hide, with the Compose test rule. */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h2400dp-port-xhdpi")
class ScreenSemanticsTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val app get() = ApplicationProvider.getApplicationContext<Application>() as SkyHoursApp
    private fun str(id: Int) = rule.activity.getString(id)

    private fun configure(lock: LockMode = LockMode.NONE) = runBlocking {
        app.settings.update {
            AppSettings(
                onboarded = true, schedule = ScheduleKind.SUN, latitude = 39.4699, longitude = -0.3763,
                placeName = "Valencia, Spain", placeAuto = true, placeZone = java.time.ZoneId.systemDefault().id,
                lockMode = lock, scheduleChosen = false,
            )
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

    @Test fun unappliedHomeOffersThePickerOnceAndNoDuplicateButton() {
        configure()
        show { HomeScreen(it, {}, {}, {}) }
        rule.onNodeWithText(str(R.string.home_set_wallpaper)).assertIsDisplayed()
        rule.onAllNodes(hasText(str(R.string.home_set_wallpaper))).assertCountEquals(1)
    }

    @Test fun nowButtonAppearsOnlyAfterTheSliderMoves() {
        configure()
        show { HomeScreen(it, {}, {}, {}) }
        rule.onAllNodes(hasText(str(R.string.now))).assertCountEquals(0)
        rule.onNodeWithContentDescription(str(R.string.home_preview_slider)).performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.SetProgress) { it(300f) }
        rule.waitForIdle()
        rule.onNodeWithText(str(R.string.now)).assertIsDisplayed()
        rule.onNodeWithText(str(R.string.now)).performClick()
        rule.waitUntil(3_000) { rule.onAllNodes(hasText(str(R.string.now))).fetchSemanticsNodes().isEmpty() }
    }

    @Test fun everyTileSaysItsNameItsTimeAndWhetherItIsActive() {
        configure()
        show { HomeScreen(it, {}, {}, {}) }
        rule.onAllNodes(hasContentDescription("Sunset Fire, today at", substring = true)).assertCountEquals(1)
        // Exactly one tile is the sky of this moment.
        rule.onAllNodes(hasContentDescription(", active", substring = true)).assertCountEquals(1)
    }

    @Test fun lockStillModeLetsTheUserChooseTheSky() {
        configure(LockMode.STATIC)
        show { SettingsScreen(it) {} }
        rule.onNodeWithText(str(R.string.settings_lock_sky)).performScrollTo().assertIsDisplayed()
        rule.onNodeWithText(str(R.string.settings_lock_sky_choose)).performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithText(str(R.string.settings_lock_sky_title)).assertIsDisplayed()
    }

    @Test fun cancellingTheLockSkyDialogKeepsThePreviousMode() {
        configure(LockMode.ANIMATED)
        show { SettingsScreen(it) {} }
        rule.onNodeWithText(str(R.string.settings_lock_static)).performScrollTo().performClick()
        rule.onNodeWithText(str(R.string.settings_lock_sky_title)).assertIsDisplayed()
        rule.onNodeWithText(str(R.string.action_cancel)).performClick()
        rule.onAllNodes(hasText(str(R.string.settings_lock_static_apply))).assertCountEquals(0)
        assertEquals(LockMode.ANIMATED, runBlocking { app.settings.flow.first().lockMode })
    }

    @Test fun resumingUpdatesTheClockFormatWithTheTimePickerOpen() {
        configure()
        val resolver = rule.activity.contentResolver
        val preference = Settings.System.TIME_12_24
        val previous = Settings.System.getString(resolver, preference)
        try {
            Settings.System.putString(resolver, preference, "12")
            show { ProvideClockFormat { CustomScreen(it) {} } }
            val skyName = str(R.string.sky_1822)
            rule.onNodeWithText(skyName).performClick()
            rule.onNodeWithText("PM").assertIsDisplayed()

            rule.activityRule.scenario.moveToState(Lifecycle.State.STARTED)
            Settings.System.putString(resolver, preference, "24")
            rule.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)

            rule.onNodeWithText(rule.activity.getString(R.string.custom_time_dialog_title, skyName)).assertIsDisplayed()
            rule.onAllNodes(hasText("PM")).assertCountEquals(0)
            rule.onNodeWithText(str(R.string.action_cancel)).performClick()
            rule.onNodeWithText("18:22").assertIsDisplayed()
        } finally {
            Settings.System.putString(resolver, preference, previous)
        }
    }

    @Test fun skyDetailsDistinguishPinnedOtherFixedAndSkippedSkies() {
        configure()
        val sky = app.palette.require("sky-2330")
        val details = mutableStateOf(AppSettings(fixed = true, fixedSkyId = sky.id))
        show { SkyDetailBody(it, sky, details.value, null, {}) }
        val pinned = str(R.string.detail_sky_pinned)
        val skipped = str(R.string.skipped_today)
        val why = str(R.string.detail_skipped_why)
        val original = rule.activity.run {
            val is24Hour = android.text.format.DateFormat.is24HourFormat(this)
            getString(R.string.detail_time_original, formatMinutes(sky.minutes, is24Hour, resources.configuration.locales[0]))
        }
        // "Original time" is only for who changed the times (Custom): not on the fixed or real-sun schedules.
        rule.onNodeWithText(pinned).assertIsDisplayed()
        rule.onAllNodes(hasText(skipped).or(hasText(original))).assertCountEquals(0)
        rule.runOnIdle { details.value = details.value.copy(fixedSkyId = "sky-1204") }
        rule.onAllNodes(hasText(pinned).or(hasText(skipped)).or(hasText(original))).assertCountEquals(0)
        rule.runOnIdle { details.value = details.value.copy(fixed = false, schedule = ScheduleKind.SUN) }
        rule.onNodeWithText(skipped).assertIsDisplayed()
        rule.onNodeWithText(why).assertIsDisplayed()
        rule.onAllNodes(hasText(original)).assertCountEquals(0)
        rule.runOnIdle { details.value = details.value.copy(schedule = ScheduleKind.CUSTOM) }
        rule.onNodeWithText(original).assertIsDisplayed()
    }

    @Test fun savingAsPngIsTheQuietestOfTheThreeActionsAndOpensTheSystemFilePicker() {
        configure()
        val sky = app.palette.require("sky-1204")
        show { SkyDetailBody(it, sky, AppSettings(), 12 * 60 + 4, {}) }
        val top = { id: Int -> rule.onNodeWithText(str(id)).fetchSemanticsNode().boundsInRoot.top }
        // Hierarchy: Pin > Set as image > Save as PNG, in that order on the screen.
        assertTrue(top(R.string.detail_pin) < top(R.string.detail_as_image))
        assertTrue(top(R.string.detail_as_image) < top(R.string.detail_save_png))
        val save = rule.onNodeWithText(str(R.string.detail_save_png))
        save.assertIsDisplayed().assertHasClickAction().assertIsEnabled()
        save.performClick()
        val started = org.robolectric.Shadows.shadowOf(rule.activity).nextStartedActivityForResult
        assertEquals(android.content.Intent.ACTION_CREATE_DOCUMENT, started.intent.action)
        assertEquals("image/png", started.intent.type)
        val title = started.intent.getStringExtra(android.content.Intent.EXTRA_TITLE)!!
        assertTrue(title, title.startsWith("sky-hours-") && title.endsWith(".png") && ' ' !in title)
    }

    @Test fun moonEventSearchOnlyRunsForVisibleDetailsAndExpiresAtTheEvent() {
        val start = Instant.parse("2026-03-29T10:00:00Z")
        val first = start.plusSeconds(120)
        val next = start.plusSeconds(600)
        val instant = mutableStateOf(start)
        val show = mutableStateOf(false)
        val searches = AtomicInteger()
        val find: (Instant, Double, Double, () -> Unit) -> MoonPhase.Event = { from, _, _, _ ->
            assertNotSame(Looper.getMainLooper().thread, Thread.currentThread())
            searches.incrementAndGet()
            MoonPhase.Event(from < first, if (from < first) first else next)
        }
        rule.setContent {
            rememberNextMoonEvent(instant.value, 40.4, -3.7, show.value, find)?.let { Text(it.at.toString()) }
        }
        rule.waitForIdle()
        assertEquals(0, searches.get())
        rule.runOnIdle { show.value = true }
        rule.waitUntil(5_000) { rule.onAllNodes(hasText(first.toString())).fetchSemanticsNodes().isNotEmpty() }
        rule.runOnIdle { instant.value = first.minusSeconds(1) }
        rule.onNodeWithText(first.toString()).assertIsDisplayed()
        assertEquals(1, searches.get())
        rule.runOnIdle { instant.value = first.plusSeconds(30) }
        rule.onAllNodes(hasText(first.toString())).assertCountEquals(0)
        rule.waitUntil(5_000) { rule.onAllNodes(hasText(next.toString())).fetchSemanticsNodes().isNotEmpty() }
        assertEquals(2, searches.get())
    }

    @Test fun movingTheSliderBackCancelsAnInProgressMoonSearch() {
        val midnight = Instant.parse("2026-03-29T00:00:00Z")
        val initialMinute = 600f
        val minute = mutableStateOf(initialMinute)
        val initialInstant = midnight.plusSeconds(initialMinute.toLong() * 60)
        val oldChecks = AtomicInteger()
        val releaseOld = CountDownLatch(1)
        val oldCancelled = AtomicBoolean()
        val find: (Instant, Double, Double, () -> Unit) -> MoonPhase.Event? = { from, lat, lon, checkCancellation ->
            MoonPhase.nextEvent(from, lat, lon) {
                if (from == initialInstant && oldChecks.incrementAndGet() == 2) {
                    check(releaseOld.await(10, TimeUnit.SECONDS))
                }
                try {
                    checkCancellation()
                } catch (e: CancellationException) {
                    if (from == initialInstant) oldCancelled.set(true)
                    throw e
                }
            }
        }
        try {
            rule.setContent {
                Column {
                    Slider(value = minute.value, onValueChange = { minute.value = it }, valueRange = 0f..1439f)
                    Text(minute.value.toInt().toString())
                    val instant = midnight.plusSeconds(minute.value.toLong() * 60)
                    rememberNextMoonEvent(instant, 40.4, -3.7, show = true, find = find)?.let {
                        Text(it.at.toString())
                    }
                }
            }
            rule.waitUntil(5_000) { oldChecks.get() == 2 }
            rule.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.SetProgress))
                .performSemanticsAction(SemanticsActions.SetProgress) { assertTrue(it(300f)) }
            rule.onNodeWithText("300").assertIsDisplayed()
        } finally {
            releaseOld.countDown()
        }
        rule.waitUntil(5_000) { oldCancelled.get() }
        assertEquals(2, oldChecks.get())
    }

    @Test fun settingsLinksToTheSourceTheLicenceAndFeedback() {
        configure()
        show { SettingsScreen(it) {} }
        for (id in listOf(R.string.settings_source, R.string.settings_license, R.string.settings_feedback)) {
            rule.onNodeWithText(str(id)).performScrollTo().assertIsDisplayed()
        }
    }
}
