package es.skyhours.app.ui

import android.app.Application
import android.os.Looper
import android.os.PowerManager
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertContentDescriptionContains
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import es.skyhours.app.R
import es.skyhours.app.SkyHoursApp
import es.skyhours.app.data.AppSettings
import es.skyhours.app.sky.ScheduleKind
import es.skyhours.app.sky.SkyEvents
import es.skyhours.app.ui.theme.SkyHoursTheme
import java.time.Clock
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The sky calendar: its entry points (the event line on Home, Settings), Back, the place and no-place states. */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "en-rUS-w412dp-h892dp-port-xxhdpi")
class SkyCalendarScreenTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val app get() = ApplicationProvider.getApplicationContext<Application>() as SkyHoursApp
    private fun str(id: Int) = rule.activity.getString(id)
    private val madrid = ZoneId.of("Europe/Madrid")
    private fun clock(at: String) = Clock.fixed(Instant.parse(at), madrid)

    private fun await(timeoutMs: Long = 10_000, condition: () -> Boolean) {
        val end = System.currentTimeMillis() + timeoutMs
        val looper = shadowOf(Looper.getMainLooper())
        while (!condition()) {
            check(System.currentTimeMillis() < end) { "condition not met in $timeoutMs ms" }
            looper.idle()
            rule.waitForIdle()
            Thread.sleep(25)
        }
    }

    private fun configure(withPlace: Boolean = true) = runBlocking {
        app.settings.update {
            AppSettings(
                onboarded = true, schedule = ScheduleKind.SUN,
                latitude = if (withPlace) 39.4699 else null, longitude = if (withPlace) -0.3763 else null,
                placeName = if (withPlace) "Valencia, Spain" else null, placeAuto = withPlace,
                placeZone = madrid.id, scheduleChosen = false,
            )
        }
    }

    private fun show(at: String = "2026-12-18T12:00:00Z", content: @androidx.compose.runtime.Composable (SkyViewModel) -> Unit) {
        // Home's animated preview would hold the idling resource busy forever.
        shadowOf(app.getSystemService(PowerManager::class.java)).setIsPowerSaveMode(true)
        lateinit var vm: SkyViewModel
        rule.setContent {
            vm = androidx.lifecycle.viewmodel.compose.viewModel()
            CompositionLocalProvider(LocalSkyClock provides clock(at)) { SkyHoursTheme { content(vm) } }
        }
        await(timeoutMs = 5_000) { vm.settings.value != null }
        rule.waitForIdle()
    }

    private fun rows() = rule.onAllNodesWithTag(calendarEventTag(0)).fetchSemanticsNodes().size

    @Test fun listsTheNextTwelveMonthsByMonthAndMarksTheNextEvent() {
        configure()
        show { SkyCalendarScreen(it, {}, {}) }
        await { rows() == 1 }
        val locale = Locale.US
        rule.onNodeWithText(monthLabel(YearMonth.of(2026, 12), locale)).assertIsDisplayed()
        // The year wraps: January of the next year has its own heading.
        rule.onNodeWithTag(CALENDAR_LIST_TAG).performScrollToText(monthLabel(YearMonth.of(2027, 1), locale))
        rule.onNodeWithText(monthLabel(YearMonth.of(2027, 1), locale)).assertIsDisplayed()
        // The next event is the December solstice in three days, spoken in full for TalkBack.
        val next = rule.onNodeWithTag(calendarEventTag(0))
        next.assertContentDescriptionContains("Next, in 3 days", substring = true)
        next.assertContentDescriptionContains(str(R.string.event_solstice_winter).replaceFirstChar { it.uppercase() }, substring = true)
        next.assertContentDescriptionContains("Monday, December 21, 2026", substring = true)
    }

    private fun androidx.compose.ui.test.SemanticsNodeInteraction.performScrollToText(text: String) {
        rule.onNode(hasText(text), useUnmergedTree = false).performScrollTo()
    }

    @Test fun aPlaceNamesItsCityAndOffersToChangeIt() {
        configure()
        val chose = AtomicInteger()
        show { SkyCalendarScreen(it, { chose.incrementAndGet() }, {}) }
        await { rows() == 1 }
        rule.onAllNodes(hasText(rule.activity.getString(R.string.place_auto_using, "Valencia"))).assertCountEquals(1)
        rule.onNodeWithText(rule.activity.getString(R.string.place_auto_using, "Valencia")).performClick()
        assertEquals(1, chose.get())
        rule.onAllNodesWithTag(CALENDAR_NO_PLACE_TAG).assertCountEquals(0)
    }

    @Test fun withoutAPlaceItStillListsTheSeasonsAndInvitesToChooseACity() {
        configure(withPlace = false)
        val chose = AtomicInteger()
        show { SkyCalendarScreen(it, { chose.incrementAndGet() }, {}) }
        await { rows() == 1 }
        rule.onNodeWithTag(CALENDAR_NO_PLACE_TAG).assertIsDisplayed()
        rule.onNodeWithText(str(R.string.calendar_no_place)).assertIsDisplayed()
        rule.onNodeWithText(str(R.string.settings_choose_city)).performClick()
        assertEquals(1, chose.get())
        rule.onNodeWithTag(calendarEventTag(0)).assertContentDescriptionContains(
            str(R.string.event_solstice_december), substring = true,
        )
    }

    @Test fun anEmptyListSaysSoKindly() {
        configure()
        show { SkyCalendarScreen(it, {}, {}, load = { _, _, _ -> emptyList() }) }
        rule.onNodeWithTag(CALENDAR_EMPTY_TAG).assertIsDisplayed()
        rule.onNodeWithText(str(R.string.calendar_empty)).assertIsDisplayed()
    }

    @Test fun backLeavesTheScreen() {
        configure()
        val backs = AtomicInteger()
        show { SkyCalendarScreen(it, {}, { backs.incrementAndGet() }) }
        rule.onNodeWithContentDescription(str(R.string.action_back)).performClick()
        assertEquals(1, backs.get())
    }

    @Test fun theEventsAreComputedOffTheMainThread() {
        configure()
        val main = Thread.currentThread()
        val offMain = AtomicBoolean(false)
        val called = AtomicBoolean(false)
        show {
            SkyCalendarScreen(it, {}, {}, load = { s, from, zone ->
                called.set(true)
                offMain.set(Thread.currentThread() != main)
                it.upcomingYear(s, from, zone)
            })
        }
        await { called.get() }
        assertTrue(offMain.get())
    }

    @Test fun theEventLineOnHomeOpensTheCalendarAndBackComesHome() {
        configure()
        lateinit var vm: SkyViewModel
        // 2026-12-20 12:00 UTC: the December solstice is the day after, so Home shows its line.
        show("2026-12-20T12:00:00Z") { vm = it; SkyHoursNav(it) }
        val line = rule.activity.getString(R.string.event_tomorrow, str(R.string.event_solstice_winter))
        await { rule.onAllNodes(hasText(line, substring = true)).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText(line, substring = true).performClick()
        await { rule.onAllNodesWithTag(CALENDAR_LIST_TAG).fetchSemanticsNodes().isNotEmpty() }
        await { rows() == 1 }
        rule.onNodeWithContentDescription(str(R.string.action_back)).performClick()
        await { rule.onAllNodesWithTag(CALENDAR_LIST_TAG).fetchSemanticsNodes().isEmpty() }
        rule.onNodeWithText(line, substring = true).assertIsDisplayed()
    }

    @Test fun theEventLineExposesItsActionToTalkBack() {
        configure()
        val opened = AtomicInteger()
        val tomorrow = SkyEvents.Upcoming(SkyEvents.Type.SOLSTICE, "event_solstice_winter", 1, null, false)
        show { HomeScreen(it, {}, {}, {}, upcomingEvents = { _, _, _ -> { tomorrow } }, onOpenCalendar = { opened.incrementAndGet() }) }
        val line = rule.activity.getString(R.string.event_tomorrow, str(R.string.event_solstice_winter))
        await { rule.onAllNodes(hasText(line)).fetchSemanticsNodes().isNotEmpty() }
        val node = rule.onNodeWithText(line)
        assertTrue(node.fetchSemanticsNode().config.contains(androidx.compose.ui.semantics.SemanticsActions.OnClick))
        node.performClick()
        assertEquals(1, opened.get())
    }

    @Test fun settingsKeepsAYearRoundDoorToTheCalendar() {
        configure()
        val opened = AtomicInteger()
        show { SettingsScreen(it, onOpenCalendar = { opened.incrementAndGet() }, onBack = {}) }
        rule.onNodeWithText(str(R.string.calendar_title)).performScrollTo().performClick()
        assertEquals(1, opened.get())
        assertFalse(opened.get() == 0)
    }
}
