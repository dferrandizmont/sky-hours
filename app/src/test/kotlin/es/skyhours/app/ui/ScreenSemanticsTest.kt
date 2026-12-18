package es.skyhours.app.ui

import android.app.Activity
import android.app.Application
import android.app.WallpaperInfo
import android.app.WallpaperManager
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.content.res.Configuration
import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Rect
import android.net.Uri
import android.os.LocaleList
import android.os.Looper
import android.provider.Settings
import android.view.ContextThemeWrapper
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.core.graphics.createBitmap
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import es.skyhours.app.R
import es.skyhours.app.SkyHoursApp
import es.skyhours.app.data.AppSettings
import es.skyhours.app.data.LockMode
import es.skyhours.app.sky.MoonPhase
import es.skyhours.app.sky.ScheduleKind
import es.skyhours.app.sky.SkySchedule
import es.skyhours.app.sky.SkyState
import es.skyhours.app.sky.Solar
import es.skyhours.app.sky.formatMinutes
import es.skyhours.app.ui.theme.SkyHoursTheme
import es.skyhours.app.wallpaper.LiveEngines
import es.skyhours.app.wallpaper.LockQueryFailingWallpaperManager
import es.skyhours.app.wallpaper.WallpaperActions
import java.io.ByteArrayOutputStream
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.first
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowSystemClock
import org.robolectric.shadows.ShadowWallpaperManager

