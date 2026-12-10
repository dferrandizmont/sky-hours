package es.skyhours.app.ui

import android.Manifest
import android.app.Application
import android.content.Intent
import android.location.Location
import android.location.LocationManager
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isOff
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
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
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.TimeZone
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

/** The appearance switches and the sky-event line on the preview card. */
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
        val looper = shadowOf(Looper.getMainLooper())
        while (!condition()) {
            check(System.currentTimeMillis() < end) { "condition not met in $timeoutMs ms" }
            looper.idle()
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
        await(timeoutMs = 5_000) { vm.settings.value != null }
        rule.waitForIdle()
    }

    private fun row(title: Int) = rule.onNodeWithText(str(title)).performScrollTo()

    // ---- Appearance -------------------------------------------------------------------------

    @Test fun everyNewSwitchIsThereShowsItsStateAndChangesTheSavedSetting() {
        configure()
        show { SettingsScreen(it) {} }
        // (title, default, what is saved)
        val rows = listOf<Triple<Int, Boolean, () -> Boolean>>(
            Triple(R.string.settings_sun_arc, true) { saved().sunArc },
            Triple(R.string.settings_moon_real, true) { saved().moonReal },
            Triple(R.string.settings_oled, false) { saved().oledNight },
            Triple(R.string.settings_events, true) { saved().skyEvents },
            Triple(R.string.settings_shooting_stars, false) { saved().shootingStars },
            Triple(R.string.settings_clouds, true) { saved().clouds },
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
        lateinit var vm: SkyViewModel
        show { vm = it; SkyHoursNav(it) }

        fun openSettings() = rule.onNodeWithContentDescription(str(R.string.settings_title)).performClick()
        fun back() = rule.onNodeWithContentDescription(str(R.string.action_back)).performClick()

        openSettings()
        row(R.string.settings_live_sky).assertIsEnabled().assertIsOff().performClick()
        await { vm.settings.value?.liveSky == true }
        back()
        rule.onNodeWithText(str(R.string.mode_title)).performClick()
        rule.onNodeWithText(str(R.string.mode_fixed)).performClick()
        await { vm.settings.value?.fixed == true }
        back()

        openSettings()
        row(R.string.settings_live_sky).assertIsNotEnabled().assertIsOn().performClick()
        row(R.string.settings_live_sky).assert(hasText(str(R.string.settings_live_sky_automatic)))
        assertTrue(saved().liveSky)
        back()
        rule.onNodeWithText(str(R.string.home_pinned_back)).performClick()
        await { vm.settings.value?.fixed == false }

        openSettings()
        row(R.string.settings_live_sky).assertIsEnabled().assertIsOn()
        assertTrue(saved().liveSky)
    }

    @Test @Config(qualifiers = "+en-rUS")
    fun englishShootingStarHelpAndAutomaticModeNotes() = checkMotionCopy(
        "An occasional shooting star crosses the night sky. With Sky events on, up to three can appear in quick succession on a meteor shower’s peak night.",
        "Available in Automatic mode",
    )

    @Test @Config(qualifiers = "+es-rES")
    fun spanishShootingStarHelpAndAutomaticModeNotes() = checkMotionCopy(
        "De noche cruza alguna estrella fugaz. Con Fenómenos del cielo, en la noche del máximo de una lluvia pueden verse hasta tres seguidas.",
        "Disponible en el modo Automático",
    )

    private fun checkMotionCopy(help: String, note: String) {
        configure { it.copy(fixed = true, fixedSkyId = "sky-1204", shootingStars = true) }
        show { SettingsScreen(it) {} }
        row(R.string.settings_shooting_stars).assertIsNotEnabled().assert(hasText(help) and hasText(note))
        row(R.string.settings_clouds).assertIsEnabled().assertIsOn().assert(!hasText(note)).performClick()
        await { !saved().clouds }
        row(R.string.settings_clouds).assertIsOff().performClick()
        await { saved().clouds }
        assertTrue(saved().fixed)
    }

    @Test fun severalShortVisitsToHomeAccumulateEnoughVisibleNightForAShootingStar() {
        shadowOf(app.getSystemService(PowerManager::class.java)).turnScreenOn(true)
        configure { it.copy(schedule = ScheduleKind.ORIGINAL, shootingStars = true, skyEvents = false) }
        val clock = Clock.fixed(Instant.parse("2026-12-09T23:30:00Z"), ZoneId.of("UTC"))
        val home = mutableStateOf(true)
        lateinit var vm: SkyViewModel
        show {
            vm = it
            CompositionLocalProvider(LocalSkyClock provides clock) {
                if (home.value) HomeScreen(it, {}, {}, {}) else SettingsScreen(it) {}
            }
        }
        val main = shadowOf(Looper.getMainLooper())
        val timer = vm.headerShootingStars
        fun now() = SystemClock.uptimeMillis() * 1_000_000L
        await { timer.nextStart != null }
        val visitMs = (checkNotNull(timer.nextStart) - now()) / 4_000_000L
        repeat(3) {
            main.idleFor(Duration.ofMillis(visitMs))
            val remaining = checkNotNull(timer.nextStart) - now()
            rule.runOnIdle { home.value = false }
            await { timer.nextStart == null }
            main.idleFor(Duration.ofMinutes(3))
            assertEquals(null, timer.nextStart)
            rule.runOnIdle { home.value = true }
            await { timer.nextStart != null }
            val resumed = checkNotNull(timer.nextStart) - now()
            assertTrue("The wait resumed at ${resumed / 1_000_000L} ms, expected ${remaining / 1_000_000L} ms",
                kotlin.math.abs(resumed - remaining) < 1_000_000_000L)
        }
        val firstStart = checkNotNull(timer.nextStart)
        val lastVisitMs = (firstStart - now()) / 1_000_000L + 100L
        assertTrue("The fourth visit needs $lastVisitMs ms, previous visits took $visitMs ms", lastVisitMs <= visitMs + 1_000L)
        main.idleFor(Duration.ofMillis(lastVisitMs))
        rule.mainClock.advanceTimeBy(lastVisitMs)
        assertTrue(checkNotNull(timer.nextStart) > firstStart)
    }

    @Test fun sunArcAndRealMoonHideWhileSunAndMoonIsOffAndComeBackWhenItIsOn() {
        configure { it.copy(sunMoon = false, sunArc = false, moonReal = true) }
        show { SettingsScreen(it) {} }
        // Off: the two children are not there at all (neither dimmed nor readable by TalkBack).
        rule.onAllNodes(hasText(str(R.string.settings_sun_arc))).assertCountEquals(0)
        rule.onAllNodes(hasText(str(R.string.settings_moon_real))).assertCountEquals(0)
        // The other settings of the group stay available.
        row(R.string.settings_stars).assertIsEnabled()
        row(R.string.settings_oled).assertIsEnabled()

        row(R.string.settings_sun_moon).performClick()
        await { saved().sunMoon }
        // On: back, with the state they had, and working.
        row(R.string.settings_sun_arc).assertIsEnabled().assertIsOff()
        row(R.string.settings_moon_real).assertIsEnabled().assertIsOn()
        row(R.string.settings_sun_arc).performClick()
        await { saved().sunArc }
        // The choices made while hidden are untouched when it goes off again.
        row(R.string.settings_sun_moon).performClick()
        await { !saved().sunMoon }
        rule.onAllNodes(hasText(str(R.string.settings_sun_arc))).assertCountEquals(0)
        assertTrue(saved().sunArc && saved().moonReal)
    }

    @Test fun theChildrenFoldAwayAnimatedUnlessTheSystemAnimationsAreOff() {
        configure()
        show { SettingsScreen(it) {} }
        val arc = hasText(str(R.string.settings_sun_arc))
        val arcBounds = rule.onNode(arc).fetchSemanticsNode().boundsInRoot
        fun turnSunMoonOff() {
            row(R.string.settings_sun_moon).performClick()
            await { !saved().sunMoon }
        }
        // Frame by frame, until the parent switch itself shows the new state.
        fun framesUntilParentIsOff() {
            repeat(60) {
                if (rule.onAllNodes(hasText(str(R.string.settings_sun_moon)) and isOff()).fetchSemanticsNodes().isNotEmpty()) return
                rule.mainClock.advanceTimeByFrame()
            }
        }
        try {
            rule.mainClock.autoAdvance = false
            turnSunMoonOff()
            framesUntilParentIsOff()
            // Animations on: the child is still folding away on that frame, and gone once it ends.
            rule.onAllNodes(arc).assertCountEquals(0)
            val rootBounds = rule.onRoot().fetchSemanticsNode().boundsInRoot
            rule.onRoot().performTouchInput {
                click(Offset(arcBounds.center.x - rootBounds.left, arcBounds.center.y - rootBounds.top))
            }
            assertTrue(saved().sunArc)
            rule.mainClock.advanceTimeBy(1_000)
            rule.onAllNodes(arc).assertCountEquals(0)
        } finally {
            rule.mainClock.autoAdvance = true
        }
        row(R.string.settings_sun_moon).performClick()
        await { saved().sunMoon }
        rule.waitForIdle()
        rule.onAllNodes(arc).assertCountEquals(1)
        rule.onNode(arc).assertIsEnabled()

        Settings.Global.putFloat(app.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        try {
            rule.mainClock.autoAdvance = false
            turnSunMoonOff()
            framesUntilParentIsOff()
            // System animations off: it is gone within a couple of frames, far below the 180 ms of the fold.
            repeat(3) { rule.mainClock.advanceTimeByFrame() }
            rule.onAllNodes(arc).assertCountEquals(0)
        } finally {
            rule.mainClock.autoAdvance = true
            Settings.Global.putFloat(app.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        }
    }

    @Test fun shootingStarsHideWithStarsAndReturnWithTheirSavedState() {
        configure { it.copy(stars = true, shootingStars = true) }
        show { SettingsScreen(it) {} }
        row(R.string.settings_shooting_stars).assertIsEnabled().assertIsOn()
        row(R.string.settings_stars).assertIsOn().performClick()
        await { !saved().stars }
        rule.onAllNodes(hasText(str(R.string.settings_shooting_stars))).assertCountEquals(0)
        assertTrue(saved().shootingStars)

        row(R.string.settings_stars).assertIsOff().performClick()
        await { saved().stars }
        row(R.string.settings_shooting_stars).assertIsEnabled().assertIsOn()
        assertTrue(saved().shootingStars)
    }

    @Test fun settingsAreGroupedInTheSkyMotionAndDisplaySections() {
        configure()
        show { SettingsScreen(it) {} }
        val titles = listOf(
            R.string.settings_section_sky, R.string.settings_section_motion,
            R.string.settings_section_display, R.string.settings_section_lock,
        )
        for (t in titles) row(t).assertIsDisplayed()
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
        val malaga = hasText("Málaga").and(hasText("Andalusia, Spain"))
        await { rule.onAllNodes(malaga).fetchSemanticsNodes().isNotEmpty() }
        rule.onNode(malaga).performClick()
        await { saved().placeName == "@city:ES:Málaga" }
        val chosen = saved()
        assertTrue(chosen.hasPlace)
        assertEquals("Europe/Madrid", chosen.placeZone)
        assertEquals(before, chosen.copy(
            latitude = before.latitude, longitude = before.longitude, placeName = before.placeName, placeZone = before.placeZone,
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

    @Test fun thePhoneTimeZoneNoteUsesTheOffsetAtTheCurrentInstant() {
        val winter = ZonedDateTime.parse("2026-01-15T12:00-07:00[America/Phoenix]")
        val denver = ZoneId.of("America/Denver")
        assertFalse(showPhoneTimeZone(winter, denver))
        assertTrue(showPhoneTimeZone(winter.plusMonths(6), denver))
    }

    @Test fun aPreviouslySavedCityGetsItsZoneFromTheOfflineIndex() = runBlocking {
        configure {
            it.copy(
                placeAuto = false, placeZone = null, scheduleChosen = true,
                latitude = -36.849, longitude = 174.763, placeName = "@city:NZ:Auckland",
            )
        }
        assertEquals(ZoneId.of("Pacific/Auckland"), app.settingsWithCityZone.first().cityZone)
    }

    private fun showRealSunAndGrid(
        city: AppSettings,
        instant: String,
        phoneZone: ZoneId = ZoneId.of("Europe/Madrid"),
        assertRealSun: () -> Unit,
        assertGrid: () -> Unit,
    ) {
        configure { city.copy(onboarded = true, skyEvents = false, moonReal = false) }
        val realSun = mutableStateOf(true)
        val phoneClock = Clock.fixed(Instant.parse(instant), phoneZone)
        show { vm ->
            CompositionLocalProvider(LocalSkyClock provides phoneClock) {
                if (realSun.value) SunScreen(vm) { realSun.value = false }
                else HomeScreen(vm, {}, {}, {})
            }
        }
        assertRealSun()
        rule.onNodeWithContentDescription(str(R.string.action_back)).performClick()
        assertGrid()
    }

    private fun solarRow(id: Int, expected: String) =
        rule.onNode(hasText(str(id)).and(hasText(expected))).assertIsDisplayed()

    private fun skyTile(key: String, name: Int, expected: String): androidx.compose.ui.test.SemanticsNodeInteraction {
        rule.onNode(hasScrollAction()).performScrollToKey(key)
        val active = rule.activity.getString(R.string.home_sky_time_active, expected)
        return rule.onNode(hasText(str(name)).and(hasText(expected).or(hasText(active)))).assertIsDisplayed()
    }

    private fun assertTileAndDetail(key: String, name: Int, label: String, spokenLabel: String = label) {
        val tile = skyTile(key, name, label)
        val description = rule.activity.getString(R.string.home_sky_desc_time, str(name), spokenLabel)
        val activeDescription = rule.activity.getString(R.string.home_sky_desc_active, str(name), spokenLabel)
        tile.assert(hasContentDescription(description).or(hasContentDescription(activeDescription)))
        tile.performClick()
        rule.onNode(hasText(label).and(hasAnyAncestor(isDialog()))).assertIsDisplayed()
    }

    private fun assertActiveMidnightAndDetail(time: String) {
        val name = str(R.string.sky_2330)
        val label = rule.activity.getString(R.string.home_sky_time_active, time)
        val description = rule.activity.getString(R.string.home_sky_desc_active, name, time)
        rule.onNode(hasScrollAction()).performScrollToKey("sky-2330")
        rule.onNode(hasText(name).and(hasText(label)).and(hasContentDescription(description)))
            .assertIsDisplayed().performClick()
        rule.onNode(hasText(label).and(hasAnyAncestor(isDialog()))).assertIsDisplayed()
    }

    @Test @Config(qualifiers = "+es-rES")
    fun madridMidnightShowsOnlyTheUpcomingAnchorTimeDuringTheFade() {
        val city = AppSettings().withChosenPlace(40.4168, -3.7038, "Madrid", zoneId = "Europe/Madrid")
        showRealSunAndGrid(
            city, "2026-12-05T22:59:00Z",
            assertRealSun = {},
            assertGrid = { assertActiveMidnightAndDetail(clock(65)) },
        )
    }

    @Test fun madridMidnightUsesTheCurrentOccurrenceBeforeDawnAndParisNeedsNoZoneNote() {
        val city = AppSettings().withChosenPlace(40.4168, -3.7038, "Madrid", zoneId = "Europe/Madrid")
        showRealSunAndGrid(
            city, "2026-12-06T02:24:00Z", ZoneId.of("Europe/Paris"),
            assertRealSun = {
                val note = str(R.string.sun_phone_zone).substringBefore("%1\$s")
                rule.onNodeWithText(note, substring = true).assertDoesNotExist()
            },
            assertGrid = { assertActiveMidnightAndDetail(clock(65)) },
        )
    }

    @Test fun aucklandMidnightKeepsTheOccurrenceTimeWithoutADayLabelAfterThePhoneCrossesMidnight() {
        val phone = ZoneId.of("Asia/Tokyo")
        val auckland = ZoneId.of("Pacific/Auckland")
        val city = AppSettings().withChosenPlace(-36.85, 174.76, "Auckland", zoneId = auckland.id)
        val instant = "2026-06-30T15:01:00Z"
        val today = Instant.parse(instant).atZone(phone).toLocalDate()
        val previousDay = Solar.day(today.minusDays(1), -36.85, 174.76, auckland)
        val time = datedTime(previousDay.epochAt(720.0), phone)
        assertEquals(today.minusDays(1), time.date)
        showRealSunAndGrid(
            city, instant, phone,
            assertRealSun = {},
            assertGrid = { assertActiveMidnightAndDetail(clock(time.minutes)) },
        )
    }

    @Test fun aucklandHighNoonKeepsTheRealSunLabelWhenItsTileOpens() {
        val city = AppSettings().withChosenPlace(-36.85, 174.76, "Auckland", zoneId = "Pacific/Auckland")
        val tomorrow = rule.activity.getString(R.string.time_tomorrow, clock(72))
        showRealSunAndGrid(
            city, "2026-12-05T19:15:00Z",
            assertRealSun = { solarRow(R.string.sun_noon, tomorrow) },
            assertGrid = { assertTileAndDetail("sky-1204", R.string.sky_1204, tomorrow) },
        )
    }

    @Test fun tromsoFirstLightIsSkippedWithoutADateWhenPolarNightStartsAheadOfThePhone() {
        assertTromsoFirstLightIsSkippedWithoutADate(ZoneId.of("America/Los_Angeles"))
    }

    @Test fun tromsoFirstLightIsSkippedWithoutADateWhenThePhoneAndCityDatesMatch() {
        assertTromsoFirstLightIsSkippedWithoutADate(ZoneId.of("Pacific/Kiritimati"))
    }

    private fun assertTromsoFirstLightIsSkippedWithoutADate(phone: ZoneId) {
        val instant = "2026-11-28T00:00:00Z"
        val now = Instant.parse(instant)
        val phoneTime = now.atZone(phone)
        val cityZone = ZoneId.of("Europe/Oslo")
        val city = AppSettings().withChosenPlace(69.649, 18.955, "Tromsø", zoneId = cityZone.id)
        val previousCityDate = now.atZone(cityZone).toLocalDate().minusDays(1)
        val earlierDay = Solar.day(previousCityDate, 69.649, 18.955, cityZone)
        val earlierSunrise = datedTime(earlierDay.sunriseEpochMinutes!!, phone)
        assertEquals(phoneTime.toLocalDate(), earlierSunrise.date)
        assertTrue(earlierSunrise.minutes * 60 < phoneTime.toLocalTime().toSecondOfDay())

        showRealSunAndGrid(
            city, instant, phone,
            assertRealSun = { solarRow(R.string.sun_sunrise, "Doesn’t rise") },
            assertGrid = {
                val skipped = str(R.string.skipped)
                val tile = skyTile("sky-0647", R.string.sky_0647, skipped)
                val description = rule.activity.getString(R.string.home_sky_desc_skipped_without_date, str(R.string.sky_0647))
                tile.assert(hasContentDescription(description)).performClick()
                val inSheet = hasAnyAncestor(isDialog())
                rule.onNode(hasText(skipped).and(inSheet)).assertIsDisplayed()
                rule.onNode(hasText(str(R.string.detail_skipped_why_without_date)).and(inSheet)).assertIsDisplayed()
            },
        )
    }

    @Test fun aucklandWithoutAnIndexedZoneUsesTheSameNoonInRealSunAndTheGrid() {
        val place = AppSettings().withChosenPlace(-36.85, 174.76, "Saved Auckland coordinates")
        val tomorrow = rule.activity.getString(R.string.time_tomorrow, clock(72))
        showRealSunAndGrid(
            place, "2026-12-05T19:15:00Z",
            assertRealSun = {
                assertEquals(null, runBlocking { app.settingsWithCityZone.first().cityZone })
                solarRow(R.string.sun_noon, tomorrow)
            },
            assertGrid = { skyTile("sky-1204", R.string.sky_1204, tomorrow) },
        )
    }

    @Test fun chakJhumraSunriseRoundsAcrossTheMadridDstGapOnBothScreens() {
        val city = AppSettings().withChosenPlace(31.568, 73.183, "Chak Jhumra", zoneId = "Asia/Karachi")
        val three = rule.activity.getString(R.string.time_today, clock(3 * 60))
        showRealSunAndGrid(
            city, "2026-03-29T00:30:00Z",
            assertRealSun = { solarRow(R.string.sun_sunrise, three) },
            assertGrid = { skyTile("sky-0647", R.string.sky_0647, three) },
        )
    }

    @Test fun madridNoonShowsABareTimeAcrossRealSunTheTileAndTheSheet() {
        val city = AppSettings().withChosenPlace(40.416, -3.703, "Madrid", zoneId = "Europe/Madrid")
        val phone = ZoneId.of("Europe/Madrid")
        val day = Solar.day(LocalDate.of(2026, 12, 5), 40.416, -3.703, phone)
        val noon = clock(datedTime(day.noonEpochMinutes, phone).minutes)
        val spokenNoon = rule.activity.getString(R.string.time_today, noon)
        showRealSunAndGrid(
            city, "2026-12-05T19:15:00Z",
            assertRealSun = { solarRow(R.string.sun_noon, noon) },
            assertGrid = { assertTileAndDetail("sky-1204", R.string.sky_1204, noon, spokenNoon) },
        )
    }

    @Test fun londonNoonShowsABareTimeAcrossRealSunTheTileAndTheSheet() {
        val city = AppSettings().withChosenPlace(51.508, -0.126, "London", zoneId = "Europe/London")
        val noon = clock(12 * 60 + 51)
        val spokenNoon = rule.activity.getString(R.string.time_today, noon)
        showRealSunAndGrid(
            city, "2026-12-05T19:15:00Z",
            assertRealSun = { solarRow(R.string.sun_noon, noon) },
            assertGrid = { assertTileAndDetail("sky-1204", R.string.sky_1204, noon, spokenNoon) },
        )
    }

    @Test @Config(qualifiers = "+es-rES")
    fun spanishRelativeTimesUseACommaAtOneOClock() {
        val resolver = rule.activity.contentResolver
        val preference = Settings.System.TIME_12_24
        val previous = Settings.System.getString(resolver, preference)
        Settings.System.putString(resolver, preference, "12")
        try {
            val time = clock(72)
            assertTrue(time.startsWith("1:12"))
            assertEquals("hoy, $time", rule.activity.getString(R.string.time_today, time))
            assertEquals("ayer, $time", rule.activity.getString(R.string.time_yesterday, time))
            assertEquals("3 dic 2026, $time", rule.activity.getString(R.string.time_with_date, "3 dic 2026", time))
            val city = AppSettings().withChosenPlace(-36.85, 174.76, "Auckland", zoneId = "Pacific/Auckland")
            val noon = "mañana, $time"
            showRealSunAndGrid(
                city, "2026-12-05T19:15:00Z",
                assertRealSun = { solarRow(R.string.sun_noon, noon) },
                assertGrid = { assertTileAndDetail("sky-1204", R.string.sky_1204, noon) },
            )
        } finally {
            Settings.System.putString(resolver, preference, previous)
        }
    }

    @Test fun honoluluNoonIsTodayAcrossRealSunTheTileAndTheSheet() {
        val city = AppSettings().withChosenPlace(21.31, -157.86, "Honolulu", zoneId = "Pacific/Honolulu")
        val today = LocalDate.of(2026, 12, 5)
        val phone = ZoneId.of("Europe/Madrid")
        val day = Solar.day(today, 21.31, -157.86, ZoneId.of("Pacific/Honolulu"), today, phone)
        val noon = rule.activity.getString(R.string.time_today, clock(datedTime(day.noonEpochMinutes, phone).minutes))
        val sunset = rule.activity.getString(R.string.time_tomorrow, clock(datedTime(day.sunsetEpochMinutes!!, phone).minutes))
        showRealSunAndGrid(
            city, "2026-12-05T19:15:00Z",
            assertRealSun = {
                solarRow(R.string.sun_noon, noon)
                solarRow(R.string.sun_sunset, sunset)
            },
            assertGrid = { assertTileAndDetail("sky-1204", R.string.sky_1204, noon) },
        )
    }

    @Test fun automaticReykjavikKeepsTheSunsetAfterMidnightOnEverySurface() {
        val phone = ZoneId.of("Atlantic/Reykjavik")
        val previousZone = TimeZone.getDefault()
        TimeZone.setDefault(TimeZone.getTimeZone(phone))
        try {
            val city = AppSettings(
                schedule = ScheduleKind.SUN, latitude = 64.135, longitude = -21.895,
                placeName = "@city:IS:Reykjavík", placeAuto = true, placeZone = phone.id,
            )
            val date = LocalDate.of(2026, 6, 21)
            val day = Solar.day(date, 64.135, -21.895, phone)
            val sunsetTime = datedTime(day.sunsetEpochMinutes!!, phone)
            assertEquals(date.plusDays(1), sunsetTime.date)
            val sunset = rule.activity.getString(R.string.time_tomorrow, clock(sunsetTime.minutes))
            showRealSunAndGrid(
                city, "2026-06-21T12:00:00Z", phone,
                assertRealSun = { solarRow(R.string.sun_sunset, sunset) },
                assertGrid = { assertTileAndDetail("sky-1822", R.string.sky_1822, sunset) },
            )
        } finally {
            TimeZone.setDefault(previousZone)
        }
    }

    @Test fun theSolarScreenShowsThePhoneZoneAndDatesTheChosenCitySunset() {
        val previousZone = TimeZone.getDefault()
        val phone = ZoneId.of("UTC")
        TimeZone.setDefault(TimeZone.getTimeZone(phone))
        try {
            configure()
            lateinit var vm: SkyViewModel
            show { vm = it; SunScreen(it) {} }
            rule.onNodeWithText(str(R.string.sun_search_hint)).performClick()
            await(90_000) { vm.cities.value != null }
            rule.onNode(hasSetTextAction()).performTextInput("Honolulu")
            val honoluluResult = hasText("Honolulu").and(hasText("Hawaii, United States"))
            await { rule.onAllNodes(honoluluResult).fetchSemanticsNodes().isNotEmpty() }
            rule.onNode(honoluluResult).performClick()
            await { saved().placeName == "@city:US:Honolulu" }
            rule.onNodeWithText("Honolulu, United States").assertIsDisplayed()

            val locale = rule.activity.resources.configuration.locales[0]
            val zoneLabel = android.icu.text.TimeZoneNames.getInstance(locale)
                .getExemplarLocationName(android.icu.util.TimeZone.getCanonicalID(phone.id)) ?: phone.id
            rule.onNodeWithText(rule.activity.getString(R.string.sun_phone_zone, zoneLabel)).assertIsDisplayed()
            val now = ZonedDateTime.now(phone)
            val today = now.toLocalDate()
            val honolulu = ZoneId.of("Pacific/Honolulu")
            val cityDate = now.withZoneSameInstant(honolulu).toLocalDate()
            val sunset = datedTime(Solar.day(cityDate, 21.307, -157.858, honolulu, today, phone).sunset!!, today)
            val label = requireNotNull(relativeTimeLabel(sunset.date, today))
            val expected = rule.activity.getString(label, clock(sunset.minutes))
            rule.onNode(hasText(str(R.string.sun_sunset)).and(hasText(expected))).assertIsDisplayed()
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

    @Test fun livePreviewSamplesChangingSkiesAndReleasesItsCacheInPowerSaveOrWithRemoveAnimations() {
        val power = shadowOf(app.getSystemService(PowerManager::class.java))
        power.setIsPowerSaveMode(true)
        val settings = AppSettings(liveSky = true, clouds = false, grain = false, stars = false, skyEvents = false)
        val options = settings.renderOptions()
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
        rule.setContent { SkyCanvas(sky.value, options, Modifier.size(80.dp).testTag("sky"), motionSettings = settings) }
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

        val scale = android.provider.Settings.Global.ANIMATOR_DURATION_SCALE
        val oldScale = android.provider.Settings.Global.getFloat(app.contentResolver, scale, 1f)
        try {
            android.provider.Settings.Global.putFloat(app.contentResolver, scale, 0f)
            setPowerSave(false)
            rule.mainClock.advanceTimeBy(64)
            assertNotSame(gradient(), gradient())
            android.provider.Settings.Global.putFloat(app.contentResolver, scale, 1f)
            rule.waitForIdle()
            rule.mainClock.advanceTimeBy(64)
            assertSame(gradient(), gradient())
        } finally {
            android.provider.Settings.Global.putFloat(app.contentResolver, scale, oldScale)
        }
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
