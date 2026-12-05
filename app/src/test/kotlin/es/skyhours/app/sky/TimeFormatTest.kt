package es.skyhours.app.sky

import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Test

class TimeFormatTest {
    @Test fun formatsMidnightNoonAndEveningInBothClockModes() {
        assertEquals("00:05", formatMinutes(5, true, Locale.US))
        assertEquals("12:05 AM", formatMinutes(5, false, Locale.US))
        assertEquals("12:05 PM", formatMinutes(725, false, Locale.US))
        assertEquals("11:30 PM", formatMinutes(1410, false, Locale.US))
        assertEquals("23:30", formatMinutes(1410, true, Locale.US))
    }
}
