package es.skyhours.app.ui

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Surface
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.hasText
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import es.skyhours.app.R
import es.skyhours.app.SkyHoursApp
import es.skyhours.app.data.AppSettings
import es.skyhours.app.data.LockMode
import es.skyhours.app.sky.ScheduleKind
import es.skyhours.app.ui.theme.SkyHoursTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Landscape windows must show the preview, a whole sky card and the detail actions without a card taller than the
 * screen (QA, Pixel 7 landscape). Bounds, not pictures: each test names the window it runs in. Normal font scale only.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w914dp-h411dp-land-xhdpi")
class LandscapeBoundsTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val app get() = ApplicationProvider.getApplicationContext<Application>() as SkyHoursApp

    private fun configureValencia() = runBlocking {
        app.settings.update {
            AppSettings(
                onboarded = true, schedule = ScheduleKind.SUN, latitude = 39.4699, longitude = -0.3763,
                placeName = "Valencia, Spain", placeAuto = true, placeZone = java.time.ZoneId.systemDefault().id,
                lockMode = LockMode.STATIC, scheduleChosen = false,
            )
        }
    }

    private fun start(content: @androidx.compose.runtime.Composable (SkyViewModel) -> Unit) {
        configureValencia()
        lateinit var vm: SkyViewModel
        rule.setContent {
            vm = androidx.lifecycle.viewmodel.compose.viewModel()
            SkyHoursTheme { content(vm) }
        }
        rule.waitUntil(5_000) { vm.settings.value != null }
        rule.waitForIdle()
    }

    private val windowHeight: Dp get() = rule.onRoot().getBoundsInRoot().height

    private fun SemanticsNodeInteraction.assertWholeWithin(height: Dp, name: String) {
        val b = getBoundsInRoot()
        assertTrue("$name starts above the window: $b", b.top >= 0.dp)
        assertTrue("$name ends below the window ($height): $b", b.bottom <= height)
    }

    private fun home(): Unit = start { HomeScreen(it, {}, {}, {}) }

    private fun checkHome() {
        home()
        val height = windowHeight
        // Without any scrolling: the whole preview, down to its slider.
        rule.onNodeWithContentDescription("Preview time").assertWholeWithin(height, "preview slider")
        // A complete sky card, the first and the last one, never taller than most of the window.
        fun tile(name: String) = rule.onNode(hasContentDescription(name, substring = true) and hasClickAction())
        rule.onNode(hasScrollAction()).performScrollToIndex(4)
        rule.waitForIdle()
        tile("Astronomical Dawn").assertWholeWithin(height, "first sky card")
        assertTrue("sky card taller than 75% of the window", tile("Astronomical Dawn").getBoundsInRoot().height <= height * 0.75f)
        rule.onNode(hasScrollAction()).performScrollToIndex(13)
        rule.waitForIdle()
        tile("Midnight").assertWholeWithin(height, "last sky card")
    }

    private fun checkDetail(sheetTop: Dp = 48.dp) {
        start { vm ->
            val s = vm.settings.collectAsState().value ?: return@start
            // The sheet is 640 dp wide at most and leaves the status bar free.
            Surface(Modifier.fillMaxSize()) {
                Box(Modifier.fillMaxSize(), Alignment.BottomCenter) {
                    Surface(
                        Modifier
                            .testTag("sheet")
                            .widthIn(max = 640.dp)
                            .height(with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() } - sheetTop),
                    ) {
                        SkyDetailBody(vm, vm.palette.require("sky-1822"), s, 17 * 60 + 38, {})
                    }
                }
            }
        }
        // Layout bounds are not clipped by the scroll area, so compare with the sheet's own bounds: no scrolling needed.
        val sheet = rule.onNodeWithTag("sheet").getBoundsInRoot()
        val keepSky = rule.activity.getString(R.string.detail_pin)
        val setWallpaper = rule.activity.getString(R.string.detail_as_image)
        for (label in listOf(keepSky, setWallpaper)) {
            val b = rule.onNodeWithText(label).getBoundsInRoot()
            assertTrue("$label starts above the sheet: $b vs $sheet", b.top >= sheet.top)
            assertTrue("$label ends below the sheet: $b vs $sheet", b.bottom <= sheet.bottom)
        }
        // Two panes: the button is a pane wide, not the sheet wide.
        assertTrue(
            "actions not in their own pane",
            rule.onNodeWithText(keepSky).getBoundsInRoot().width < 340.dp,
        )
    }

    @Test fun homeOnLandscapePhone() = checkHome()

    @Test @Config(qualifiers = "w580dp-h320dp-land-xhdpi") fun homeOnSmallLandscapeWindow() = checkHome()

    @Test @Config(qualifiers = "w960dp-h540dp-land-xhdpi") fun homeOnLandscapeTablet() = checkHome()

    /** Each pane scrolls on its own: with the actions scrolled to the very end, the sky and its colours are still there. */
    private fun checkDetailLeftPaneStays() {
        start { vm ->
            val s = vm.settings.collectAsState().value ?: return@start
            Surface(Modifier.fillMaxSize()) {
                Box(Modifier.fillMaxSize(), Alignment.BottomCenter) {
                    Surface(
                        Modifier
                            .testTag("sheet")
                            .widthIn(max = 640.dp)
                            .height(with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() } - 48.dp),
                    ) {
                        SkyDetailBody(vm, vm.palette.require("sky-1822"), s, 17 * 60 + 38, {})
                    }
                }
            }
        }
        val panes = rule.onAllNodes(hasScrollAction())
        panes.assertCountEquals(2)
        val hint = rule.activity.getString(R.string.detail_colors_hint)
        val save = rule.activity.getString(R.string.detail_save_png)
        panes[1].performScrollToNode(hasText(save))
        rule.waitForIdle()
        rule.onNodeWithText(save).assertIsDisplayed()
        rule.onNodeWithText(hint).assertIsDisplayed()
        // Not two panes scrolling as one: scrolling the right one did not move the left.
        val sheet = rule.onNodeWithTag("sheet").getBoundsInRoot()
        assertTrue("left pane scrolled away", rule.onNodeWithText(hint).getBoundsInRoot().top >= sheet.top)
    }

    @Test fun detailLeftPaneStaysWhenTheActionsScroll() = checkDetailLeftPaneStays()

    @Test @Config(qualifiers = "w580dp-h320dp-land-xhdpi") fun detailLeftPaneStaysInASmallWindow() = checkDetailLeftPaneStays()

    @Test fun detailOnLandscapePhone() = checkDetail()

    @Test @Config(qualifiers = "w580dp-h320dp-land-xhdpi") fun detailOnSmallLandscapeWindow() = checkDetail()

    @Test @Config(qualifiers = "w960dp-h540dp-land-xhdpi") fun detailOnLandscapeTablet() = checkDetail()

    @Test @Config(qualifiers = "w700dp-h1000dp-port-xhdpi")
    fun detailStaysStackedOnAPortraitTablet() {
        start { vm ->
            val s = vm.settings.collectAsState().value ?: return@start
            Surface(Modifier.fillMaxSize()) {
                Box(Modifier.fillMaxSize(), Alignment.TopCenter) {
                    Surface(Modifier.widthIn(max = 640.dp)) { SkyDetailBody(vm, vm.palette.require("sky-1822"), s, 17 * 60 + 38, {}) }
                }
            }
        }
        assertTrue(
            "portrait tablet must keep the single column",
            rule.onNodeWithText(rule.activity.getString(R.string.detail_pin)).getBoundsInRoot().width > 450.dp,
        )
    }

    @Test @Config(qualifiers = "w800dp-h1100dp-port-xhdpi")
    fun settingsOnAn800DpPortraitTabletHaveOneColumn() {
        start { SettingsScreen(it) {} }
        rule.onAllNodes(hasScrollAction()).assertCountEquals(1)
        rule.onNodeWithText(rule.activity.getString(R.string.settings_sun_moon)).assertIsDisplayed()
    }

    @Test @Config(qualifiers = "+en-rUS")
    fun englishSettingsReachTheBottomOfBothLandscapeColumnsAtLargeFontSize() = checkLandscapeSettings()

    @Test @Config(qualifiers = "+es-rES")
    fun spanishSettingsReachTheBottomOfBothLandscapeColumnsAtLargeFontSize() = checkLandscapeSettings()

    private fun checkLandscapeSettings() {
        start { vm ->
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = 1.3f)) {
                SettingsScreen(vm) {}
            }
        }
        val columns = rule.onAllNodes(hasScrollAction())
        columns.assertCountEquals(2)
        for ((column, control) in listOf(
            0 to R.string.settings_unlock_fade,
            1 to R.string.settings_license_link,
        )) {
            val label = rule.activity.getString(control)
            columns[column].performScrollToNode(hasText(label))
            val bounds = rule.onNodeWithText(label).performScrollTo().assertIsDisplayed().getBoundsInRoot()
            val columnBounds = columns[column].getBoundsInRoot()
            assertTrue("$label is clipped by $columnBounds: $bounds",
                bounds.top >= columnBounds.top && bounds.bottom <= columnBounds.bottom &&
                    bounds.left >= columnBounds.left && bounds.right <= columnBounds.right)
        }
    }
}
