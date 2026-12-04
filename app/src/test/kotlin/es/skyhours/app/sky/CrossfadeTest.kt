package es.skyhours.app.sky

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import es.skyhours.app.wallpaper.WallpaperFrame
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The unlock fade's drawing: one sky melting into another. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class CrossfadeTest {
    private val palette = TestData.palette
    private val celestial = TestData.celestial
    private val renderer = SkyRenderer(celestial)
    private val night = SkySchedule.fixedState(celestial, palette.require("sky-2330"))
    private val noon = SkySchedule.fixedState(celestial, palette.require("sky-1204"))
    private val options = RenderOptions(grain = false)
    private val w = 160
    private val h = 360

    private fun fade(t: Float): Bitmap {
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        renderer.drawCrossfade(Canvas(bmp), w.toFloat(), h.toFloat(), night, noon, t, options)
        return bmp
    }

    private fun plain(state: SkyState): Bitmap {
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        renderer.draw(Canvas(bmp), w.toFloat(), h.toFloat(), state, options)
        return bmp
    }

    @Test fun theEndsAreTheTwoSkies() {
        assertTrue(fade(0f).sameAs(plain(night)))
        assertTrue(fade(1f).sameAs(plain(noon)))
        assertTrue(fade(-1f).sameAs(plain(night)))
        assertTrue(fade(2f).sameAs(plain(noon)))
    }

    @Test fun successiveInterruptionsResumeFromOneFlattenedFrame() {
        val nightFrame = WallpaperFrame.Still(night, options)
        val noonFrame = WallpaperFrame.Still(noon, options)
        var source: WallpaperFrame.Source = nightFrame
        var expected = plain(night)
        repeat(8) { i ->
            val target = if (i % 2 == 0) noonFrame else nightFrame
            val interrupted = WallpaperFrame.blend(source, target, 0.8f)
            val from = expected
            expected = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(expected)
            renderer.drawCrossfade(canvas, w.toFloat(), h.toFloat(), 0.8f,
                from = { canvas.drawBitmap(from, 0f, 0f, null) },
                to = { renderer.draw(canvas, w.toFloat(), h.toFloat(), target.state, target.options) },
            )

            source = interrupted.flatten(renderer, w, h)
            assertTrue(source is WallpaperFrame.Snapshot)
            assertSame(source, source.flatten(renderer, w, h))
            val resumed = WallpaperFrame.blend(source, nightFrame, progress = 0f)
            val resumedImage = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            resumed.draw(renderer, Canvas(resumedImage), w.toFloat(), h.toFloat())
            assertTrue("interruption ${i + 1}", resumedImage.sameAs(expected))
        }
    }

    @Test fun theMiddleIsInBetweenAndEveryStepMovesTowardsTheNewSky() {
        val a = plain(night)
        val b = plain(noon)
        val ys = listOf(40, 180, 320)
        val mid = fade(0.5f)
        for (y in ys) {
            for (ch in 0..2) {
                fun c(bmp: Bitmap) = when (ch) { 0 -> Color.red(bmp.getPixel(20, y)); 1 -> Color.green(bmp.getPixel(20, y)); else -> Color.blue(bmp.getPixel(20, y)) }
                val expected = (c(a) + c(b)) / 2.0
                assertTrue("y=$y ch=$ch: ${c(mid)} vs $expected", abs(c(mid) - expected) <= 3)
            }
        }
        // brightness at one point rises step by step from night to noon
        var last = -1
        var t = 0f
        while (t <= 1.0001f) {
            val px = fade(t.coerceAtMost(1f)).getPixel(20, 180)
            val lum = Color.red(px) + Color.green(px) + Color.blue(px)
            assertTrue("t=$t: $lum < $last", lum >= last - 1)
            last = lum
            t += 0.1f
        }
        assertEquals(Color.red(b.getPixel(20, 180)).toFloat(), Color.red(fade(1f).getPixel(20, 180)).toFloat(), 0f)
    }
}
