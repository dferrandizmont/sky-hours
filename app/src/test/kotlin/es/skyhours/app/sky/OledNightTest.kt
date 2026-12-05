package es.skyhours.app.sky

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class OledNightTest {
    private val palette = TestData.palette
    private val celestial = TestData.celestial
    private val renderer = SkyRenderer(celestial, palette.stops)
    private val midnight = SkySchedule.fixedState(celestial, palette.require("sky-2330"))
    private val dusk = SkySchedule.fixedState(celestial, palette.require("sky-1848"))
    private val width = 256
    private val height = 800

    private fun render(state: SkyState, oled: Boolean, grain: Boolean = true): Bitmap {
        val frame = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val options = RenderOptions(oledNight = oled, grain = grain, stars = false, sunMoon = false)
        renderer.draw(Canvas(frame), width.toFloat(), height.toFloat(), state, options)
        return frame
    }

    @Test fun theUpperThirtyPercentIsExactlyBlackEvenWithGrain() {
        val frame = render(midnight, oled = true)
        val top = IntArray(width * height * 3 / 10)
        frame.getPixels(top, 0, width, 0, 0, width, height * 3 / 10)
        assertTrue(top.all { it == Color.BLACK })
        assertTrue(frame.getPixel(width / 2, height - 1) != Color.BLACK)
    }

    @Test fun nonOledSkiesAndTransitionsWithoutMidnightRenderTheSame() {
        val day = palette.require("sky-1204")
        for (frame in listOf(dusk, dusk.copy(b = day, mix = 0.4f), dusk.copy(b = midnight.a))) {
            assertTrue(render(frame, oled = false).sameAs(render(frame, oled = true)))
        }
        val originalSky = midnight.a.run { Sky(id, order, minutes, sunElevation, name, colors, darkText) }
        val original = SkySchedule.fixedState(celestial, originalSky)
        assertTrue(render(midnight, oled = false).sameAs(render(original, oled = true)))
    }

    @Test fun togglingOledUsesTheCorrectStripAndGrainAfterEachDraw() {
        val normal = render(midnight, oled = false)
        val oled = render(midnight, oled = true)
        assertFalse(normal.sameAs(oled))
        assertTrue(normal.sameAs(render(midnight, oled = false)))
        render(dusk.copy(b = midnight.a, mix = 0.8f), oled = true)
        assertTrue(oled.sameAs(render(midnight, oled = true)))
    }

    @Test fun everyRowGetsDarkerAsDuskBlendsIntoOledMidnight() {
        fun luminance(pixel: Int) = 0.2126f * ColorMath.srgbToLinear(ColorMath.red(pixel)) +
            0.7152f * ColorMath.srgbToLinear(ColorMath.green(pixel)) +
            0.0722f * ColorMath.srgbToLinear(ColorMath.blue(pixel))

        val previous = FloatArray(height) { 1f }
        for (step in 0..40) {
            val frame = render(dusk.copy(b = midnight.a, mix = step / 40f), oled = true, grain = false)
            for (row in 0 until height) {
                val next = luminance(frame.getPixel(width / 2, row))
                assertTrue("mix step $step, row $row: ${previous[row]} to $next", next <= previous[row] + 0.001f)
                previous[row] = next
            }
            frame.recycle()
        }
    }

    @Test fun grainBreaksUpBandsOnTheLowerHalfWithoutShiftingItsMean() {
        val clean = render(midnight, oled = true, grain = false)
        val dithered = render(midnight, oled = true)
        fun longestRun(frame: Bitmap, channel: (Int) -> Int): Int {
            var longest = 1
            var length = 1
            for (y in height / 2 + 1 until height) {
                val value = channel(frame.getPixel(width / 2, y))
                val before = channel(frame.getPixel(width / 2, y - 1))
                length = if (value == before) length + 1 else 1
                longest = maxOf(longest, length)
            }
            return longest
        }
        for (channel in listOf(Color::red, Color::green, Color::blue)) {
            assertTrue(longestRun(dithered, channel) < longestRun(clean, channel))
            for (y in height / 2 until height) {
                val expected = channel(clean.getPixel(0, y))
                val mean = (0 until width).sumOf { channel(dithered.getPixel(it, y)) }.toDouble() / width
                assertTrue("row $y: $expected to $mean", abs(mean - expected) < 1.0)
            }
        }
        assertEquals(Color.BLACK, dithered.getPixel(0, height / 4))
    }
}
