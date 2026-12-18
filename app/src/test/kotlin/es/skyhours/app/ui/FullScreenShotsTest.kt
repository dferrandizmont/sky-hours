package es.skyhours.app.ui

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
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
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The sky full screen, opened from the Home thumbnail, at a day and a night hour, with its controls shown and hidden,
 * at font scales 1.0 and 2.0, upright and in landscape, in English and Spanish. The pictures go to
 * app/build/preview/fullscreen/.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "en-rUS-w360dp-h780dp-port-xxhdpi")
class FullScreenShotsTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val app get() = ApplicationProvider.getApplicationContext<Application>() as SkyHoursApp
    private val out = File("build/preview/fullscreen").apply { mkdirs() }
    private val zone = ZoneId.systemDefault()
    private val clock = Clock.fixed(Instant.parse("2026-12-05T11:20:00Z"), zone)
    private val fontScale = mutableStateOf(1f)

    private fun str(id: Int) = rule.activity.getString(id)

    private fun start() {
        runBlocking {
            app.settings.update {
                AppSettings(
                    onboarded = true, schedule = ScheduleKind.SUN, latitude = 39.4699, longitude = -0.3763,
                    placeName = "Valencia, Spain", placeAuto = true, placeZone = zone.id,
                    lockMode = LockMode.STATIC, scheduleChosen = false,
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

    private fun clickLabeled(label: String) = SemanticsMatcher("click label «$label»") {
        it.config.getOrNull(SemanticsActions.OnClick)?.label == label
    }

    private fun save(name: String) {
        rule.waitForIdle()
        Thread.sleep(300)
        rule.waitForIdle()
        val bmp = rule.onRoot().captureToImage().asAndroidBitmap()
        File(out, "$name.png").outputStream().use { bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun moveTo(minute: Int) {
        rule.onAllNodes(hasContentDescription(str(R.string.home_preview_slider))).onFirst()
            .performSemanticsAction(SemanticsActions.SetProgress) { it(minute.toFloat()) }
        rule.waitForIdle()
    }

    private fun tapSky() {
        rule.onAllNodes(
            clickLabeled(str(R.string.sky_fullscreen_hide_controls)) or clickLabeled(str(R.string.sky_fullscreen_show_controls)),
        ).onFirst().performClick()
        rule.waitForIdle()
    }

    private fun run(prefix: String) {
        start()
        // The Home page first, to see the thumbnail and its mark.
        fontScale.value = 1f
        save("$prefix-home")
        rule.onAllNodes(clickLabeled(str(R.string.home_preview_fullscreen))).onFirst().performClick()
        rule.waitForIdle()
        for (scale in listOf(1f, 2f)) {
            fontScale.value = scale
            val tag = "$prefix-x${scale.toInt()}"
            // Now (11:20, a day sky), a moonlit night and a sunset blend; with the controls, then without.
            for ((label, minute) in listOf("day" to 12 * 60 + 20, "night" to 23 * 60 + 40, "dusk" to 18 * 60 + 35)) {
                moveTo(minute)
                save("$tag-$label-controls")
                tapSky()
                save("$tag-$label-clean")
                tapSky()
            }
        }
    }

    @Test fun portraitEnglish() = run("portrait-en")

    @Test @Config(qualifiers = "es-rES-w360dp-h780dp-port-xxhdpi") fun portraitSpanish() = run("portrait-es")

    @Test @Config(qualifiers = "en-rUS-w800dp-h360dp-land-xxhdpi") fun landscapeEnglish() = run("landscape-en")

    @Test @Config(qualifiers = "es-rES-w800dp-h360dp-land-xxhdpi") fun landscapeSpanish() = run("landscape-es")
}
