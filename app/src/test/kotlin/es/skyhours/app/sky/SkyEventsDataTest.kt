package es.skyhours.app.sky

import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SkyEventsDataTest {
    private val events = TestData.skyEvents

    @Test fun bundledEclipsesAreUmbralWithOrderedMaximaAndContactsThrough2040() {
        val eclipses = events.eclipses
        assertEquals(2026, eclipses.first().maximum.atOffset(ZoneOffset.UTC).year)
        assertEquals(2040, eclipses.last().maximum.atOffset(ZoneOffset.UTC).year)
        assertTrue(eclipses.zipWithNext().all { (first, next) -> first.maximum < next.maximum })
        for (eclipse in eclipses) {
            assertTrue(eclipse.partialMinutes > 0 && eclipse.totalMinutes < eclipse.partialMinutes)
            assertTrue(eclipse.firstContact < eclipse.maximum && eclipse.maximum < eclipse.lastContact)
            if (eclipse.total) {
                assertTrue(eclipse.magnitude >= 1 && eclipse.totalMinutes > 0)
                assertTrue(eclipse.firstContact < eclipse.totalStart!! && eclipse.totalEnd!! < eclipse.lastContact)
            } else {
                assertTrue(eclipse.magnitude > 0 && eclipse.magnitude < 1)
                assertEquals(0.0, eclipse.totalMinutes, 0.0)
            }
        }
    }

    @Test fun includesNineDifferentShowersAndMeteorAppearance() {
        assertEquals(9, events.showers.map { it.id }.toSet().size)
        assertTrue(events.showers.all { it.longitude in 0.0..<360.0 && it.zhr > 0 && it.radiantDec in -90.0..90.0 })
        val style = events.appearance.meteor
        assertTrue(style.lengthW > 0f && style.widthW > 0f && style.headAlpha in 0f..1f)
        assertTrue(style.yRange.start > 0f && style.yRange.endInclusive <= 0.5f)
    }
}
