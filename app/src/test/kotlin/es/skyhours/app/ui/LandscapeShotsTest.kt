package es.skyhours.app.ui

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Surface
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import es.skyhours.app.R
import es.skyhours.app.SkyHoursApp
import es.skyhours.app.data.AppSettings
import es.skyhours.app.data.LockMode
import es.skyhours.app.sky.ScheduleKind
import es.skyhours.app.ui.theme.SkyHoursTheme
import java.io.File
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The screens in landscape on a Pixel 7 (914 x 411 dp): app/build/preview/ui-landscape/<screen>.png. What is
 * rendered is exactly the window, so what is cut off is what a person would have to scroll to.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w914dp-h411dp-land-xhdpi")
class LandscapeShotsTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val app get() = ApplicationProvider.getApplicationContext<Application>() as SkyHoursApp
    private val out = File("build/preview/ui-landscape").apply { mkdirs() }

    private fun configure(transform: (AppSettings) -> AppSettings) = runBlocking { app.settings.update { transform(AppSettings()) } }

    private fun configureValencia(zone: ZoneId = ZoneId.systemDefault()) = configure {
        it.copy(
            onboarded = true, schedule = ScheduleKind.SUN, latitude = 39.4699, longitude = -0.3763,
            placeName = "Valencia, Spain", placeAuto = true, placeZone = zone.id,
            lockMode = LockMode.STATIC, scheduleChosen = false,
        )
    }

    private fun save(name: String) {
        rule.waitForIdle()
        Thread.sleep(300)
        rule.waitForIdle()
        val bmp = rule.onRoot().captureToImage().asAndroidBitmap()
        File(out, "$name.png").outputStream().use { bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        assertTrue(bmp.width > 100 && bmp.height > 100)
    }

    private fun show(name: String, content: @androidx.compose.runtime.Composable (SkyViewModel) -> Unit, after: () -> Unit = {}) {
        lateinit var vm: SkyViewModel
        rule.setContent {
            vm = androidx.lifecycle.viewmodel.compose.viewModel()
            SkyHoursTheme { content(vm) }
        }
        rule.waitUntil(5_000) { vm.settings.value != null }
        save(name)
        after()
    }

    @Test fun onboarding() {
        configure { it }
        show("onboarding", { OnboardingScreen(it) {} })
    }

    @Test fun home() {
        configureValencia()
        show("home", { HomeScreen(it, {}, {}, {}) }, after = {
            rule.onNode(hasScrollAction()).performScrollToIndex(3)
            save("home-scrolled-to-skies")
        })
    }

    @Test @Config(qualifiers = "w580dp-h320dp-land-xhdpi") fun homeSmallWindow() = home("home-580x320")

    @Test @Config(qualifiers = "w960dp-h540dp-land-xhdpi") fun homeTabletWindow() = home("home-960x540")

    @Test @Config(qualifiers = "w580dp-h320dp-land-xhdpi") fun detailSmallWindow() = detail("detail-580x320")

    @Test @Config(qualifiers = "w960dp-h540dp-land-xhdpi") fun detailTabletWindow() = detail("detail-960x540")

    private fun home(name: String) {
        configureValencia()
        show(name, { HomeScreen(it, {}, {}, {}) }, after = {
            rule.onNode(hasScrollAction()).performScrollToIndex(4)
            save("$name-scrolled-to-skies")
        })
    }

    @Test fun detail() = detail("detail")

    private fun detail(name: String) {
        val now = ZonedDateTime.parse("2026-12-05T12:00+01:00[Europe/Madrid]")
        configureValencia(now.zone)
        // The sheet is 640 dp wide at most and leaves the status bar free: window height - 48 dp.
        show(name, { vm ->
            val s = vm.settings.collectAsState().value ?: return@show
            val sky = vm.palette.require("sky-1822")
            val grid = vm.skyGrid(s, now)
            val preview = grid.tiles.getValue(sky.id)
            val time = requireNotNull(preview.time)
            Surface(Modifier.fillMaxSize()) {
                Box(Modifier.fillMaxSize(), Alignment.TopCenter) {
                    Surface(Modifier.widthIn(max = 640.dp).height(with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() } - 48.dp)) {
                        SkyDetailBody(
                            vm, sky, s, time.minutes, {},
                            datedLabel = formatEventTime(time, now.toLocalDate(), grid.showToday),
                            preview = preview,
                        )
                    }
                }
            }
        }, after = {
            // The right pane scrolled to its end: the left one (the sky, its colours) stays where it was.
            rule.onAllNodes(hasScrollAction())[1].performScrollToNode(hasText(rule.activity.getString(R.string.detail_save_png)))
            save("$name-actions-scrolled")
        })
    }

    @Test fun modeAuto() {
        configureValencia()
        show("mode-auto", { ModeScreen(it, {}, {}, {}) })
    }

    @Test fun custom() {
        configureValencia()
        show("custom", { CustomScreen(it) {} })
    }

    @Test fun sun() {
        configureValencia()
        show("sun", { SunScreen(it) {} })
    }

    @Test fun settings() {
        configureValencia()
        show("settings", { SettingsScreen(it) {} })
    }
}
