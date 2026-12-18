package es.skyhours.app.ui

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
import androidx.test.core.app.ApplicationProvider
import es.skyhours.app.SkyHoursApp
import es.skyhours.app.data.AppSettings
import es.skyhours.app.sky.ScheduleKind
import es.skyhours.app.ui.theme.SkyHoursTheme
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The sky calendar in English and Spanish, light and dark, font scale 1.0 and 2.0, portrait and landscape:
 * app/build/preview/ui-calendar/<case>-<variant>.png.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "en-rUS-w412dp-h2400dp-port-xhdpi")
class SkyCalendarShotsTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val app get() = ApplicationProvider.getApplicationContext<Application>() as SkyHoursApp
    private val out = File("build/preview/ui-calendar").apply { mkdirs() }
    private val madrid = ZoneId.of("Europe/Madrid")

    private class Variant(val name: String, val dark: Boolean, val fontScale: Float)

    private val variants = listOf(
        Variant("light", false, 1f), Variant("dark", true, 1f), Variant("light-x2", false, 2f), Variant("dark-x2", true, 2f),
    )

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

    private fun shots(name: String, at: String = "2026-12-18T12:00:00Z", withPlace: Boolean = true) {
        configure(withPlace)
        val clock = Clock.fixed(Instant.parse(at), madrid)
        lateinit var vm: SkyViewModel
        val index = mutableStateOf(0)
        rule.setContent {
            vm = androidx.lifecycle.viewmodel.compose.viewModel()
            val v = variants[index.value]
            val d = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(d.density, v.fontScale), LocalSkyClock provides clock) {
                SkyHoursTheme(darkTheme = v.dark) { SkyCalendarScreen(vm, {}, {}) }
            }
        }
        rule.waitUntil(5_000) { vm.settings.value != null }
        for ((i, v) in variants.withIndex()) {
            index.value = i
            rule.waitForIdle()
            Thread.sleep(400)
            rule.waitForIdle()
            val bmp = rule.onRoot().captureToImage().asAndroidBitmap()
            File(out, "$name-${v.name}.png").outputStream().use { bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
            assertTrue(bmp.width > 100 && bmp.height > 100)
        }
    }

    @Test fun portraitEnglish() = shots("en-portrait-tall")

    @Test @Config(qualifiers = "es-rES-w412dp-h2400dp-port-xhdpi")
    fun portraitSpanish() = shots("es-portrait-tall")

    @Test @Config(qualifiers = "en-rUS-w412dp-h892dp-port-xhdpi")
    fun phoneEnglish() = shots("en-phone")

    @Test @Config(qualifiers = "es-rES-w412dp-h892dp-port-xhdpi")
    fun phoneSpanish() = shots("es-phone")

    @Test @Config(qualifiers = "en-rUS-w914dp-h411dp-land-xhdpi")
    fun landscapeEnglish() = shots("en-landscape")

    @Test @Config(qualifiers = "es-rES-w914dp-h411dp-land-xhdpi")
    fun landscapeSpanish() = shots("es-landscape")

    @Test @Config(qualifiers = "en-rUS-w412dp-h892dp-port-xhdpi")
    fun noPlaceEnglish() = shots("en-no-place", withPlace = false)

    @Test @Config(qualifiers = "es-rES-w412dp-h892dp-port-xhdpi")
    fun noPlaceSpanish() = shots("es-no-place", withPlace = false)

    /** A year with lunar eclipses and the Quadrantids wrapping the new year. */
    @Test fun eclipseYearEnglish() = shots("en-eclipse-year", at = "2029-03-01T12:00:00Z")

    @Test @Config(qualifiers = "es-rES-w412dp-h2400dp-port-xhdpi")
    fun eclipseYearSpanish() = shots("es-eclipse-year", at = "2029-03-01T12:00:00Z")
}
