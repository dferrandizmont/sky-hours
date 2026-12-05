package es.skyhours.app.sky

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.RenderNode
import androidx.core.graphics.createBitmap
import java.io.File
import java.util.Locale
import javax.imageio.ImageIO
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class LiveSkyRenderTest {
    private val celestial = TestData.celestial
    private val palette = TestData.palette
    private val renderer = SkyRenderer(celestial, palette.stops, TestData.skyEvents.appearance)
    private val night = SkySchedule.fixedState(celestial, palette.require("sky-2330"))
    private val noon = SkySchedule.fixedState(celestial, palette.require("sky-1204"))

    private var gradientUsers = 0

    private fun acquireGradients() {
        renderer.acquireLiveGradients()
        gradientUsers++
    }

    private fun releaseGradients() {
        renderer.releaseLiveGradients()
        gradientUsers--
    }

    @After fun releaseRemainingGradients() {
        repeat(gradientUsers) { releaseGradients() }
    }

    private fun render(state: SkyState, time: Double?, options: RenderOptions, width: Int = 540, height: Int = 1200): Bitmap =
        createBitmap(width, height).also { renderer.draw(Canvas(it), width.toFloat(), height.toFloat(), state, options, time) }

    @Test fun identicalAssetsDescribeTheLiveSky() {
        assertArrayEquals(File("src/main/assets/celestial.json").readBytes(),
            File("../tools/wallpapers/celestial.json").readBytes())
        assertEquals(24, celestial.live.fps)
    }

    @Test fun staticOutputMatchesMasterPixelForPixel() {
        // Generated at master fed32a16d8249bddb67bad341ceb34fa2769b728 with Robolectric native graphics (SDK 35).
        val width = 180
        val height = 400
        val options = RenderOptions(skyEvents = false)
        assertEquals(10, palette.skies.size)
        for (sky in palette.skies) {
            val resource = "/static-sky-1.0.1/${sky.id}.png"
            val expected = checkNotNull(javaClass.getResourceAsStream(resource)) { "Missing $resource" }.use { ImageIO.read(it) }
            assertEquals(sky.id, width, expected.width)
            assertEquals(sky.id, height, expected.height)
            val actual = render(SkySchedule.fixedState(celestial, sky), null, options, width, height)
            val pixels = IntArray(width * height)
            actual.getPixels(pixels, 0, width, 0, 0, width, height)
            assertArrayEquals(sky.id, expected.getRGB(0, 0, width, height, null, 0, width), pixels)
        }
    }

    @Test fun deterministicIndependentStarPulses() {
        acquireGradients()
        val options = RenderOptions(sunMoon = false, skyEvents = false)
        val a = render(night, 1.0, options)
        val b = render(night, 2.3, options)
        assertTrue(a.sameAs(render(night, 1.0, options)))
        val stars = celestial.stars
        val changes = (0 until stars.size).map {
            val x = (stars.x[it] * 540).toInt()
            val y = (stars.y[it] * 1200).toInt()
            (b.getPixel(x, y) and 255) - (a.getPixel(x, y) and 255)
        }
        assertTrue(changes.any { it > 0 } && changes.any { it < 0 })
    }

    @Test fun halosPulseWhileTheFullyLitPartOfEachDiscStaysStill() {
        acquireGradients()
        val options = RenderOptions(stars = false)
        val moon = night.withMoon(MoonLook(1f, true))
        val suns = render(noon, 2.0, options) to render(noon, 6.0, options)
        val moons = render(moon, 2.5, options) to render(moon, 7.5, options)
        assertEquals(suns.first.getPixel((noon.sunX * 540).toInt(), (celestial.sunY(noon.sunElevation) * 1200).toInt()),
            suns.second.getPixel((noon.sunX * 540).toInt(), (celestial.sunY(noon.sunElevation) * 1200).toInt()))
        assertEquals(moons.first.getPixel((moon.moonX * 540).toInt(), (moon.moonY * 1200).toInt()),
            moons.second.getPixel((moon.moonX * 540).toInt(), (moon.moonY * 1200).toInt()))
        assertFalse(suns.first.sameAs(suns.second))
        assertFalse(moons.first.sameAs(moons.second))
        assertFalse("A full moon's halo can brighten above its resting alpha", moons.first.sameAs(render(moon, 0.0, options)))
    }

    @Test fun gradientBitmapIsReusedUntilTheColorsOrSizeChange() {
        acquireGradients()
        val options = RenderOptions()
        val cached = renderer.cachedGradient(540f, 1200f, night, options)
        assertSame(cached, renderer.cachedGradient(540f, 1200f, night.copy(moonOpacity = 0.2f), options))
        assertNotSame(cached, renderer.cachedGradient(540f, 1200f, noon, options))
        assertNotSame(cached, renderer.cachedGradient(1200f, 540f, night, options))
        assertSame(cached, renderer.cachedGradient(540f, 1200f, night, options))
        assertNotSame(cached, renderer.cachedGradient(540f, 1200f, night, RenderOptions(oledNight = true)))
    }

    @Test fun gradientBitmapsAreDroppedWhenTheLastConsumerLeaves() {
        val options = RenderOptions()
        fun gradient() = renderer.cachedGradient(180f, 400f, night, options)
        acquireGradients()
        acquireGradients()
        val cached = gradient()
        releaseGradients()
        assertSame(cached, gradient())
        releaseGradients()
        val transient = gradient()
        assertNotSame(cached, transient)
        acquireGradients()
        assertNotSame(transient, gradient())
    }

    @Test fun meteorIntervalsAndTrajectoriesAreDeterministic() {
        acquireGradients()
        val live = celestial.live
        fun starts(seed: Int?, interval: ClosedFloatingPointRange<Double>): List<Double> {
            val starts = mutableListOf<Double>()
            var lastSeed: Int? = null
            for (step in 0..(interval.endInclusive * 400).toInt()) {
                val time = step / 100.0
                val meteor = live.meteorAt(time, seed) ?: continue
                if (meteor.seed == lastSeed) continue
                lastSeed = meteor.seed
                starts += time - meteor.progress * live.meteorDuration
            }
            assertTrue(starts.size >= 3)
            assertTrue(starts.first() in interval)
            assertTrue(starts.zipWithNext().all { (first, next) -> next - first in interval })
            return starts
        }
        val shower = starts(42, live.showerInterval)
        starts(null, live.sporadicInterval)
        assertEquals(shower, starts(42, live.showerInterval))
        assertFalse(shower == starts(43, live.showerInterval))
        val start = shower.first()
        val state = night.copy(showerSeed = 42, meteorSeed = 71)
        val enabled = RenderOptions(sunMoon = false)
        val disabled = RenderOptions(sunMoon = false, skyEvents = false)
        fun changedPixels(time: Double): Set<Int> {
            val on = render(state, time, enabled)
            val off = render(state, time, disabled)
            val livePixels = IntArray(on.width * on.height)
            val stillPixels = IntArray(livePixels.size)
            on.getPixels(livePixels, 0, on.width, 0, 0, on.width, on.height)
            off.getPixels(stillPixels, 0, off.width, 0, 0, off.width, off.height)
            return buildSet {
                for (i in livePixels.indices) if (livePixels[i] != stillPixels[i]) add(i)
            }
        }
        assertTrue(changedPixels(start - 0.01).isEmpty())
        val early = changedPixels(start + 0.2)
        val late = changedPixels(start + 0.6)
        assertTrue(early.isNotEmpty() && late.isNotEmpty() && early.intersect(late).isEmpty())
        assertTrue(changedPixels(start + 0.81).isEmpty())
        assertNull(live.meteorAt(start + 0.81, 42))
    }

    @Test fun measuresCachedFramesAt1080By2400() {
        acquireGradients()
        val options = RenderOptions()
        val canvas = Canvas(createBitmap(1080, 2400))
        val node = RenderNode("live-sky").apply { setPosition(0, 0, 1080, 2400) }
        for ((label, state) in listOf("night" to night, "sun" to noon)) {
            val gradient = renderer.cachedGradient(1080f, 2400f, state, options)
            measure("$label software") { renderer.draw(canvas, 1080f, 2400f, state, options, it) }
            measure("$label recording") { seconds ->
                val recording = node.beginRecording()
                try {
                    renderer.draw(recording, 1080f, 2400f, state, options, seconds)
                } finally {
                    node.endRecording()
                }
            }
            assertSame(gradient, renderer.cachedGradient(1080f, 2400f, state, options))
        }
    }

    private fun measure(label: String, draw: (Double) -> Unit) {
        repeat(30) { draw(it / 24.0) }
        val samples = LongArray(150) { frame ->
            val start = System.nanoTime()
            draw(frame / 24.0)
            System.nanoTime() - start
        }
        samples.sort()
        println(String.format(Locale.ROOT, "F9 %s 1080x2400 JVM/Skia: mean %.3f ms, median %.3f ms, p95 %.3f ms",
            label, samples.average() / 1e6, samples[75] / 1e6, samples[142] / 1e6))
    }
}
