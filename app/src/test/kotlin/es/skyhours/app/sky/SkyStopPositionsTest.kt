package es.skyhours.app.sky

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class SkyStopPositionsTest {
    private val message = "Palette stops must be four finite, strictly increasing positions"

    @Test fun paletteRejectsInvalidStopPositionsOnLoad() {
        val invalid = listOf(
            "[0, 33, 100]",
            "[0, 33, 33, 100]",
            "[0, 67, 33, 100]",
            "[0, null, 67, 100]",
            "[0, 33, 67, 1e309]",
        )
        for (stops in invalid) {
            val error = assertThrows(IllegalArgumentException::class.java) {
                SkyPalette.parse("""{"stops": $stops, "skies": []}""")
            }
            assertEquals(stops, message, error.message)
        }
    }

    @Test fun rendererRejectsInvalidStopPositions() {
        val celestial = TestData.celestial
        val invalid = listOf(
            floatArrayOf(0f, 0.33f, 1f),
            floatArrayOf(0f, 0.33f, 0.33f, 1f),
            floatArrayOf(0f, 0.67f, 0.33f, 1f),
            floatArrayOf(0f, Float.NaN, 0.67f, 1f),
            floatArrayOf(0f, 0.33f, 0.67f, Float.POSITIVE_INFINITY),
        )
        for (stops in invalid) {
            val error = assertThrows(IllegalArgumentException::class.java) {
                SkyRenderer(celestial, stops)
            }
            assertEquals(stops.contentToString(), message, error.message)
        }
    }
}
