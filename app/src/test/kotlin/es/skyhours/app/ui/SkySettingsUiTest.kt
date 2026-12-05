package es.skyhours.app.ui

import android.app.Application
import android.content.Intent
import android.os.PowerManager
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import es.skyhours.app.R
import es.skyhours.app.SkyHoursApp
import es.skyhours.app.data.AppSettings
import es.skyhours.app.sky.RenderOptions
import es.skyhours.app.sky.ScheduleKind
import es.skyhours.app.sky.SkyEvents
import es.skyhours.app.sky.SkySchedule
import es.skyhours.app.ui.theme.SkyHoursTheme
import java.time.LocalTime
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The 1.1 switches in Settings > Look and the sky-event line on the Home preview card. */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h2400dp-port-xhdpi")
class SkySettingsUiTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val app get() = ApplicationProvider.getApplicationContext<Application>() as SkyHoursApp
    private fun str(id: Int) = rule.activity.getString(id)
    private fun clock(minutes: Int) = es.skyhours.app.sky.formatMinutes(
        minutes, android.text.format.DateFormat.is24HourFormat(rule.activity), rule.activity.resources.configuration.locales[0],
    )
    /** DataStore answers on another thread, in real time: poll it, letting the screen settle between looks. */
    private fun await(timeoutMs: Long = 10_000, condition: () -> Boolean) {
        val end = System.currentTimeMillis() + timeoutMs
        while (!condition()) {
            check(System.currentTimeMillis() < end) { "condition not met in $timeoutMs ms" }
            rule.waitForIdle()
            Thread.sleep(25)
        }
    }

    private fun saved() = runBlocking { app.settings.flow.first() }

    private fun configure(withPlace: Boolean = true, change: (AppSettings) -> AppSettings = { it }) = runBlocking {
        app.settings.update {
            change(
                AppSettings(
                    onboarded = true, schedule = ScheduleKind.SUN,
                    latitude = if (withPlace) 39.4699 else null, longitude = if (withPlace) -0.3763 else null,
                    placeName = if (withPlace) "Valencia, Spain" else null, placeAuto = true,
                    placeZone = java.time.ZoneId.systemDefault().id, scheduleChosen = false,
                ),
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

    private fun row(title: Int) = rule.onNodeWithText(str(title)).performScrollTo()

    // ---- Settings > Look --------------------------------------------------------------------

    @Test fun everyNewSwitchIsThereShowsItsStateAndChangesTheSavedSetting() {
        configure()
        show { SettingsScreen(it) {} }
        // (title, default, what is saved)
        val rows = listOf<Triple<Int, Boolean, () -> Boolean>>(
            Triple(R.string.settings_sun_arc, true) { saved().sunArc },
            Triple(R.string.settings_moon_real, true) { saved().moonReal },
            Triple(R.string.settings_oled, false) { saved().oledNight },
            Triple(R.string.settings_events, true) { saved().skyEvents },
            Triple(R.string.settings_live_sky, false) { saved().liveSky },
        )
        for ((title, initial, read) in rows) {
            assertEquals(str(title), initial, read())
            if (initial) row(title).assertIsOn() else row(title).assertIsOff()
            row(title).performClick()
            await { read() == !initial }
            if (initial) row(title).assertIsOff() else row(title).assertIsOn()
            row(title).performClick()
            await { read() == initial }
        }
    }

    @Test fun sunArcAndRealMoonOnlyWorkWhileSunAndMoonIsOn() {
        configure { it.copy(sunMoon = false) }
        show { SettingsScreen(it) {} }
        val why = str(R.string.settings_needs_sun_moon)
        row(R.string.settings_sun_arc).assertIsNotEnabled()
        row(R.string.settings_moon_real).assertIsNotEnabled()
        rule.onAllNodes(hasText(why, substring = true)).assertCountEquals(2)
        // A tap on a dimmed row does nothing.
        row(R.string.settings_sun_arc).performClick()
        rule.waitForIdle()
        assertTrue(saved().sunArc)
        // The rest of Look does not depend on it.
        row(R.string.settings_stars).assertIsEnabled()
        row(R.string.settings_oled).assertIsEnabled()

        row(R.string.settings_sun_moon).performClick()
        await { saved().sunMoon }
        row(R.string.settings_sun_arc).assertIsEnabled()
        row(R.string.settings_moon_real).assertIsEnabled()
        rule.onAllNodes(hasText(why, substring = true)).assertCountEquals(0)
        row(R.string.settings_moon_real).performClick()
        await { !saved().moonReal }
    }

    @Test fun realMoonExplainsItNeedsAPlaceOnlyWhenOnAndWithoutOne() {
        val needsPlace = str(R.string.settings_moon_real_needs_place)
        configure(withPlace = false)
        show { SettingsScreen(it) {} }
        row(R.string.settings_moon_real)
        rule.onNodeWithText(needsPlace).assertIsDisplayed()
        // Off, there is nothing to warn about.
        row(R.string.settings_moon_real).performClick()
        await { !saved().moonReal }
        rule.onAllNodes(hasText(needsPlace)).assertCountEquals(0)
    }

    @Test fun realMoonSaysNothingAboutAPlaceWhenThereIsOne() {
        configure(withPlace = true)
        show { SettingsScreen(it) {} }
        row(R.string.settings_moon_real)
        rule.onAllNodes(hasText(str(R.string.settings_moon_real_needs_place))).assertCountEquals(0)
    }

    @Test fun aboutCreditsTheSourcesOfTheSkyEvents() {
        configure()
        show { SettingsScreen(it) {} }
        row(R.string.settings_attribution_events_title).assertIsDisplayed()
        rule.onNodeWithText(str(R.string.settings_attribution_events)).performScrollTo().assertIsDisplayed()
    }

    // ---- Home: the line under the moon --------------------------------------------------------

    private val tomorrow = SkyEvents.Upcoming(SkyEvents.Type.SOLSTICE, "event_solstice_winter", 1, null, false)
    private fun tomorrowLine() = rule.activity.getString(R.string.event_tomorrow, str(R.string.event_solstice_winter))

    @Test fun homeMentionsTheNextSkyEventUnderTheMoon() {
        configure()
        show { HomeScreen(it, {}, {}, {}, upcomingEvents = { _, _, _ -> { tomorrow } }) }
        await { rule.onAllNodes(hasText(tomorrowLine())).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText(tomorrowLine()).assertIsDisplayed()
        // The moon's line ("Waxing gibbous · 62%") comes first; the event is under it.
        val moon = rule.onAllNodes(hasText(" · ", substring = true)).fetchSemanticsNodes().minOf { it.boundsInRoot.top }
        assertTrue(rule.onNodeWithText(tomorrowLine()).fetchSemanticsNode().boundsInRoot.top > moon)
    }

    @Test fun homeSaysNothingWhenNothingIsClose() {
        configure()
        show { HomeScreen(it, {}, {}, {}, upcomingEvents = { _, _, _ -> { null } }) }
        rule.onAllNodes(hasText(tomorrowLine())).assertCountEquals(0)
    }

    @Test fun theLineGoesWhenSkyEventsIsTurnedOffAndComesBack() {
        configure()
        // The finder keeps answering: it is the screen that has to honour the switch.
        show { HomeScreen(it, {}, {}, {}, upcomingEvents = { _, _, _ -> { tomorrow } }) }
        await { rule.onAllNodes(hasText(tomorrowLine())).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText(tomorrowLine()).assertIsDisplayed()
        runBlocking { app.settings.update { it.copy(skyEvents = false) } }
        await { rule.onAllNodes(hasText(tomorrowLine())).fetchSemanticsNodes().isEmpty() }
        runBlocking { app.settings.update { it.copy(skyEvents = true) } }
        await { rule.onAllNodes(hasText(tomorrowLine())).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test fun anEclipseLineCarriesItsTime() {
        configure()
        val tonight = SkyEvents.Upcoming(SkyEvents.Type.LUNAR_ECLIPSE, "event_lunar_total", 0, LocalTime.of(22, 14), true)
        show { HomeScreen(it, {}, {}, {}, upcomingEvents = { _, _, _ -> { tonight } }) }
        val timed = rule.activity.getString(R.string.event_with_time, str(R.string.event_lunar_total), clock(22 * 60 + 14))
        val line = rule.activity.getString(R.string.event_tonight, timed)
        await { rule.onAllNodes(hasText(line)).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText(line).assertIsDisplayed()
    }

    @Test fun livePreviewSamplesChangingSkiesAndReleasesItsCacheInPowerSave() {
        val power = shadowOf(app.getSystemService(PowerManager::class.java))
        power.setIsPowerSaveMode(true)
        val options = RenderOptions(sunMoon = false, grain = false, stars = false, skyEvents = false)
        val noon = SkySchedule.fixedState(app.celestial, app.palette.require("sky-1204"))
        val midnight = app.palette.require("sky-2330")
        val sky = mutableStateOf(noon)
        fun gradient() = app.renderer.cachedGradient(8f, 16f, noon, options)
        fun readPixel() = rule.onNodeWithTag("sky").captureToImage().toPixelMap()[40, 100]
        fun setPowerSave(saving: Boolean) {
            power.setIsPowerSaveMode(saving)
            app.sendBroadcast(Intent(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED))
            rule.waitForIdle()
        }

        rule.mainClock.autoAdvance = false
        rule.setContent { SkyCanvas(sky.value, options, Modifier.size(80.dp).testTag("sky"), liveSky = true) }
        rule.mainClock.advanceTimeBy(64)
        assertNotSame(gradient(), gradient())
        val initial = readPixel()

        setPowerSave(false)
        rule.mainClock.advanceTimeBy(64)
        assertSame(gradient(), gradient())
        val samples = (1..12).map { step ->
            rule.runOnIdle { sky.value = noon.copy(b = midnight, mix = step / 12f) }
            rule.mainClock.advanceTimeByFrame()
            readPixel()
        }
        // Twelve changing inputs at 60 Hz. Only the sky sampled by the F9 clock may reach the canvas.
        val colors = samples.distinct().size
        assertTrue("Expected 2–5 rendered colors, got $colors", colors in 2..5)
        assertFalse(initial == samples.last())

        setPowerSave(true)
        rule.mainClock.advanceTimeBy(64)
        assertNotSame(gradient(), gradient())
    }

    // ---- Point 7: a switch must reach the preview and the grid -------------------------------------

    @Test fun renderOptionsFollowOledNightAndSkyEventsWhileHomeStaysComposed() {
        val settings = mutableStateOf(AppSettings())
        var options: es.skyhours.app.sky.RenderOptions? = null
        rule.setContent { options = rememberRenderOptions(settings.value) }
        rule.waitForIdle()
        val first = options!!
        assertFalse(first.oledNight)
        rule.runOnIdle { settings.value = settings.value.copy(oledNight = true) }
        rule.waitForIdle()
        assertTrue(options!!.oledNight)
        assertNotSame(first, options)
        rule.runOnIdle { settings.value = settings.value.copy(skyEvents = false) }
        rule.waitForIdle()
        assertFalse(options!!.skyEvents)
        // Unrelated recompositions keep the same object.
        val before = options
        rule.runOnIdle { settings.value = settings.value.copy() }
        rule.waitForIdle()
        assertSame(before, options)
    }
}
