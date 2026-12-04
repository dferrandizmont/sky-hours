package es.skyhours.app.data

import es.skyhours.app.sky.ScheduleKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class ForgetPlaceTest {
    private val withPlace = AppSettings(
        schedule = ScheduleKind.SUN, latitude = 39.47, longitude = -0.38, placeName = AppSettings.PLACE_MINE,
    )

    @Test fun forgettingClearsThePlaceAndGoesBackToTheOriginalSchedule() {
        val s = withPlace.forgetPlace()
        assertNull(s.latitude)
        assertNull(s.longitude)
        assertNull(s.placeName)
        assertFalse(s.hasPlace)
        assertEquals(ScheduleKind.ORIGINAL, s.schedule)
    }

    @Test fun otherSchedulesAreKept() {
        assertEquals(ScheduleKind.CUSTOM, withPlace.copy(schedule = ScheduleKind.CUSTOM).forgetPlace().schedule)
        assertEquals(true, withPlace.copy(fixed = true).forgetPlace().fixed)
    }
}
