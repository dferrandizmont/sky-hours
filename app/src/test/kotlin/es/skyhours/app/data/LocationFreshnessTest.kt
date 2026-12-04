package es.skyhours.app.data

import android.location.Location
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LocationFreshnessTest {
    private val now = 10_000L * 1_000_000_000L // elapsed-realtime clock, nanoseconds

    private fun fix(ageMs: Long) = Location("test").apply { elapsedRealtimeNanos = now - ageMs * 1_000_000L }

    @Test fun anOldRememberedPositionIsNotUsed() {
        assertNull(LocationReader.freshest(listOf(fix(3 * 24 * 3600_000L)), now))
    }

    @Test fun theNewestRecentOneWins() {
        val old = fix(50 * 60_000L)
        val recent = fix(5 * 60_000L)
        assertSame(recent, LocationReader.freshest(listOf(old, null, recent), now))
    }

    @Test fun theLimitIsAnHour() {
        val inside = fix(LocationReader.MAX_FALLBACK_AGE_MS - 1_000)
        assertSame(inside, LocationReader.freshest(listOf(inside), now))
        assertNull(LocationReader.freshest(listOf(fix(LocationReader.MAX_FALLBACK_AGE_MS + 1_000)), now))
    }

    @Test fun nothingAtAllIsNull() {
        assertNull(LocationReader.freshest(listOf(null, null), now))
    }
}
