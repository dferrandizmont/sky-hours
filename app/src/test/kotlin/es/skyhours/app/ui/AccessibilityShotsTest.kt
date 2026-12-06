package es.skyhours.app.ui

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import es.skyhours.app.SkyHoursApp
import es.skyhours.app.data.AppSettings
import es.skyhours.app.data.LockMode
import es.skyhours.app.sky.ScheduleKind
import es.skyhours.app.ui.theme.SkyHoursTheme
import es.skyhours.app.wallpaper.AppliedState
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
 * Every screen the product review touched, light and dark, normal font and font scale 2.0, in a tall
 * viewport so nothing hides below the fold: app/build/preview/ui-a11y/<screen>-<variant>.png.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h2400dp-port-xhdpi")
class AccessibilityShotsTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val app get() = ApplicationProvider.getApplicationContext<Application>() as SkyHoursApp
    private val out = File("build/preview/ui-a11y").apply { mkdirs() }

    private class Variant(val name: String, val dark: Boolean, val fontScale: Float)

    private val variants = listOf(
        Variant("light", false, 1f), Variant("dark", true, 1f), Variant("light-x2", false, 2f), Variant("dark-x2", true, 2f),
    )

    private fun configure(transform: (AppSettings) -> AppSettings) = runBlocking { app.settings.update { transform(AppSettings()) } }

    private fun configureValencia(zone: ZoneId = ZoneId.systemDefault()) = configure {
        it.copy(
            onboarded = true, schedule = ScheduleKind.SUN, latitude = 39.4699, longitude = -0.3763,
            placeName = "Valencia, Spain", placeAuto = true, placeZone = zone.id,
            lockMode = LockMode.STATIC, scheduleChosen = false,
        )
    }

    private fun shots(name: String, content: @androidx.compose.runtime.Composable (SkyViewModel) -> Unit) {
        lateinit var vm: SkyViewModel
        val index = mutableStateOf(0)
        rule.setContent {
            vm = androidx.lifecycle.viewmodel.compose.viewModel()
            val v = variants[index.value]
            val d = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(d.density, v.fontScale)) {
                SkyHoursTheme(darkTheme = v.dark) { content(vm) }
            }
        }
        rule.waitUntil(5_000) { vm.settings.value != null }
        for ((i, v) in variants.withIndex()) {
            index.value = i
            rule.waitForIdle()
            Thread.sleep(300)
            rule.waitForIdle()
            val bmp = rule.onRoot().captureToImage().asAndroidBitmap()
            File(out, "$name-${v.name}.png").outputStream().use { bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
            assertTrue(bmp.width > 100 && bmp.height > 100)
        }
    }

    @Test fun homeNotApplied() {
        configureValencia()
        shots("home") { HomeScreen(it, {}, {}, {}) }
    }

    @Test fun homeApplied() {
        configureValencia()
        shots("applied-row") {
            Surface(Modifier.fillMaxSize()) {
                Column(Modifier.padding(16.dp)) {
                    AppliedRow(AppliedState(home = true, lock = true), {})
                    AppliedRow(AppliedState(home = false, lock = false), {})
                }
            }
        }
    }

    @Test @Config(qualifiers = "w412dp-h640dp-port-xhdpi")
    fun lockAlsoNotice() = lockAlsoNoticeShots("lock-also-notice", wide = false)

    @Test @Config(qualifiers = "w840dp-h480dp-land-xhdpi")
    fun lockAlsoNoticeWide() = lockAlsoNoticeShots("lock-also-notice-wide", wide = true)

    private fun lockAlsoNoticeShots(name: String, wide: Boolean) {
        configureValencia()
        shots(name) {
            Surface(Modifier.fillMaxSize()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    AppliedRow(AppliedState(home = true, lock = true), {}, wide = wide)
                    LockAlsoNotice(onChoose = {}, onDismiss = {}, wide = wide)
                }
            }
        }
    }

    @Test fun sun() {
        configureValencia()
        shots("sun") { SunScreen(it) {} }
    }

    @Test fun settings() {
        configureValencia()
        shots("settings") { SettingsScreen(it) {} }
    }

    @Test fun detail() {
        val now = ZonedDateTime.parse("2026-12-05T12:00+01:00[Europe/Madrid]")
        configureValencia(now.zone)
        shots("detail") { vm ->
            val s = vm.settings.collectAsState().value ?: return@shots
            val sky = vm.palette.require("sky-1822")
            val grid = vm.skyGrid(s, now)
            val preview = grid.tiles.getValue(sky.id)
            val time = requireNotNull(preview.time)
            Surface(Modifier.fillMaxSize()) {
                SkyDetailBody(
                    vm, sky, s, time.minutes, {},
                    datedLabel = formatEventTime(time, now.toLocalDate(), grid.showToday),
                    preview = preview,
                )
            }
        }
    }
}
