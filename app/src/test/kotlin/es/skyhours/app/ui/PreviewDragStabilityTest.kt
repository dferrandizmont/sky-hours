package es.skyhours.app.ui

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpRect
import androidx.test.core.app.ApplicationProvider
import es.skyhours.app.R
import es.skyhours.app.SkyHoursApp
import es.skyhours.app.data.AppSettings
import es.skyhours.app.data.LockMode
import es.skyhours.app.sky.ScheduleKind
import es.skyhours.app.ui.theme.SkyHoursTheme
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Dragging the preview slider must not move anything under the finger (QA 1.2.1, F2). The hint that appears beside
 * the little phone as soon as the slider leaves «now» may not make the card taller, and the lines that change with
 * the hour may not make it shorter, at any font scale, in Spanish and English, upright and in landscape (a short
 * window caps the phone by height). The clock is fixed, so «the same hour as now» is exactly that.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h2400dp-port-xhdpi")
class PreviewDragStabilityTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val app get() = ApplicationProvider.getApplicationContext<Application>() as SkyHoursApp
    private val fontScale = mutableStateOf(1f)
    private val zone = ZoneId.systemDefault()
    private val clock = Clock.fixed(Instant.parse("2026-12-05T11:20:00Z"), zone)
    private val nowMinute = clock.instant().atZone(zone).let { it.hour * 60 + it.minute }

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

    private fun slider() = rule.onNodeWithContentDescription(str(R.string.home_preview_slider))
    private fun bounds(n: SemanticsNodeInteraction): DpRect = n.getUnclippedBoundsInRoot()
    private fun moveTo(minute: Int) {
        slider().performSemanticsAction(SemanticsActions.SetProgress) { it(minute.toFloat()) }
        rule.waitForIdle()
    }

    /** What is under the finger: the slider, and the day button below it. */
    private fun underTheFinger(): List<DpRect> =
        listOf(bounds(slider()), bounds(rule.onNodeWithText(str(R.string.home_watch_day))))

    private fun hintCount(): Int {
        val tail = str(R.string.home_preview_hint).substringAfter("%1\$s")
        return rule.onAllNodes(hasText(tail, substring = true)).fetchSemanticsNodes().size
    }

    /** Lets the moonrise search (a background thread) answer, so «at rest» is really at rest. */
    private fun settle() {
        rule.waitForIdle()
        Thread.sleep(400)
        rule.waitForIdle()
    }

    private fun forEachScale(check: (String) -> Unit) {
        start()
        for (scale in listOf(1f, 1.3f, 1.5f, 2f)) {
            fontScale.value = scale
            check("font $scale")
        }
    }

    /** The hint alone: the same hour as now, only the hint differs. */
    private fun hintDoesNotMoveAnything() = forEachScale { at ->
        settle()
        val resting = underTheFinger()
        assertEquals("no hint on «now» ($at)", 0, hintCount())
        // The slider is already at this hour, so step away and come back: the preview is then off «now» at the same hour.
        moveTo(nowMinute + 1)
        moveTo(nowMinute)
        settle()
        assertEquals("one hint, and only one, off «now» ($at)", 1, hintCount())
        assertEquals("the hint moved the slider or the buttons ($at)", resting, underTheFinger())
        // Back on «now»: the hint is gone for TalkBack and nothing moves.
        rule.onNodeWithText(str(R.string.now)).performSemanticsAction(SemanticsActions.OnClick)
        settle()
        assertEquals("a hint is still there on «now» ($at)", 0, hintCount())
        assertEquals("going back to «now» moved the slider ($at)", resting, underTheFinger())
    }

    /** Anything else that changes with the hour never lifts the slider once the preview has left «now». */
    private fun theCardNeverGetsShorterWhileDragging() = forEachScale { at ->
        settle()
        var top = bounds(slider()).top
        for (minute in listOf(35, 317, 725, 1004, 1299, 1438, 640, 20)) {
            moveTo(minute)
            Thread.sleep(150)
            rule.waitForIdle()
            val now = bounds(slider()).top
            assertTrue("the slider rose from $top to $now at minute $minute ($at)", now >= top)
            top = now
        }
        rule.onNodeWithText(str(R.string.now)).performSemanticsAction(SemanticsActions.OnClick)
        settle()
    }

    @Test @Config(qualifiers = "es-rES-w411dp-h2400dp-port-xhdpi") fun spanishUpright() = hintDoesNotMoveAnything()

    @Test @Config(qualifiers = "en-rUS-w411dp-h2400dp-port-xhdpi") fun englishUpright() = hintDoesNotMoveAnything()

    @Test @Config(qualifiers = "es-rES-w914dp-h411dp-land-xhdpi") fun spanishLandscapePhone() = hintDoesNotMoveAnything()

    @Test @Config(qualifiers = "en-rUS-w914dp-h411dp-land-xhdpi") fun englishLandscapePhone() = hintDoesNotMoveAnything()

    @Test @Config(qualifiers = "es-rES-w580dp-h470dp-land-xhdpi") fun spanishShortWindow() = hintDoesNotMoveAnything()

    @Test @Config(qualifiers = "en-rUS-w580dp-h470dp-land-xhdpi") fun englishShortWindow() = hintDoesNotMoveAnything()

    @Test @Config(qualifiers = "es-rES-w411dp-h2400dp-port-xhdpi") fun spanishCardNeverShrinks() = theCardNeverGetsShorterWhileDragging()

    @Test @Config(qualifiers = "en-rUS-w411dp-h2400dp-port-xhdpi") fun englishCardNeverShrinks() = theCardNeverGetsShorterWhileDragging()

    @Test @Config(qualifiers = "es-rES-w580dp-h470dp-land-xhdpi") fun spanishShortWindowCardNeverShrinks() = theCardNeverGetsShorterWhileDragging()
}