/** What the screens say to a screen reader and what they show or hide, with the Compose test rule. */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h2400dp-port-xhdpi")
class ScreenSemanticsTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val app get() = ApplicationProvider.getApplicationContext<Application>() as SkyHoursApp
    private fun str(id: Int) = rule.activity.getString(id)
    private fun str(id: Int, vararg args: Any) = rule.activity.getString(id, *args)

    private fun configure(lock: LockMode = LockMode.NONE, onboarded: Boolean = true) = runBlocking {
        app.settings.update {
            AppSettings(
                onboarded = onboarded, schedule = ScheduleKind.SUN, latitude = 39.4699, longitude = -0.3763,
                placeName = "Valencia, Spain", placeAuto = true, placeZone = java.time.ZoneId.systemDefault().id,
                lockMode = lock, scheduleChosen = false,
            )
        }
    }

    private fun show(content: @androidx.compose.runtime.Composable (SkyViewModel) -> Unit) {
        lateinit var vm: SkyViewModel
        rule.setContent {
            // Use this Activity's Application across Robolectric tests that share a sandbox.
            vm = androidx.lifecycle.viewmodel.compose.viewModel(viewModelStoreOwner = rule.activity)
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
        val phoneZone = ZoneId.of("Europe/Madrid")
        val date = LocalDate.of(2026, 12, 5)
        val phoneClock = Clock.fixed(date.atTime(12, 0).atZone(phoneZone).toInstant(), phoneZone)
        val settings = saved()
        val day = Solar.day(date, settings.latitude!!, settings.longitude!!, phoneZone)
        val sunset = datedTime(day.sunsetEpochMinutes!!, phoneZone)
        assertSunsetFireSpeaksTodaysTime(phoneClock, sunset.minutes)
        // Exactly one tile is the sky of this moment.
        rule.onAllNodes(hasContentDescription("This is the current sky.", substring = true)).assertCountEquals(1)
    }

    @Test fun originalScheduleWithoutACityShowsABareTimeAndSpeaksToday() {
        runBlocking { app.settings.update { AppSettings(onboarded = true, scheduleChosen = true) } }
        val phoneClock = Clock.fixed(Instant.parse("2026-12-05T11:00:00Z"), ZoneId.of("Europe/Madrid"))
        assertSunsetFireSpeaksTodaysTime(phoneClock, 18 * 60 + 22)
        rule.onNode(hasContentDescription(str(R.string.sky_1822), substring = true).and(hasText(str(R.string.sky_1822))))
            .performClick()
        rule.onNodeWithText(str(R.string.detail_image_hint_today)).assertExists()
        rule.onNodeWithText(str(R.string.detail_image_hint)).assertDoesNotExist()
    }

    private fun assertSunsetFireSpeaksTodaysTime(phoneClock: Clock, sunsetMinutes: Int) {
        val name = str(R.string.sky_1822)
        val time = rule.activity.run {
            formatMinutes(sunsetMinutes, android.text.format.DateFormat.is24HourFormat(this), resources.configuration.locales[0])
        }
        show {
            CompositionLocalProvider(LocalSkyClock provides phoneClock) { HomeScreen(it, {}, {}, {}) }
        }
        rule.onAllNodes(
            hasText(name).and(hasText(time))
                .and(hasContentDescription(name, substring = true))
                .and(hasContentDescription("today at $time", substring = true)),
        ).assertCountEquals(1)
    }

    @Test fun lockStillModeLetsTheUserChooseTheSky() {
        configure(LockMode.STATIC)
        show { SettingsScreen(it) {} }
        rule.onNodeWithText(str(R.string.settings_lock_sky)).performScrollTo().assertIsDisplayed()
        rule.onNodeWithText(str(R.string.settings_lock_sky_choose)).performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithText(str(R.string.settings_lock_sky_title)).assertIsDisplayed()
    }

    @Test fun selectingALockSkyOnlyStagesItAndCancellingKeepsThePreviousChoice() {
        configure(LockMode.ANIMATED)
        show { SettingsScreen(it) {} }
        rule.onNodeWithText(str(R.string.settings_lock_static)).performScrollTo().performClick()
        rule.onNodeWithText(str(R.string.settings_lock_sky_title)).assertIsDisplayed()
        rule.onNodeWithText(str(R.string.settings_lock_static_warning)).assertIsDisplayed()
        val dawn = rule.onNodeWithText(str(R.string.sky_0458))
        dawn.performClick().assertIsSelected()
        rule.onNodeWithText(str(R.string.settings_lock_static_apply)).assertIsDisplayed()
        fun savedChoice() = runBlocking { app.settings.flow.first().let { it.lockMode to it.lockSkyId } }
        assertEquals(LockMode.ANIMATED to AppSettings.DEFAULT_FIXED_SKY, savedChoice())
        rule.onNodeWithText(str(R.string.action_cancel)).performClick()
        rule.onAllNodes(hasText(str(R.string.settings_lock_static_apply))).assertCountEquals(0)
        assertEquals(LockMode.ANIMATED to AppSettings.DEFAULT_FIXED_SKY, savedChoice())
    }

    @Test fun applyingTheStagedLockSkySetsThatImageAndSavesItsChoice() {
        configure(LockMode.ANIMATED)
        show { SettingsScreen(it) {} }
        val wm = rule.activity.getSystemService(WallpaperManager::class.java)
        val oldId = wm.getWallpaperId(WallpaperManager.FLAG_LOCK)

        rule.onNodeWithText(str(R.string.settings_lock_static)).performScrollTo().performClick()
        rule.onNodeWithText(str(R.string.sky_0458)).performClick().assertIsSelected()
        assertEquals(oldId, wm.getWallpaperId(WallpaperManager.FLAG_LOCK))

        rule.onNodeWithText(str(R.string.settings_lock_static_apply)).performClick()
        awaitOnMainLooper { saved().lockMode == LockMode.STATIC }
        assertEquals("sky-0458", saved().lockSkyId)
        assertTrue(wm.getWallpaperId(WallpaperManager.FLAG_LOCK) > oldId)
    }

    private fun saved() = runBlocking { app.settings.flow.first() }

    private fun returnFromPicker(result: Int, beforeResult: () -> Unit = {}) {
        val activity = shadowOf(rule.activity)
        val looper = shadowOf(Looper.getMainLooper())
        rule.waitUntil(5_000) {
            looper.idle()
            activity.peekNextStartedActivityForResult() != null
        }
        val started = activity.nextStartedActivityForResult
        assertEquals(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER, started.intent.action)
        rule.runOnIdle {
            beforeResult()
            rule.activity.activityResultRegistry.dispatchResult(started.requestCode, result, null)
        }
    }

    private fun awaitPickerRefresh(vm: SkyViewModel) {
        val settled = AtomicBoolean()
        rule.runOnIdle { vm.viewModelScope.launch { vm.awaitWallpaperPicker(); settled.set(true) } }
        shadowOf(Looper.getMainLooper()).idleFor(1_500, TimeUnit.MILLISECONDS)
        awaitOnMainLooper(10_000) { settled.get() }
    }

    private fun awaitOnMainLooper(timeoutMs: Long = 15_000, condition: () -> Boolean) {
        val looper = shadowOf(Looper.getMainLooper())
        rule.waitUntil(timeoutMs) {
            looper.idle()
            condition()
        }
        rule.waitForIdle()
    }

    @Test fun anAnimatedLockReportedLateUpdatesTheSelectedSettingsRow() {
        configure(LockMode.STATIC)
        lateinit var vm: SkyViewModel
        show { vm = it; SettingsScreen(it) {} }
        val animated = rule.onNodeWithText(str(R.string.settings_lock_animated)).performScrollTo()
        animated.performClick()
        returnFromPicker(Activity.RESULT_OK)
        awaitPickerRefresh(vm)
        assertEquals(LockMode.STATIC, saved().lockMode)

        val engine = Any()
        try {
            LiveEngines.set(engine, WallpaperManager.FLAG_LOCK)
            rule.waitUntil(5_000) {
                rule.waitForIdle()
                saved().lockMode == LockMode.ANIMATED
            }
            animated.assertIsSelected()
        } finally {
            LiveEngines.remove(engine)
        }
    }

    @Test fun aConfirmedAnimatedLockUpdatesSettingsAfterThePhoneSleepsPastTheNoticeDeadline() {
        configure(LockMode.STATIC)
        lateinit var vm: SkyViewModel
        show { vm = it; SettingsScreen(it) {} }
        val animated = rule.onNodeWithText(str(R.string.settings_lock_animated)).performScrollTo()
        animated.performClick()
        returnFromPicker(Activity.RESULT_OK)
        assertEquals(LockMode.STATIC, saved().lockMode)

        val engine = Any()
        try {
            ShadowSystemClock.simulateDeepSleep(Duration.ofSeconds(6))
            LiveEngines.set(engine, WallpaperManager.FLAG_LOCK)
            awaitPickerRefresh(vm)
            assertEquals(LockMode.ANIMATED, saved().lockMode)
            animated.assertIsSelected()
        } finally {
            LiveEngines.remove(engine)
        }
    }

    @Test fun cancellingTheWallpaperPickerKeepsThePreviousLockMode() {
        configure(LockMode.ANIMATED)
        lateinit var vm: SkyViewModel
        show { vm = it; SettingsScreen(it) {} }
        val animated = rule.onNodeWithText(str(R.string.settings_lock_animated)).performScrollTo()
        animated.performClick()
        returnFromPicker(Activity.RESULT_CANCELED)
        awaitPickerRefresh(vm)
        assertEquals(LockMode.ANIMATED, saved().lockMode)
        animated.assertIsSelected()
    }

    @Test fun homeOnlyReportedLateClearsTheAnimatedLockSelection() {
        configure(LockMode.ANIMATED)
        lateinit var vm: SkyViewModel
        show { vm = it; SettingsScreen(it) {} }
        val animated = rule.onNodeWithText(str(R.string.settings_lock_animated)).performScrollTo()
        val engine = Any()
        try {
            LiveEngines.set(engine, WallpaperManager.FLAG_SYSTEM or WallpaperManager.FLAG_LOCK)
            animated.performClick()
            returnFromPicker(Activity.RESULT_OK)
            awaitPickerRefresh(vm)
            assertTrue(vm.applied.value.lock)
            animated.assertIsSelected()

            LiveEngines.set(engine, WallpaperManager.FLAG_SYSTEM)
            rule.waitUntil(5_000) {
                rule.waitForIdle()
                saved().lockMode == LockMode.NONE
            }
            assertTrue(vm.applied.value.home && vm.applied.value.lockKnown)
            animated.assertIsNotSelected()
        } finally {
            LiveEngines.remove(engine)
        }
    }

    @Test fun applyingWallpaperToHomeOnlyFromSkiesDoesNotMarkTheLockAnimated() {
        configure(LockMode.ANIMATED)
        lateinit var vm: SkyViewModel
        show { vm = it; HomeScreen(it, {}, {}, {}) }
        rule.onNodeWithText(str(R.string.home_set_wallpaper)).performClick()
        val engine = Any()
        try {
            LiveEngines.set(engine, WallpaperManager.FLAG_SYSTEM)
            returnFromPicker(Activity.RESULT_OK)
            awaitPickerRefresh(vm)
            assertTrue(vm.applied.value.home)
            assertEquals(LockMode.NONE, saved().lockMode)
        } finally {
            LiveEngines.remove(engine)
        }
    }

    @Test fun applyingWallpaperToLockFromWelcomeSavesAnimatedMode() {
        configure(onboarded = false)
        lateinit var vm: SkyViewModel
        val done = AtomicBoolean()
        show { vm = it; OnboardingScreen(it) { done.set(true) } }
        rule.onNodeWithText(str(R.string.home_set_wallpaper)).performClick()
        returnFromPicker(Activity.RESULT_OK)
        val engine = Any()
        try {
            LiveEngines.set(engine, WallpaperManager.FLAG_LOCK)
            awaitPickerRefresh(vm)
            assertTrue(done.get())
            assertEquals(LockMode.ANIMATED, saved().lockMode)
        } finally {
            LiveEngines.remove(engine)
        }
    }

    @Test fun wallpaperReportedLateFromWelcomeReplacesTheNotAppliedMessage() {
        configure(onboarded = false)
        lateinit var vm: SkyViewModel
        val done = AtomicBoolean()
        show { vm = it; OnboardingScreen(it) { done.set(true) } }
        rule.onNodeWithText(str(R.string.home_set_wallpaper)).performClick()
        returnFromPicker(Activity.RESULT_OK)
        awaitPickerRefresh(vm)
        val notApplied = rule.onNodeWithText(str(R.string.onboarding_not_applied))
        notApplied.assertIsDisplayed()
        assertEquals(false, done.get())

        val engine = Any()
        try {
            LiveEngines.set(engine, WallpaperManager.FLAG_SYSTEM)
            rule.waitUntil(5_000) { done.get() }
            assertEquals(vm.applied.value, vm.welcomeNotice.value)
            assertTrue(vm.welcomeNotice.value?.home == true)
            notApplied.assertDoesNotExist()
        } finally {
            LiveEngines.remove(engine)
        }
    }

    // ---- "Your phone also put it on the lock screen" ----

    /** Sets the wallpaper from Home and lets the phone report [flags] as the screens that now have it. */
    private fun applyFromHome(flags: Int, before: Int = 0): Triple<SkyViewModel, Any, Any?> {
        configure()
        lateinit var vm: SkyViewModel
        show { vm = it; HomeScreen(it, {}, {}, {}) }
        val earlier = if (before != 0) Any().also { LiveEngines.set(it, before) } else null
        if (earlier != null) rule.runOnIdle { vm.refreshApplied() }
        val button = if (before != 0) str(R.string.home_applied_change) else str(R.string.home_set_wallpaper)
        rule.onNodeWithText(button).performClick()
        returnFromPicker(Activity.RESULT_OK)
        val engine = Any()
        LiveEngines.set(engine, flags)
        awaitPickerRefresh(vm)
        return Triple(vm, engine, earlier)
    }

    private fun release(vararg engines: Any?) = engines.forEach { if (it != null) LiveEngines.remove(it) }

    private val both = WallpaperManager.FLAG_SYSTEM or WallpaperManager.FLAG_LOCK

    @Test @Config(qualifiers = "+w411dp-h1400dp")
    fun lockScreenTakenAlongWithHomeIsSaidOnceUnderTheStatusRow() {
        val (_, engine, earlier) = applyFromHome(both)
        try {
            rule.onNodeWithText(str(R.string.home_applied_both)).assertIsDisplayed()
            rule.onNodeWithText(str(R.string.home_lock_also)).assertIsDisplayed()
            rule.onNodeWithText(str(R.string.home_lock_also_choose)).assertIsDisplayed().assertHasClickAction()
            rule.onNodeWithContentDescription(str(R.string.home_lock_also_dismiss)).assertIsDisplayed().assertHasClickAction()
            // Read out as soon as it appears.
            rule.onNode(hasText(str(R.string.home_lock_also)).and(SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion)))
                .assertExists()
        } finally {
            release(engine, earlier)
        }
    }

    @Test @Config(qualifiers = "+w411dp-h1400dp")
    fun theLockNoticeIsDismissedAndDoesNotComeBackUntilTheNextApply() {
        val (vm, engine, earlier) = applyFromHome(both)
        try {
            rule.onNodeWithText(str(R.string.home_lock_also)).assertIsDisplayed()
            rule.onNodeWithContentDescription(str(R.string.home_lock_also_dismiss)).performClick()
            rule.onAllNodes(hasText(str(R.string.home_lock_also))).assertCountEquals(0)
            // The phone keeps reporting the same thing: it stays quiet.
            rule.runOnIdle { vm.refreshApplied() }
            rule.waitForIdle()
            rule.onAllNodes(hasText(str(R.string.home_lock_also))).assertCountEquals(0)
            assertEquals(false, vm.lockAlsoNotice.value)
        } finally {
            release(engine, earlier)
        }
    }

    @Test @Config(qualifiers = "+w411dp-h1400dp")
    fun noLockNoticeWhenTheLockScreenIsNotOurs() {
        val (_, engine, earlier) = applyFromHome(WallpaperManager.FLAG_SYSTEM)
        try {
            rule.onNodeWithText(str(R.string.home_applied_home)).assertIsDisplayed()
            rule.onAllNodes(hasText(str(R.string.home_lock_also))).assertCountEquals(0)
        } finally {
            release(engine, earlier)
        }
    }

    @Test @Config(qualifiers = "+w411dp-h1400dp")
    fun noLockNoticeWhenTheLockScreenWasAlreadyOurs() {
        val (_, engine, earlier) = applyFromHome(both, before = both)
        try {
            rule.onNodeWithText(str(R.string.home_applied_both)).assertIsDisplayed()
            rule.onAllNodes(hasText(str(R.string.home_lock_also))).assertCountEquals(0)
        } finally {
            release(engine, earlier)
        }
    }

    @Test @Config(qualifiers = "+w411dp-h1400dp", shadows = [LockQueryFailingWallpaperManager::class])
    fun noLockNoticeWhenThePickerStartedWithAnUnknownLockScreen() {
        val before = WallpaperActions.applied(app)
        assertFalse(before.lock)
        assertFalse(before.lockKnown)
        val (vm, engine, earlier) = applyFromHome(both)
        try {
            rule.onNodeWithText(str(R.string.home_applied_both)).assertIsDisplayed()
            assertFalse(vm.lockAlsoNotice.value)
        } finally {
            release(engine, earlier)
        }
    }

    @Test @Config(qualifiers = "+w411dp-h1400dp")
    fun aHomeReportAfterTheLockReportCompletesTheNotice() =
        assertLateDestinationCompletesNotice(WallpaperManager.FLAG_LOCK)

    @Test @Config(qualifiers = "+w411dp-h1400dp")
    fun aLockReportAfterTheHomeReportCompletesTheNotice() =
        assertLateDestinationCompletesNotice(WallpaperManager.FLAG_SYSTEM)

    private fun assertLateDestinationCompletesNotice(first: Int) {
        val (vm, engine, earlier) = applyFromHome(first)
        try {
            assertFalse(vm.lockAlsoNotice.value)
            LiveEngines.set(engine, both)
            awaitOnMainLooper(5_000) { vm.lockAlsoNotice.value }
            rule.onNodeWithText(str(R.string.home_lock_also)).assertIsDisplayed()
        } finally {
            release(engine, earlier)
        }
    }

    @Test @Config(qualifiers = "+w411dp-h1400dp", shadows = [ReportingWallpaperManager::class])
    fun aLateSharedLockReportedOnlyByWallpaperManagerCompletesTheNotice() {
        configure()
        val wallpaper = reportingWallpaperManager()
        lateinit var vm: SkyViewModel
        show { vm = it; HomeScreen(it, {}, {}, {}) }
        rule.onNodeWithText(str(R.string.home_set_wallpaper)).performClick()
        returnFromPicker(Activity.RESULT_OK) { wallpaper.homeInfo = skyHoursWallpaperInfo() }
        awaitPickerRefresh(vm)
        rule.onNodeWithText(str(R.string.home_applied_home)).assertIsDisplayed()
        assertFalse(vm.lockAlsoNotice.value)

        wallpaper.lockId = -1
        val looper = shadowOf(Looper.getMainLooper())
        rule.waitUntil(5_000) {
            looper.idleFor(100, TimeUnit.MILLISECONDS)
            vm.lockAlsoNotice.value
        }
        rule.onNodeWithText(str(R.string.home_lock_also)).assertIsDisplayed()
    }

    @Test @Config(qualifiers = "+w411dp-h1400dp")
    fun anExternalLockChangeAfterThePickerWindowDoesNotTriggerTheNotice() {
        val (vm, engine, earlier) = applyFromHome(WallpaperManager.FLAG_SYSTEM)
        try {
            shadowOf(Looper.getMainLooper()).idleFor(6, TimeUnit.SECONDS)
            LiveEngines.set(engine, both)
            rule.onNodeWithText(str(R.string.home_applied_both)).assertIsDisplayed()
            assertFalse(vm.lockAlsoNotice.value)
            assertEquals(LockMode.NONE, saved().lockMode)
        } finally {
            release(engine, earlier)
        }
    }

    @Test @Config(qualifiers = "+w411dp-h1400dp", shadows = [ReportingWallpaperManager::class])
    fun onlyAConfirmedExternalLockReplacementClearsThePendingNotice() {
        configure()
        val wallpaper = reportingWallpaperManager()
        lateinit var vm: SkyViewModel
        show { vm = it; HomeScreen(it, {}, {}, {}) }
        rule.onNodeWithText(str(R.string.home_set_wallpaper)).performClick()
        returnFromPicker(Activity.RESULT_OK) {
            wallpaper.homeInfo = skyHoursWallpaperInfo()
            wallpaper.lockId = -1
        }
        awaitPickerRefresh(vm)
        val notice = rule.onNodeWithText(str(R.string.home_lock_also))
        notice.assertIsDisplayed()
        shadowOf(Looper.getMainLooper()).idleFor(6, TimeUnit.SECONDS)

        wallpaper.lockId = null
        rule.runOnIdle {
            assertFalse(vm.refreshApplied().lockKnown)
            assertTrue(vm.lockAlsoNotice.value)
        }
        wallpaper.lockId = -1
        rule.runOnIdle { vm.refreshApplied() }
        notice.assertIsDisplayed()

        wallpaper.lockId = 1
        rule.runOnIdle {
            val applied = vm.refreshApplied()
            assertTrue(applied.lockKnown)
            assertFalse(applied.lock)
            assertFalse(vm.lockAlsoNotice.value)
        }
        wallpaper.lockId = -1
        rule.runOnIdle { vm.refreshApplied() }
        rule.onNodeWithText(str(R.string.home_applied_both)).assertIsDisplayed()
        notice.assertDoesNotExist()
    }

    private fun reportingWallpaperManager(): ReportingWallpaperManager =
        Shadow.extract(WallpaperManager.getInstance(app))

    private fun skyHoursWallpaperInfo(): WallpaperInfo {
        val service = app.packageManager.getServiceInfo(
            WallpaperActions.component(app), PackageManager.ComponentInfoFlags.of(PackageManager.GET_META_DATA.toLong()),
        )
        return WallpaperInfo(app, ResolveInfo().apply { serviceInfo = service })
    }

    @Implements(WallpaperManager::class)
    class ReportingWallpaperManager : ShadowWallpaperManager() {
        var homeInfo: WallpaperInfo? = null
        var lockId: Int? = 1

        @Implementation
        protected fun getWallpaperInfo(which: Int): WallpaperInfo? =
            if (which == WallpaperManager.FLAG_SYSTEM) homeInfo else null

        @Implementation
        override fun getWallpaperId(which: Int): Int =
            if (which == WallpaperManager.FLAG_LOCK) lockId ?: throw SecurityException() else super.getWallpaperId(which)
    }

    @Test @Config(qualifiers = "+w411dp-h1400dp")
    fun cancellingChangeKeepsTheNoticeAndReplacingTheLockFromDetailsClearsIt() {
        val (vm, engine, earlier) = applyFromHome(both)
        try {
            val notice = rule.onNodeWithText(str(R.string.home_lock_also))
            rule.onNodeWithText(str(R.string.home_applied_change)).performClick()
            notice.assertIsDisplayed()
            returnFromPicker(Activity.RESULT_CANCELED)
            awaitPickerRefresh(vm)
            notice.assertIsDisplayed()

            val name = str(R.string.sky_0458)
            rule.onNode(hasText(name).and(hasContentDescription(name, substring = true))).performClick()
            val apply = rule.onNodeWithText(str(R.string.detail_as_image))
            apply.performClick()
            rule.onNodeWithText(str(R.string.action_cancel)).performClick()
            assertTrue(vm.lockAlsoNotice.value)

            apply.performClick()
            rule.onNodeWithText(str(R.string.detail_replace_confirm)).performClick()
            awaitOnMainLooper { !vm.lockAlsoNotice.value }
            assertEquals(LockMode.STATIC, saved().lockMode)
            assertEquals("sky-0458", saved().lockSkyId)

            LiveEngines.set(engine, WallpaperManager.FLAG_SYSTEM)
            rule.waitUntil(5_000) { !vm.applied.value.lock }
            LiveEngines.set(engine, both)
            rule.onNodeWithText(str(R.string.home_applied_both)).assertIsDisplayed()
            notice.assertDoesNotExist()
        } finally {
            release(engine, earlier)
        }
    }

    @Test @Config(qualifiers = "+w411dp-h1400dp")
    fun chooseAnotherLockImageOpensTheStillSkyListAndReplacesTheLiveLock() {
        val (vm, engine, earlier) = applyFromHome(both)
        try {
            rule.onNodeWithText(str(R.string.home_lock_also_choose)).performClick()
            rule.onNodeWithText(str(R.string.settings_lock_sky_title)).assertIsDisplayed()
            rule.onNode(hasText(str(R.string.sky_0458)).and(hasAnyAncestor(isDialog()))).performClick().assertIsSelected()
            rule.onNodeWithText(str(R.string.settings_lock_static_apply)).performClick()
            awaitOnMainLooper { saved().lockMode == LockMode.STATIC }
            assertEquals("sky-0458", saved().lockSkyId)
            awaitOnMainLooper { !vm.lockAlsoNotice.value }
            rule.onAllNodes(hasText(str(R.string.home_lock_also))).assertCountEquals(0)
        } finally {
            release(engine, earlier)
        }
    }

    // ---- the PNG copy shows today's sky, the still wallpapers stay generic ----

    @Test
    @Config(qualifiers = "w412dp-h915dp-port-mdpi", shadows = [CopyingWallpaperManager::class])
    fun aPngCopyUsesTodaysStateAndTheStillImagesStayGeneric() {
        configure()
        val settings = AppSettings(grain = false)
        val sky = app.palette.require("sky-2330")
        val generic = SkySchedule.fixedState(app.celestial, sky)
        val today = generic.copy(
            moon = MoonPhase.lookAt(Instant.parse("2026-12-04T22:00:00Z")),
            moonOpacity = 1f, moonX = 0.5f, moonY = 0.3f,
        )
        val todayPreview = SkyTilePreview(today, DatedTime(sky.minutes, LocalDate.of(2026, 12, 5)),
            instant = Instant.parse("2026-12-04T22:00:00Z"))
        val preview = mutableStateOf<SkyTilePreview?>(todayPreview)
        val currentSettings = mutableStateOf(settings)
        val message = AtomicReference<String>()
        show { vm ->
            SkyDetailBody(vm, sky, currentSettings.value, sky.minutes, { message.set(it.message) }, preview = preview.value)
        }

        fun savePng(name: String, whilePickerIsOpen: () -> Unit = {}): Bitmap {
            message.set(null)
            val uri = Uri.parse("content://es.skyhours.test/$name.png")
            val output = ByteArrayOutputStream()
            shadowOf(rule.activity.contentResolver).registerOutputStream(uri, output)
            rule.onNodeWithText(str(R.string.detail_save_png)).performScrollTo().performClick()
            val document = shadowOf(rule.activity).nextStartedActivityForResult
            assertEquals(Intent.ACTION_CREATE_DOCUMENT, document.intent.action)
            assertEquals("image/png", document.intent.type)
            whilePickerIsOpen()
            rule.runOnIdle {
                rule.activity.activityResultRegistry.dispatchResult(document.requestCode, Activity.RESULT_OK, Intent().setData(uri))
            }
            rule.waitUntil(15_000) { message.get() != null }
            assertEquals(str(R.string.detail_save_done), message.get())
            val bytes = output.toByteArray()
            return BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        }

        val (width, height) = WallpaperActions.imageSize(rule.activity)
        fun render(state: SkyState) = createBitmap(width, height).also {
            app.renderer.draw(Canvas(it), width.toFloat(), height.toFloat(), state, settings.renderOptions())
        }
        val expectedToday = render(today)
        val expectedStill = render(generic)
        assertFalse(expectedToday.sameAs(expectedStill))
        assertTrue("The document contains the tile's sky", savePng("today").sameAs(expectedToday))
        val tomorrowTime = checkNotNull(todayPreview.instant).plusSeconds(86_400)
        val tomorrow = today.copy(moon = MoonPhase.lookAt(tomorrowTime), moonX = 0.25f)
        val openedToday = savePng("across-midnight") {
            rule.runOnIdle {
                preview.value = SkyTilePreview(tomorrow, DatedTime(sky.minutes, LocalDate.of(2026, 12, 6)),
                    instant = tomorrowTime)
                currentSettings.value = settings.copy(grain = true, oledNight = true)
            }
            rule.waitForIdle()
        }
        assertTrue("The document uses the preview and options captured when opening the picker",
            openedToday.sameAs(expectedToday))
        rule.runOnIdle { currentSettings.value = settings }
        rule.runOnIdle { preview.value = null }
        assertTrue("A missing preview saves the generic sky", savePng("no-preview").sameAs(expectedStill))
        rule.runOnIdle { preview.value = SkyTilePreview(generic, time = null) }
        assertTrue("A tile without a time today saves the generic sky", savePng("no-time").sameAs(expectedStill))
        rule.runOnIdle { preview.value = todayPreview }

        val wallpaper = shadowOf(rule.activity.getSystemService(WallpaperManager::class.java))
        val targets = listOf(
            Triple(R.string.detail_target_home, WallpaperManager.FLAG_SYSTEM, R.string.detail_image_done_home),
            Triple(R.string.detail_target_lock, WallpaperManager.FLAG_LOCK, R.string.detail_image_done_lock),
        )
        for ((target, flag, done) in targets) {
            message.set(null)
            rule.onNodeWithText(str(target)).performScrollTo().performClick()
            rule.onNodeWithText(str(R.string.detail_as_image)).performScrollTo().performClick()
            rule.onNodeWithText(str(R.string.detail_replace_confirm)).assertDoesNotExist()
            awaitOnMainLooper { message.get() != null }
            assertEquals(str(done), message.get())
            assertTrue("The still wallpaper uses the generic sky", wallpaper.getBitmap(flag)?.sameAs(expectedStill) == true)
        }
    }

    @Test fun theSheetOffersTheStillImageOnlyWhenItLooksDifferentFromTodaysSky() {
        configure()
        val sky = app.palette.require("sky-2330")
        val generic = SkySchedule.fixedState(app.celestial, sky)
        val today = generic.copy(moon = MoonPhase.lookAt(Instant.parse("2026-12-04T22:00:00Z")),
            moonOpacity = 1f, moonX = 0.5f, moonY = 0.3f)
        assertTrue(previewDiffers(today, generic.copy(moonOpacity = 0f)))
        assertFalse(previewDiffers(generic, generic))
        // A moon that is not in either image does not matter.
        assertFalse(previewDiffers(generic.copy(moonOpacity = 0f, moonX = 0.1f), generic.copy(moonOpacity = 0f, moonX = 0.9f)))
        // The real moon's tilt and the warm bodies at the horizon are things the still image does not have.
        val shown = generic.copy(moonOpacity = 1f)
        assertTrue(previewDiffers(shown.copy(moon = shown.moon.copy(tiltDegrees = 30f)), shown))
        assertTrue(previewDiffers(shown.copy(moonWarmth = 0.4f), shown))
        assertTrue(previewDiffers(shown.copy(sunOpacity = 1f, sunWarmth = 0.4f), shown.copy(sunOpacity = 1f)))
        assertFalse(previewDiffers(shown.copy(sunOpacity = 0f, sunWarmth = 0.4f), shown.copy(sunOpacity = 0f)))
        val preview = mutableStateOf<SkyTilePreview?>(null)
        show { vm -> SkyDetailBody(vm, sky, AppSettings(), sky.minutes, {}, preview = preview.value) }
        val label = str(R.string.detail_preview_today)
        rule.onAllNodes(hasText(label)).assertCountEquals(0)
        rule.runOnIdle { preview.value = SkyTilePreview(generic, DatedTime(sky.minutes, LocalDate.of(2026, 12, 5))) }
        rule.onAllNodes(hasText(label)).assertCountEquals(0)
        rule.runOnIdle { preview.value = SkyTilePreview(today, DatedTime(sky.minutes, LocalDate.of(2026, 12, 5))) }
        rule.onAllNodes(hasText(label)).assertCountEquals(1)
    }

    @Test @Config(qualifiers = "w412dp-h915dp-port-mdpi", shadows = [CopyingWallpaperManager::class])
    fun theStillImagePreviewShowsExactlyWhatIsSavedAndNeedsNoExtraRoom() {
        configure()
        val settings = AppSettings(grain = false)
        val sky = app.palette.require("sky-2330")
        val generic = SkySchedule.fixedState(app.celestial, sky)
        val today = generic.copy(moon = MoonPhase.lookAt(Instant.parse("2026-12-04T22:00:00Z")),
            moonOpacity = 1f, moonX = 0.5f, moonY = 0.3f)
        val preview = SkyTilePreview(today, DatedTime(sky.minutes, LocalDate.of(2026, 12, 5)),
            instant = Instant.parse("2026-12-04T22:00:00Z"))
        val message = AtomicReference<String>()
        show { vm -> SkyDetailBody(vm, sky, settings, sky.minutes, { message.set(it.message) }, preview = preview) }

        val name = str(R.string.sky_2330)
        val radio = SemanticsMatcher.expectValue(SemanticsProperties.Role, androidx.compose.ui.semantics.Role.RadioButton)
        val todayChip = rule.onNode(radio.and(hasText(str(R.string.detail_preview_today))))
        val stillChip = rule.onNode(radio.and(hasText(str(R.string.detail_preview_still))))
        // The two choices are one group of radio-like options; today's sky is the one shown first.
        todayChip.assertIsSelected()
        stillChip.assertIsNotSelected()
        rule.onNodeWithContentDescription(str(R.string.detail_preview_group_cd)).assertExists()
        rule.onNodeWithContentDescription(str(R.string.detail_preview_cd_today, name)).assertExists()
        rule.onNodeWithText(str(R.string.detail_image_hint_today)).assertExists()
        val heightBefore = rule.onNodeWithContentDescription(str(R.string.detail_preview_cd_today, name))
            .fetchSemanticsNode().size
        val buttonTop = rule.onNodeWithText(str(R.string.detail_as_image)).fetchSemanticsNode().boundsInRoot.top

        stillChip.performClick()
        stillChip.assertIsSelected()
        todayChip.assertIsNotSelected()
        val still = rule.onNodeWithContentDescription(str(R.string.detail_preview_cd_still, name))
        assertEquals(heightBefore, still.fetchSemanticsNode().size)
        assertEquals(buttonTop, rule.onNodeWithText(str(R.string.detail_as_image)).fetchSemanticsNode().boundsInRoot.top, 0.5f)
        rule.onNodeWithText(str(R.string.detail_image_hint)).assertExists()
        rule.onNodeWithText(str(R.string.detail_save_png_hint)).assertExists()
        rule.onNodeWithText(str(R.string.detail_save_png_hint_today)).assertDoesNotExist()

        val (width, height) = WallpaperActions.imageSize(rule.activity)
        fun render(state: SkyState) = createBitmap(width, height).also {
            app.renderer.draw(Canvas(it), width.toFloat(), height.toFloat(), state, settings.renderOptions())
        }
        fun savePng(name: String): Bitmap {
            message.set(null)
            val uri = Uri.parse("content://es.skyhours.test/$name.png")
            val output = ByteArrayOutputStream()
            shadowOf(rule.activity.contentResolver).registerOutputStream(uri, output)
            rule.onNodeWithText(str(R.string.detail_save_png)).performScrollTo().performClick()
            val document = shadowOf(rule.activity).nextStartedActivityForResult
            rule.runOnIdle {
                rule.activity.activityResultRegistry.dispatchResult(document.requestCode, Activity.RESULT_OK, Intent().setData(uri))
            }
            rule.waitUntil(15_000) { message.get() != null }
            val bytes = output.toByteArray()
            return BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        }
        assertTrue("With the still image shown, the copy is the still image", savePng("still").sameAs(render(generic)))

        // The image applied as wallpaper is the one that was on screen.
        rule.onNodeWithText(str(R.string.detail_target_home)).performScrollTo().performClick()
        rule.onNodeWithText(str(R.string.detail_as_image)).performScrollTo().performClick()
        awaitOnMainLooper { message.get() == str(R.string.detail_image_done_home) }
        val wallpaper = shadowOf(rule.activity.getSystemService(WallpaperManager::class.java))
        assertTrue(wallpaper.getBitmap(WallpaperManager.FLAG_SYSTEM)?.sameAs(render(generic)) == true)

        todayChip.performClick()
        todayChip.assertIsSelected()
        rule.onNodeWithText(str(R.string.detail_image_hint_today)).assertExists()
        assertTrue("With today's sky shown, the copy is today's sky", savePng("today").sameAs(render(today)))
    }

    @Implements(WallpaperManager::class)
    class CopyingWallpaperManager : ShadowWallpaperManager() {
        @Implementation
        override fun setBitmap(bitmap: Bitmap, crop: Rect?, allowBackup: Boolean, which: Int): Int =
            super.setBitmap(bitmap.copy(Bitmap.Config.ARGB_8888, false), crop, allowBackup, which)
    }

    @Test fun thePngHintSaysTodaysMoonOnlyWhenTheTileHasATodayState() {
        configure()
        val sky = app.palette.require("sky-1204")
        val preview = mutableStateOf<SkyTilePreview?>(null)
        show { vm ->
            SkyDetailBody(vm, sky, AppSettings(), 12 * 60 + 4, {}, preview = preview.value)
        }
        rule.onNodeWithText(str(R.string.detail_save_png_hint)).assertExists()
        rule.onNodeWithText(str(R.string.detail_save_png_hint_today)).assertDoesNotExist()
        rule.runOnIdle {
            preview.value = SkyTilePreview(SkySchedule.fixedState(app.celestial, sky), DatedTime(12 * 60 + 4, LocalDate.of(2026, 12, 5)))
        }
        rule.onNodeWithText(str(R.string.detail_save_png_hint_today)).assertExists()
        rule.onNodeWithText(str(R.string.detail_save_png_hint)).assertDoesNotExist()
    }

    // ---- a sky whose time falls in the hour the clocks skip ----

    @Test @Config(qualifiers = "+en-rUS-w411dp-h1400dp")
    fun anActiveClockGapTileGivesItsFullVisibleAndSpokenLabelsInEnglish() = assertActiveClockGapTile(
        "Astronomical Dawn", "No set time · now", "Astronomical Dawn, no set time. This is the current sky.",
    )

    @Test @Config(qualifiers = "+es-rES-w411dp-h1400dp")
    fun anActiveClockGapTileGivesItsFullVisibleAndSpokenLabelsInSpanish() = assertActiveClockGapTile(
        "Alba astronómica", "Sin hora · ahora", "Alba astronómica, sin hora. Es el cielo actual.",
    )

    private fun assertActiveClockGapTile(name: String, visibleLabel: String, spokenLabel: String) {
        runBlocking {
            app.settings.update {
                AppSettings(
                    onboarded = true, scheduleChosen = true, schedule = ScheduleKind.CUSTOM,
                    customMinutes = mapOf("sky-0458" to 150, "sky-0612" to 210),
                )
            }
        }
        val zone = ZoneId.of("Europe/Madrid")
        val clock = Clock.fixed(ZonedDateTime.parse("2026-03-29T01:45+01:00[Europe/Madrid]").toInstant(), zone)
        show { CompositionLocalProvider(LocalSkyClock provides clock) { HomeScreen(it, {}, {}, {}) } }
        rule.onNode(hasText(name).and(hasText(visibleLabel)).and(hasContentDescription(spokenLabel)))
            .assertIsDisplayed().performClick()
        rule.onNode(hasText(visibleLabel).and(hasAnyAncestor(isDialog()))).assertIsDisplayed()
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
        val sky = app.palette.require("sky-0458")
        val details = mutableStateOf(AppSettings(fixed = true, fixedSkyId = sky.id))
        val now = mutableStateOf(ZonedDateTime.parse("2026-06-21T12:00+02:00[Arctic/Longyearbyen]"))
        show { vm ->
            val settings = details.value
            val grid = vm.skyGrid(settings, now.value)
            val preview = grid.tiles.getValue(sky.id)
            SkyDetailBody(vm, sky, settings, preview.time?.minutes, {}, preview = preview)
        }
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
        rule.runOnIdle {
            details.value = AppSettings(
                schedule = ScheduleKind.SUN, latitude = 78.2232, longitude = 15.6469,
                placeName = "Longyearbyen, Svalbard", placeZone = "Arctic/Longyearbyen",
            )
        }
        rule.onNodeWithText(skipped).assertIsDisplayed()
        rule.onNodeWithText(why).assertIsDisplayed()
        rule.onNodeWithText(str(R.string.detail_image_hint)).assertExists()
        rule.onNodeWithText(str(R.string.detail_image_hint_today)).assertDoesNotExist()
        rule.onAllNodes(hasText(original)).assertCountEquals(0)
        rule.runOnIdle {
            now.value = ZonedDateTime.parse("2026-03-29T12:00+02:00[Europe/Madrid]")
            details.value = AppSettings(schedule = ScheduleKind.CUSTOM, customMinutes = mapOf(sky.id to 150))
        }
        rule.onNodeWithText(original).assertIsDisplayed()
        rule.onNodeWithText(str(R.string.detail_skipped_clock_change)).assertIsDisplayed()
        // A clock change is not a skipped day: the sky simply has no set time today.
        rule.onNodeWithText(str(R.string.no_time_today)).assertIsDisplayed()
        rule.onAllNodes(hasText(skipped)).assertCountEquals(0)
    }

    @Test @Config(qualifiers = "+es-rES")
    fun savingAPngCopyIsTheQuietestOfTheThreeActionsAndOpensTheSystemFilePicker() {
        configure()
        val sky = app.palette.require("sky-1204")
        show { SkyDetailBody(it, sky, AppSettings(), 12 * 60 + 4, {}) }
        val top = { id: Int -> rule.onNodeWithText(str(id)).fetchSemanticsNode().boundsInRoot.top }
        // The save action and its hint come after the controls for setting the wallpaper.
        assertTrue(top(R.string.detail_pin) < top(R.string.detail_as_image))
        assertTrue(top(R.string.detail_as_image) < top(R.string.detail_save_png))
        assertTrue(top(R.string.detail_save_png) < top(R.string.detail_save_png_hint))
        val save = rule.onNodeWithText(str(R.string.detail_save_png))
        save.assertIsDisplayed().assertHasClickAction().assertIsEnabled()
        save.performClick()
        val started = org.robolectric.Shadows.shadowOf(rule.activity).nextStartedActivityForResult
        assertEquals(android.content.Intent.ACTION_CREATE_DOCUMENT, started.intent.action)
        assertEquals("image/png", started.intent.type)
        val title = started.intent.getStringExtra(android.content.Intent.EXTRA_TITLE)!!
        assertTrue(title, Regex("sky-hours-mediodia-[0-9]+x[0-9]+\\.png").matches(title))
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

    @Test
    @Config(qualifiers = "+en-rUS")
    fun openingPrivacyUsesTheSpanishAppLocaleWithAnEnglishSystem() {
        configure()
        val localized = ContextThemeWrapper(rule.activity, 0).apply {
            applyOverrideConfiguration(Configuration().apply { setLocales(LocaleList.forLanguageTags("es-MX")) })
        }
        assertEquals("en", Resources.getSystem().configuration.locales[0].language)
        assertEquals("es", localized.resources.configuration.locales[0].language)
        show { vm ->
            CompositionLocalProvider(
                LocalContext provides localized,
                LocalResources provides localized.resources,
                LocalConfiguration provides localized.resources.configuration,
            ) { SettingsScreen(vm) {} }
        }
        rule.onNodeWithText("Política de privacidad").performScrollTo().performClick()
        val opened = shadowOf(rule.activity).nextStartedActivity
        assertEquals(Intent.ACTION_VIEW, opened.action)
        assertEquals("https://skyhours.mainshai.com/es/privacy/", opened.dataString)
    }

    @Test fun privacyUsesSpanishForAnySpanishAppLocale() {
        assertEquals("https://skyhours.mainshai.com/es/privacy/", privacyUrl(Locale.forLanguageTag("es-ES")))
        assertEquals("https://skyhours.mainshai.com/es/privacy/", privacyUrl(Locale.forLanguageTag("es-MX")))
        assertEquals("https://skyhours.mainshai.com/privacy/", privacyUrl(Locale.ENGLISH))
    }
}
