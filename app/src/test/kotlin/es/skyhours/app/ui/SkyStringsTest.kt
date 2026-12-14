package es.skyhours.app.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.assertCountEquals
import es.skyhours.app.R
import es.skyhours.app.sky.SkyEvents
import java.time.LocalTime
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SkyStringsTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun eventDetailsUseClockFormatAndHandleEveryKind() {
        val start = LocalTime.of(20, 14)
        val end = LocalTime.of(21, 38)
        val base = SkyEvents.Upcoming(SkyEvents.Type.LUNAR_ECLIPSE, "event_lunar_total", 0, null, false)
        val shower = base.copy(type = SkyEvents.Type.METEOR_SHOWER)
        val events = listOf(base.copy(visibleStart = start, visibleEnd = end),
            shower.copy(darkStart = start, darkEnd = end), shower.copy(moonUpAllNight = true),
            shower.copy(moonDownAllNight = true), base, shower,
            base.copy(type = SkyEvents.Type.SOLSTICE, visibleStart = start, visibleEnd = end))
        rule.setContent { Column { events.forEach { Text(skyEventDetail(it) ?: "no detail") } } }
        val context = rule.activity
        val is24 = android.text.format.DateFormat.is24HourFormat(context)
        val locale = context.resources.configuration.locales[0]
        fun clock(t: LocalTime) = es.skyhours.app.sky.formatMinutes(t.hour * 60 + t.minute, is24, locale)
        rule.onNodeWithText(context.getString(R.string.event_visible_window, clock(start), clock(end))).assertExists()
        rule.onNodeWithText(context.getString(R.string.event_dark_window, clock(start), clock(end))).assertExists()
        rule.onNodeWithText(context.getString(R.string.event_moon_up_all_night)).assertExists()
        rule.onNodeWithText(context.getString(R.string.event_moon_down_all_night)).assertExists()
        rule.onAllNodes(androidx.compose.ui.test.hasText("no detail")).assertCountEquals(3)
    }
}


