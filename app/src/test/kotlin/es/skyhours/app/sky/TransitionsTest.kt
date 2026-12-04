package es.skyhours.app.sky

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** One strip per step of the day (sky A, 25 %, 50 %, 75 %, sky B) in app/build/preview/transitions. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class TransitionsTest {
    private val palette = TestData.palette
    private val celestial = TestData.celestial
    private val renderer = SkyRenderer(celestial)
    private val out = File("build/preview/transitions").apply { mkdirs() }

    @Test fun stripsForTheTenSteps() {
        val w = 220
        val h = 480
        val gap = 8
        val skies = palette.skies
        for (i in skies.indices) {
            val a = skies[i]
            val b = skies[(i + 1) % skies.size]
            val anchors = listOf(Anchor(a, 0.0), Anchor(b, 100.0))
            val sheet = Bitmap.createBitmap(5 * w + 6 * gap, h + 2 * gap, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(sheet)
            canvas.drawColor(Color.rgb(20, 20, 22))
            listOf(0.0, 25.0, 50.0, 75.0, 100.0).forEachIndexed { k, m ->
                val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                renderer.draw(Canvas(bmp), w.toFloat(), h.toFloat(), SkySchedule.stateAt(palette, celestial, anchors, m))
                canvas.drawBitmap(bmp, (gap + k * (w + gap)).toFloat(), gap.toFloat(), null)
            }
            val name = "%02d-%s-to-%s.png".format(i + 1, a.id.removePrefix("sky-"), b.id.removePrefix("sky-"))
            File(out, name).outputStream().use { sheet.compress(Bitmap.CompressFormat.PNG, 100, it) }
            assertTrue(File(out, name).length() > 1000)
        }
    }
}
