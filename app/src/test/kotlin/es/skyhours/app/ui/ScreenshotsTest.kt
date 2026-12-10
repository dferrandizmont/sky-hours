package es.skyhours.app.ui

import android.app.Application
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.test.core.app.ApplicationProvider
import es.skyhours.app.SkyHoursApp
import es.skyhours.app.R
import es.skyhours.app.data.AppSettings
import es.skyhours.app.data.LockMode
import es.skyhours.app.sky.ScheduleKind
import es.skyhours.app.ui.theme.SkyHoursTheme
import java.io.File
import java.time.Clock
import java.time.ZonedDateTime
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Renders every screen on the JVM (Robolectric native graphics) to app/build/preview/ui-*.png.
 * It is also a smoke test: composition, DataStore and the view model must not crash.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-port-xxhdpi")
class ScreenshotsTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val app get() = ApplicationProvider.getApplicationContext<Application>() as SkyHoursApp
    private val out = File("build/preview").apply { mkdirs() }
    private val previewTime = ZonedDateTime.parse("2026-12-05T12:00+01:00[Europe/Madrid]")

    private fun configure(transform: (AppSettings) -> AppSettings) = runBlocking { app.settings.update(transform) }

    private fun shot(name: String, dialog: Boolean = false, content: @androidx.compose.runtime.Composable (SkyViewModel) -> Unit) {
        lateinit var vm: SkyViewModel
        rule.setContent {
            vm = androidx.lifecycle.viewmodel.compose.viewModel()
            SkyHoursTheme { content(vm) }
        }
        await(timeoutMs = 5_000) { vm.settings.value != null }
        rule.waitForIdle()
        Thread.sleep(300)
        rule.waitForIdle()
        val frame = if (dialog) rule.onNode(isDialog()) else rule.onRoot()
        val bmp = frame.captureToImage().asAndroidBitmap()
        File(out, "ui-$name.png").outputStream().use { bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        assertTrue(bmp.width > 100 && bmp.height > 100)
    }

    @Test fun onboarding() = shot("onboarding") { OnboardingScreen(it) {} }

    @Test fun home() {
        configure { it.copy(onboarded = true) }
        val clock = Clock.fixed(previewTime.toInstant(), previewTime.zone)
        shot("home") {
            CompositionLocalProvider(LocalSkyClock provides clock) { HomeScreen(it, {}, {}, {}) }
        }
    }

    private fun configureValencia(automatic: Boolean) = configure {
        AppSettings(
            onboarded = true, schedule = ScheduleKind.SUN, latitude = 39.4699, longitude = -0.3763,
            placeName = "Valencia, Spain", placeAuto = automatic, placeZone = java.time.ZoneId.systemDefault().id.takeIf { automatic },
        )
    }

    @Test fun homeShowsTheAutomaticPlace() {
        configureValencia(automatic = true)
        shot("home-auto-place") { HomeScreen(it, {}, {}, {}) }
        rule.onNodeWithText("Valencia, based on your time zone · Change").assertExists()
    }

    @Test fun sunScreenShowsTheAutomaticPlace() {
        configureValencia(automatic = true)
        shot("sun-auto-place") { SunScreen(it) {} }
        rule.onNodeWithText("Valencia, based on your time zone · Change").assertExists()
    }

    @Test fun homeShowsTheManualPlace() {
        configureValencia(automatic = false)
        val vm = open(reset = false) { HomeScreen(it, {}, {}, {}) }
        await { vm.settings.value?.hasPlace == true }
        rule.onNodeWithText("Valencia · Change").assertExists()
        rule.onNodeWithText("Valencia, based on your time zone · Change").assertDoesNotExist()
    }

    @Test fun sunScreenShowsTheManualPlace() {
        configureValencia(automatic = false)
        open(reset = false) { SunScreen(it) {} }
        rule.onNodeWithText("Valencia, Spain").assertExists()
        rule.onNodeWithText("Valencia, based on your time zone · Change").assertDoesNotExist()
    }

    @Test fun modeAuto() {
        configure { it.copy(fixed = false, schedule = ScheduleKind.SUN, latitude = 39.47, longitude = -0.38, placeName = "Valencia, Spain") }
        shot("mode-auto") { ModeScreen(it, {}, {}, {}) }
    }

    @Test fun modeFixed() {
        configure { it.copy(fixed = true, fixedSkyId = "sky-2330") }
        shot("mode-fixed") { ModeScreen(it, {}, {}, {}) }
    }

    @Test fun custom() {
        configure { it.copy(customMinutes = mapOf("sky-0647" to 7 * 60 + 5, "sky-1822" to 19 * 60)) }
        shot("custom") { CustomScreen(it) {} }
    }

    @Test fun sun() {
        configure { it.copy(latitude = 39.4699, longitude = -0.3763, placeName = "Valencia, Spain", schedule = ScheduleKind.SUN) }
        shot("sun") { SunScreen(it) {} }
    }

    @Test fun settings() {
        configure { it.copy(lockMode = LockMode.STATIC) }
        shot("settings") { SettingsScreen(it) {} }
    }

    @Test fun detail() {
        configure { AppSettings() }
        shot("detail", dialog = true) { vm ->
            val s = vm.settings.collectAsState().value ?: return@shot
            val sky = vm.palette.require("sky-2330")
            val preview = vm.skyGrid(s, previewTime).tiles.getValue(sky.id)
            SkyDetailSheet(vm, sky, s, preview, previewTime.toLocalDate(), {}, {})
        }
        rule.onNodeWithText(rule.activity.getString(R.string.detail_image_hint_today)).assertExists()
    }

    // ---- a few interactions --------------------------------------------------------------------

    private fun open(reset: Boolean = true, content: @androidx.compose.runtime.Composable (SkyViewModel) -> Unit): SkyViewModel {
        if (reset) configure { AppSettings() } // DataStore outlives a test in the same JVM: start from the defaults
        lateinit var vm: SkyViewModel
        rule.setContent {
            vm = androidx.lifecycle.viewmodel.compose.viewModel()
            SkyHoursTheme { content(vm) }
        }
        await(timeoutMs = 5_000) { vm.settings.value != null }
        rule.waitForIdle()
        return vm
    }

    /** DataStore answers from its own thread and the main looper is paused: idle it while polling. */
    private fun await(timeoutMs: Long = 20_000, condition: () -> Boolean) {
        val end = System.currentTimeMillis() + timeoutMs
        val looper = shadowOf(Looper.getMainLooper())
        while (!condition()) {
            check(System.currentTimeMillis() < end) { "condition not met in $timeoutMs ms" }
            looper.idle()
            rule.waitForIdle()
            Thread.sleep(25)
        }
    }

    @Test fun fixedSegmentedButtonPinsTheMode() {
        val vm = open { ModeScreen(it, {}, {}, {}) }
        rule.onNodeWithText("Fixed").performClick()
        await { vm.settings.value?.fixed == true }
        rule.onNodeWithText("Midnight").assertExists()
        rule.onNodeWithText("Blue Hour").performClick()
        await { vm.settings.value?.fixedSkyId == "sky-0612" }
    }

    @Test fun customTimeDialogOpens() {
        open { CustomScreen(it) {} }
        rule.onNodeWithText("Golden Hour").performClick()
        rule.onNodeWithText("Time for Golden Hour").assertExists()
        rule.onNodeWithText("OK").assertIsEnabled()
        rule.onNodeWithText("Cancel").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Time for Golden Hour").assertDoesNotExist()
    }

    @Test fun citySearchFindsAnAccentedCity() {
        val vm = open { SunScreen(it, chooseCity = true) {} }
        await(60_000) { vm.cities.value != null }
        val hits = vm.cities.value!!.search("malaga")
        assertTrue(hits.first().name.startsWith("M"))
        assertTrue(hits.first().countryCode == "ES")
    }
}
