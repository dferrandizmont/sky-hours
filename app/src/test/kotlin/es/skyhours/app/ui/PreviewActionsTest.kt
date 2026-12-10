package es.skyhours.app.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import es.skyhours.app.R
import es.skyhours.app.ui.theme.SkyHoursTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The buttons under the preview slider: «Current time» appears and goes away without moving anything,
 * and while it is hidden nobody can reach it.
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h900dp-port-xhdpi")
class PreviewActionsTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private fun str(id: Int) = rule.activity.getString(id)

    private val isNow = mutableStateOf(true)
    private val width = mutableStateOf(412.dp)
    private var nowTaps = 0
    private var shown = false

    /** Sets the width the buttons get; the content is composed once and the width then changes in place. */
    private fun show(w: Dp, canDemo: Boolean = true) {
        width.value = w
        if (shown) { rule.waitForIdle(); return }
        shown = true
        rule.setContent {
            SkyHoursTheme {
                Box(Modifier.width(width.value).testTag("actions")) {
                    PreviewActions(isNow = isNow.value, canDemo = canDemo, onDemo = {}, onNow = { nowTaps++ })
                }
            }
        }
        rule.waitForIdle()
    }

    private fun rowBounds(): DpRect = rule.onNodeWithTag("actions").getUnclippedBoundsInRoot()
    private fun demoBounds(): DpRect = rule.onNodeWithText(str(R.string.home_watch_day)).getUnclippedBoundsInRoot()

    @Test fun hiddenButtonIsNeitherAnnouncedNorPressable() {
        show(412.dp)
        // Only the day button answers to a tap or a focus; the hidden one has no text, no click action.
        rule.onAllNodes(hasText(str(R.string.now))).assertCountEquals(0)
        rule.onAllNodes(hasClickAction()).assertCountEquals(1)
        isNow.value = false
        rule.waitForIdle()
        rule.onNodeWithText(str(R.string.now)).assertHasClickAction()
        rule.onNodeWithText(str(R.string.now)).assertIsEnabled()
        rule.onAllNodes(hasClickAction()).assertCountEquals(2)
        rule.onNodeWithText(str(R.string.now)).performClick()
        assertEquals(1, nowTaps)
    }

    @Test fun nothingMovesWhenItAppearsOnALineOfItsOwnOrBesideTheOther() {
        for (width in listOf(412.dp, 240.dp)) {
            isNow.value = true
            show(width)
            val rowHidden = rowBounds()
            val demoHidden = demoBounds()
            // Frozen clock: look at the very first frames of the animation too, not only the end.
            rule.mainClock.autoAdvance = false
            isNow.value = false
            for (step in 0..4) {
                rule.mainClock.advanceTimeBy(50)
                assertEquals("row size at $width after ${step * 50} ms", rowHidden.height, rowBounds().height)
                assertEquals("row width at $width", rowHidden.width, rowBounds().width)
                assertEquals("day button moved at $width", demoHidden, demoBounds())
            }
            rule.mainClock.autoAdvance = true
            rule.waitForIdle()
            assertEquals(rowHidden.height, rowBounds().height)
            assertEquals(demoHidden, demoBounds())
            // And back again.
            isNow.value = true
            rule.waitForIdle()
            assertEquals(rowHidden.height, rowBounds().height)
            assertEquals(demoHidden, demoBounds())
        }
    }

    @Test fun narrowRowKeepsTheSameLayoutWhetherTheButtonIsShownOrNot() {
        show(240.dp)
        val before = rowBounds()
        isNow.value = false
        rule.waitForIdle()
        val now = rule.onNodeWithText(str(R.string.now)).getUnclippedBoundsInRoot()
        // Too narrow for two buttons on a line: the second one is under the first, in both states.
        assertTrue("expected the wrap: ${demoBounds()} vs $now", now.top >= demoBounds().bottom)
        assertEquals(before, rowBounds())
    }

    @Test fun withoutAnimationsTheOnlyButtonDoesNotJumpEither() {
        show(412.dp, canDemo = false)
        val before = rowBounds()
        isNow.value = false
        rule.waitForIdle()
        assertEquals(before, rowBounds())
        rule.onNodeWithText(str(R.string.now)).assertHasClickAction()
        isNow.value = true
        rule.waitForIdle()
        assertEquals(before, rowBounds())
        rule.onAllNodes(hasClickAction()).assertCountEquals(0)
    }
}
