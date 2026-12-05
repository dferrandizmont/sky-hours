package es.skyhours.app.ui

import android.Manifest
import android.app.Application
import android.content.Intent
import android.location.Location
import android.location.LocationManager
import android.os.PowerManager
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import es.skyhours.app.R
import es.skyhours.app.SkyHoursApp
import es.skyhours.app.data.AppSettings
import es.skyhours.app.sky.MoonPhase
import es.skyhours.app.sky.RenderOptions
import es.skyhours.app.sky.ScheduleKind
import es.skyhours.app.sky.SkyEvents
import es.skyhours.app.sky.SkySchedule
import es.skyhours.app.sky.Solar
import es.skyhours.app.ui.theme.SkyHoursTheme
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.util.TimeZone
import kotlin.math.roundToInt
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

    @Test fun livingSkyStaysOnThroughPinnedModeAndWorksAgainInAutomatic() {
        // Keep Home's continuously animated preview from holding the Compose idling resource busy.
        shadowOf(app.getSystemService(PowerManager::class.java)).setIsPowerSaveMode(true)
        configure()
        show { SkyHoursNav(it) }

        fun openSettings() = rule.onNodeWithContentDescription(str(R.string.settings_title)).performClick()
        fun back() = rule.onNodeWithContentDescription(str(R.string.action_back)).performClick()

        openSettings()
        row(R.string.settings_live_sky).assertIsEnabled().assertIsOff().performClick()
        await { saved().liveSky }
        back()
        rule.onNodeWithText(str(R.string.mode_title)).performClick()
        rule.onNodeWithText(str(R.string.mode_fixed)).performClick()
        await { saved().fixed }
        back()

        openSettings()
        row(R.string.settings_live_sky).assertIsNotEnabled().assertIsOn().performClick()
        rule.onNodeWithText(str(R.string.settings_live_sky_automatic)).assertIsDisplayed()
        assertTrue(saved().liveSky)
        back()
        rule.onNodeWithText(str(R.string.home_pinned_back)).performClick()
        await { !saved().fixed }

        openSettings()
        row(R.string.settings_live_sky).assertIsEnabled().assertIsOn()
        assertTrue(saved().liveSky)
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

    @Test fun realMoonOpensCitySearchWithoutChangingThePreferenceOrStartingALocationRequest() {
        configure(withPlace = false) {
            it.copy(schedule = ScheduleKind.CUSTOM, customMinutes = mapOf("sky-1204" to 780))
                .pinned("sky-1822")
        }
        val before = saved()
        lateinit var vm: SkyViewModel
        show { vm = it; SkyHoursNav(it) }
        rule.onNodeWithContentDescription(str(R.string.settings_title)).performClick()
        row(R.string.settings_moon_real).assertIsOn()
        rule.onNodeWithText(str(R.string.settings_choose_city)).performClick()

        val search = rule.onNode(hasSetTextAction())
        search.assertIsFocused()
        assertEquals(before, saved())
        assertEquals(null, shadowOf(rule.activity).nextStartedActivityForResult)
        await(90_000) { vm.cities.value != null }
        search.performTextInput("Malaga")
        rule.onNodeWithTag(CITY_RESULTS_TAG).assertIsDisplayed()
        rule.onNode(hasText("Málaga").and(hasText("Spain"))).performClick()
        await { saved().placeName == "@city:ES:Málaga" }
        val chosen = saved()
        assertTrue(chosen.hasPlace)
        assertEquals(before, chosen.copy(
            latitude = before.latitude, longitude = before.longitude, placeName = before.placeName,
        ))

        rule.onNodeWithContentDescription(str(R.string.action_back)).performClick()
        row(R.string.settings_moon_real).assertIsOn()
        rule.onNodeWithText(str(R.string.settings_choose_city)).assertDoesNotExist()
        assertEquals(null, shadowOf(rule.activity).nextStartedActivityForResult)
    }

    @Test fun realMoonCanUseDeviceLocationWithoutChangingThePinnedSkyOrSchedule() {
        configure(withPlace = false) {
            it.copy(schedule = ScheduleKind.CUSTOM, customMinutes = mapOf("sky-1204" to 780))
                .pinned("sky-1822")
        }
        val before = saved()
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_COARSE_LOCATION)
        val provider = LocationManager.FUSED_PROVIDER
        val fix = Location(provider).apply {
            latitude = 36.72
            longitude = -4.42
            elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
        }
        shadowOf(rule.activity.getSystemService(LocationManager::class.java)).apply {
            setProviderEnabled(provider, true)
            setLastKnownLocation(provider, fix)
        }
        show { SkyHoursNav(it) }
        rule.onNodeWithContentDescription(str(R.string.settings_title)).performClick()
        row(R.string.settings_moon_real).assertIsOn()
        rule.onNodeWithText(str(R.string.settings_choose_city)).performClick()
        rule.onNodeWithContentDescription(str(R.string.action_back)).performClick()

        row(R.string.sun_use_location).performClick()
        await { saved().placeName == AppSettings.PLACE_MINE }
        assertEquals(
            before.copy(latitude = fix.latitude, longitude = fix.longitude, placeName = AppSettings.PLACE_MINE),
            saved(),
        )
        rule.onNodeWithContentDescription(str(R.string.action_back)).performClick()
        row(R.string.settings_moon_real).assertIsOn()
        rule.onNodeWithText(str(R.string.settings_choose_city)).assertDoesNotExist()
    }

    @Test fun tomorrowMoonriseUsesTheDateOnThePhoneClock() {
        configure()
        val madrid = ZoneId.of("Europe/Madrid")
        val reference = Instant.parse("2026-03-28T22:30:00Z").atZone(madrid)
        val event = MoonPhase.Event(true, Instant.parse("2026-03-29T04:03:00Z"))
        show {
            Column {
                Text(moonEventLabel(event, reference))
                Text(moonEventLabel(event, reference.plusHours(3)))
            }
        }
        val time = clock(6 * 60 + 3)
        rule.onNodeWithText(rule.activity.getString(R.string.moon_rises_tomorrow, time)).assertIsDisplayed()
        rule.onNodeWithText(rule.activity.getString(R.string.moon_rises, time)).assertIsDisplayed()
    }

    @Test fun anotherCityTimeZoneIsDistinguishedFromThePhoneZoneAndItsAliases() {
        val phone = ZoneId.of("America/New_York")
        assertTrue(showPhoneTimeZone(phone, "Asia/Tokyo"))
        assertFalse(showPhoneTimeZone(phone, "America/New_York"))
        assertFalse(showPhoneTimeZone(phone, "US/Eastern"))
        assertFalse(showPhoneTimeZone(phone, null))
    }

    @Test fun theSolarScreenShowsThePhoneZoneAndDatesATomorrowSunsetForTheChosenCity() {
        val previousZone = TimeZone.getDefault()
        val phone = ZoneId.of("UTC")
        TimeZone.setDefault(TimeZone.getTimeZone(phone))
        try {
            configure()
            lateinit var vm: SkyViewModel
            show { vm = it; SunScreen(it) {} }
            await(90_000) { vm.cities.value != null }
            rule.onNodeWithText(str(R.string.sun_search_hint)).performClick()
            rule.onNode(hasSetTextAction()).performTextInput("Honolulu")
            rule.onNode(hasText("Honolulu").and(hasText("Hawaii, United States"))).performClick()
            await { saved().placeName == "@city:US:Honolulu" }
            rule.onNodeWithText("Honolulu, United States").assertIsDisplayed()

            val locale = rule.activity.resources.configuration.locales[0]
            val zoneLabel = android.icu.text.TimeZoneNames.getInstance(locale)
                .getExemplarLocationName(android.icu.util.TimeZone.getCanonicalID(phone.id)) ?: phone.id
            rule.onNodeWithText(rule.activity.getString(R.string.sun_phone_zone, zoneLabel)).assertIsDisplayed()
            val today = LocalDate.now(phone)
            val sunset = Solar.day(today, 21.307, -157.858, phone).sunset!!.roundToInt()
            assertTrue(sunset in 1440..2879)
            val tomorrow = rule.activity.getString(R.string.time_tomorrow, clock(sunset - 1440))
            rule.onNode(hasText(str(R.string.sun_sunset)).and(hasText(tomorrow))).assertIsDisplayed()
        } finally {
            TimeZone.setDefault(previousZone)
        }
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

    @Test fun anEclipseAfterMidnightLabelsTheDayOfItsMaximum() {
        configure()
        val madrid = ZoneId.of("Europe/Madrid")
        val times = listOf(Instant.parse("2029-06-25T21:59:00Z"), Instant.parse("2029-06-25T23:00:00Z"))
        show { vm ->
            Column {
                for (instant in times) {
                    val date = instant.atZone(madrid).toLocalDate()
                    val event = vm.upcomingEvents(
                        AppSettings(latitude = 40.4168, longitude = -3.7038), date, madrid,
                    )(instant)!!
                    Text(skyEventLabel(event, date))
                }
            }
        }
        val time = clock(5 * 60 + 23)
        val name = str(R.string.event_lunar_total)
        val tomorrow = rule.activity.getString(R.string.time_tomorrow, time)
        val before = rule.activity.getString(R.string.event_with_dated_peak, name, tomorrow)
        val after = rule.activity.getString(R.string.event_with_time, name, time)
        rule.onNodeWithText(rule.activity.getString(R.string.event_tonight, before)).assertIsDisplayed()
        rule.onNodeWithText(rule.activity.getString(R.string.event_today, after)).assertIsDisplayed()
    }

    @Test fun tonightUsesAFullSentenceForAnEclipseWithOnlyThePartialPhaseVisible() {
        configure()
        val event = SkyEvents.Upcoming(SkyEvents.Type.LUNAR_ECLIPSE, "event_lunar_partial_only", 0, null, true)
        show { HomeScreen(it, {}, {}, {}, upcomingEvents = { _, _, _ -> { event } }) }
        val line = str(R.string.event_lunar_partial_only_tonight)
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
