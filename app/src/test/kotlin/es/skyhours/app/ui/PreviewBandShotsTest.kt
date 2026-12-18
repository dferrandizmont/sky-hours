package es.skyhours.app.ui

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.Density
import androidx.test.core.app.ApplicationProvider
import es.skyhours.app.R
import es.skyhours.app.SkyHoursApp
import es.skyhours.app.data.AppSettings
import es.skyhours.app.data.LockMode
import es.skyhours.app.sky.ScheduleKind
import es.skyhours.app.ui.theme.SkyHoursTheme
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The Home preview card in Fixed mode, in Automatic mode at the current time and in Automatic mode while dragging, on a
 * 360 dp wide phone (a OnePlus 10 Pro; the window is taller, to see the whole card): no empty band under the buttons, and the slider stays where it is when
 * «Current time» appears. The pictures go to app/build/preview/ui-preview-band/.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "en-rUS-w360dp-h1100dp-port-xxhdpi")
class PreviewBandShotsTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val app get() = ApplicationProvider.getApplicationContext<Application>() as SkyHoursApp
    private val out = File("build/preview/ui-preview-band").apply { mkdirs() }
    private val zone = ZoneId.systemDefault()
    private val clock = Clock.fixed(Instant.parse("2026-12-05T11:20:00Z"), zone)
    private val nowMinute = clock.instant().atZone(zone).let { it.hour * 60 + it.minute }
    private val fontScale = mutableStateOf(1f)

    private fun start(fixed: Boolean) {
        runBlocking {
            app.settings.update {
                AppSettings(
                    onboarded = true, schedule = ScheduleKind.SUN, latitude = 39.4699, longitude = -0.3763,
                    placeName = "Valencia, Spain", placeAuto = true, placeZone = zone.id,
                    lockMode = LockMode.STATIC, scheduleChosen = false,
                    fixed = fixed, fixedSkyId = "sky-2330",
                )
            }
        }
        lateinit var vm: SkyViewModel
        rule.setContent {
            vm = androidx.lifecycle.viewmodel.compose.viewModel()
            val d = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(d.density, fontScale.value), LocalSkyClock provides clock) {
                SkyHoursTheme { HomeScreen(vm, {}, {}, {}) }
            }
        }
        rule.waitUntil(5_000) { vm.settings.value != null }
        rule.waitForIdle()
    }

    private fun save(name: String) {
        rule.waitForIdle()
        Thread.sleep(400)
        rule.waitForIdle()
        val bmp = rule.onRoot().captureToImage().asAndroidBitmap()
        File(out, "$name.png").outputStream().use { bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun slider() = rule.onNodeWithContentDescription(rule.activity.getString(R.string.home_preview_slider))

    private fun moveTo(minute: Int) {
        slider().performSemanticsAction(SemanticsActions.SetProgress) { it(minute.toFloat()) }
        rule.waitForIdle()
    }

    private fun forScales(prefix: String, body: (String) -> Unit) {
        for (scale in listOf(1f, 1.3f)) {
            fontScale.value = scale
            rule.waitForIdle()
            body("$prefix-font${scale.toString().replace('.', '_')}")
        }
    }

    @Test fun fixedMode() {
        start(fixed = true)
        forScales("fixed") { save(it) }
    }

    @Test fun automaticAtTheCurrentTime() {
        start(fixed = false)
        forScales("auto-now") { save(it) }
    }

    @Test fun automaticWhileDragging() {
        start(fixed = false)
        forScales("auto-dragging") { name ->
            val top = slider().getUnclippedBoundsInRoot()
            // Off «now» at the very same hour: only «Current time» (and the hint) differ, so nothing may move.
            moveTo(nowMinute + 1)
            moveTo(nowMinute)
            rule.onNodeWithText(rule.activity.getString(R.string.now)).assertExists()
            assertEquals("the slider moved when «Current time» appeared ($name)", top, slider().getUnclippedBoundsInRoot())
            moveTo(nowMinute + 200)
            save(name)
            rule.onNodeWithText(rule.activity.getString(R.string.now)).performSemanticsAction(SemanticsActions.OnClick)
            rule.waitForIdle()
            assertEquals(top, slider().getUnclippedBoundsInRoot())
        }
    }
}
