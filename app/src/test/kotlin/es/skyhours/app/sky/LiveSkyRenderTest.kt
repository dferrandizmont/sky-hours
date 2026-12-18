package es.skyhours.app.sky

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.RenderNode
import androidx.core.graphics.createBitmap
import com.sun.management.ThreadMXBean
import es.skyhours.app.wallpaper.RedrawLoop
import es.skyhours.app.wallpaper.WallpaperFrame
import java.io.File
import java.lang.management.ManagementFactory
import java.time.Instant
import java.time.ZoneId
import java.util.Locale
import javax.imageio.ImageIO
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.hypot
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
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

    private fun render(
        state: SkyState, time: Double?, options: RenderOptions, width: Int = 540, height: Int = 1200,
        shootingStars: List<ShootingStar> = emptyList(), cloudT: Double? = null,
    ): Bitmap = createBitmap(width, height).also {
        renderer.draw(Canvas(it), width.toFloat(), height.toFloat(), state, options, time, shootingStars, cloudT)
    }

    @Test fun identicalAssetsDescribeTheLiveSky() {
        assertArrayEquals(File("src/main/assets/celestial.json").readBytes(),
            File("../tools/wallpapers/celestial.json").readBytes())
        assertEquals(24, celestial.live.fps)
    }

    @Test fun staticOutputWithoutNewLayersMatchesMasterPixelForPixel() {
        // Generated at master fed32a16d8249bddb67bad341ceb34fa2769b728 with Robolectric native graphics (SDK 35).
        val width = 180
        val height = 400
        val options = RenderOptions(clouds = false)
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

    @Test fun automaticOutputWithoutNewLayersMatchesVersion112PixelForPixel() {
        // Generated from master 545b52608ea5e8b179ce72061ee2a556a06156d7 with Robolectric native graphics (SDK 35).
        val zone = ZoneId.of("Europe/Madrid")
        val config = ScheduleConfig(
            mode = SkyMode.Auto(ScheduleKind.ORIGINAL), latitude = 40.4168, longitude = -3.7038, skyEvents = false,
        )
        val scenes = listOf(
            Triple("mixed-sunset", "2026-12-23T17:10:00Z", false),
            Triple("real-night-moon", "2026-12-24T00:00:00Z", false),
            Triple("oled-real-night-moon", "2026-12-24T00:00:00Z", true),
        )
        val width = 180
        val height = 400
        for ((name, time, oled) in scenes) {
            val state = SkySchedule.resolveAt(palette, celestial, config, Instant.parse(time), zone)
            assertTrue(state.a != state.b && state.mix in 0.01f..0.99f)
            if (name != "mixed-sunset") assertTrue(state.moonOpacity > 0.1f && state.moonX != celestial.moonX)
            if (oled) assertTrue(state.usesOledColors(true))
            val options = RenderOptions(oledNight = oled, skyEvents = false, clouds = false)
            val resource = "/auto-sky-1.1.2/$name.png"
            val expected = checkNotNull(javaClass.getResourceAsStream(resource)) { "Missing $resource" }.use { ImageIO.read(it) }
            val actual = render(state.copy(dayMoon = null, horizonGlow = 0f, moonlight = 0f, sunWarmth = 0f, moonWarmth = 0f, moon = state.moon.copy(tiltDegrees = 0f)), null, options, width, height)
            val pixels = IntArray(width * height)
            actual.getPixels(pixels, 0, width, 0, 0, width, height)
            assertArrayEquals(name, expected.getRGB(0, 0, width, height, null, 0, width), pixels)
        }
    }

    @Test fun aDayMoonCrossfadeReusesBothMasksAfterWarmingUp() {
        val canvas = Canvas(createBitmap(180, 400))
        val options = RenderOptions(clouds = false, grain = false)
        val from = noon.copy(dayMoon = DayMoonState(0.5f, 0.5f, 0.18f, MoonLook(0.35f, waxing = true)))
        val to = noon.copy(dayMoon = DayMoonState(0.6f, 0.4f, 0.18f, MoonLook(0.54f, waxing = false)))
        renderer.drawCrossfade(canvas, 180f, 400f, from, to, 0.5f, options)
        assertEquals(2, renderer.dayMoonMaskBuilds)
        repeat(30) {
            renderer.drawCrossfade(canvas, 180f, 400f, from, to, (it + 1) / 31f, options)
        }
        assertEquals(2, renderer.dayMoonMaskBuilds)
        renderer.drawCrossfade(canvas, 179f, 400f, from, to, 0.5f, options)
        assertEquals(4, renderer.dayMoonMaskBuilds)
    }

    @Test fun cloudsShowInDaylightAndDriftButLeaveOledUnchanged() {
        val enabled = RenderOptions(clouds = true, oledNight = true)
        val disabled = RenderOptions(clouds = false, oledNight = true)
        val still = render(noon, null, enabled)
        assertFalse(still.sameAs(render(noon, null, disabled)))
        assertTrue(still.sameAs(render(noon, null, enabled, cloudT = 0.0)))
        assertFalse(still.sameAs(render(noon, null, enabled, cloudT = 60.0)))

        // Keep enough light for clouds while the transition still borrows the OLED palette.
        val oledBlend = noon.copy(a = night.a, mix = 0.8f)
        assertTrue(render(oledBlend, null, enabled).sameAs(render(oledBlend, null, disabled)))
        assertTrue(render(night, null, enabled).sameAs(render(night, null, disabled)))
    }

    @Test fun dayMoonLightsOnlyTheSideIndicatedByMoonLook() {
        val options = RenderOptions(clouds = false, grain = false)
        val sky = noon.copy(sunOpacity = 0f)
        val background = render(sky, null, options)
        val cx = background.width / 2
        val cy = background.height / 2
        val radius = celestial.radiusW * background.width
        for (north in listOf(true, false)) {
            val moon = DayMoonState(0.5f, 0.5f, 0.18f, MoonLook(0.5f, waxing = true, north = north))
            val state = sky.copy(dayMoon = moon)
            val rendered = render(state, null, options)
            val direction = if (moon.look.litRight) 1 else -1
            val light = cx + direction * (radius * 0.7f).toInt()
            val dark = cx - direction * (radius * 0.7f).toInt()
            assertTrue(rendered.getPixel(light, cy) != background.getPixel(light, cy))
            for (y in (cy - radius).toInt()..(cy + radius).toInt()) {
                assertEquals(background.getPixel(dark, y), rendered.getPixel(dark, y))
            }
            val hidden = RenderOptions(sunMoon = false, clouds = false, grain = false)
            assertTrue(background.sameAs(render(state, null, hidden)))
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

    @Test fun suppliedTrailsMoveIndependentlyAndOnlyLightTheirOwnPixelsInOledNight() {
        val options = RenderOptions(sunMoon = false, stars = true, skyEvents = false, grain = false, oledNight = true)
        val off = render(night, null, options)
        val right = ShootingStar(0.5f, 0.1f, 0.8f, 0.6f, 0.2f)
        val left = right.copy(directionX = -0.8f)
        fun changedPixels(vararg traces: ShootingStar): Set<Int> {
            val on = render(night, null, options, shootingStars = traces.toList())
            val livePixels = IntArray(on.width * on.height)
            val stillPixels = IntArray(livePixels.size)
            on.getPixels(livePixels, 0, on.width, 0, 0, on.width, on.height)
            off.getPixels(stillPixels, 0, off.width, 0, 0, off.width, off.height)
            return buildSet {
                for (i in livePixels.indices) if (livePixels[i] != stillPixels[i]) add(i)
            }
        }
        assertTrue(changedPixels().isEmpty())
        val early = changedPixels(right)
        val late = changedPixels(right.copy(progress = 0.8f))
        assertTrue(early.isNotEmpty() && late.isNotEmpty() && early.intersect(late).isEmpty())
        val other = changedPixels(left)
        assertTrue(other.isNotEmpty())
        assertEquals(early + other, changedPixels(right, left))

        val diagonal = hypot(off.width.toFloat(), off.height.toFloat())
        val travel = diagonal * 0.18f
        val length = diagonal * 0.41f * TestData.skyEvents.appearance.meteor.lengthW
        for ((trace, pixels) in listOf(right to early, right.copy(progress = 0.8f) to late, left to other)) {
            val head = travel * trace.progress
            for (pixel in pixels) {
                val x = pixel % off.width + 0.5f - trace.originX * off.width
                val y = pixel / off.width + 0.5f - trace.originY * off.height
                val along = x * trace.directionX + y * trace.directionY
                val across = x * trace.directionY - y * trace.directionX
                assertTrue("Pixel outside the tapered segment: $x, $y",
                    along in ((head - length).coerceAtLeast(0f) - 1.5f)..(head + 1.5f) && abs(across) <= 1.5f)
            }
        }
    }

    @Test fun shootingStarTrailsAreHiddenWhenStarsAreOffEvenIfAFrameContainsOne() {
        val options = RenderOptions(sunMoon = false, stars = false, skyEvents = false, grain = false, oledNight = true)
        val trace = ShootingStar(0.5f, 0.1f, 0.8f, 0.6f, 0.5f)
        val withoutTrail = render(night, null, options)
        val withTrail = render(night, null, options, shootingStars = listOf(trace))
        val stillPixels = IntArray(withoutTrail.width * withoutTrail.height)
        val livePixels = IntArray(withTrail.width * withTrail.height)
        withoutTrail.getPixels(stillPixels, 0, withoutTrail.width, 0, 0, withoutTrail.width, withoutTrail.height)
        withTrail.getPixels(livePixels, 0, withTrail.width, 0, 0, withTrail.width, withTrail.height)
        assertArrayEquals(stillPixels, livePixels)
    }

    @Test fun writesIntegrationPreviews() {
        val out = File("build/preview/integration").apply { mkdirs() }
        fun save(name: String, sky: SkyState, oled: Boolean = false, stars: List<ShootingStar> = emptyList()) {
            val bitmap = render(sky, null, RenderOptions(oledNight = oled), 1080, 2400, stars)
            File(out, "$name.png").outputStream().use {
                assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
            }
            bitmap.recycle()
        }

        val dawn = SkySchedule.fixedState(celestial, palette.require("sky-0647"))
        save("0647-alba", dawn.copy(dayMoon = DayMoonState(0.31f, 0.26f, 0.18f, MoonLook(0.33f, waxing = true))))
        save("1204-mediodia", noon.copy(dayMoon = DayMoonState(0.75f, 0.35f, 0.18f, MoonLook(0.76f, waxing = false))))
        save("1822-ocaso", SkySchedule.fixedState(celestial, palette.require("sky-1822")))

        val trace = ShootingStar(0.43f, 0.11f, 0.8f, 0.6f, 0.5f)
        val other = trace.copy(directionX = -0.8f)
        save("2330-medianoche", night, stars = listOf(trace, other))
        save("2330-medianoche-oled", night, oled = true, stars = listOf(trace))
    }

    @Test fun measuresCachedFramesAt1080By2400() {
        acquireGradients()
        val canvas = Canvas(createBitmap(1080, 2400))
        val node = RenderNode("live-sky").apply { setPosition(0, 0, 1080, 2400) }
        val options = RenderOptions()
        val cloudsOnly = options.copy(sunMoon = false)
        val lunarNight = night.withMoon(MoonLook(0.7f, waxing = true))
        val context = renderer.DrawContext()
        val morning = SkySchedule.fixedState(celestial, palette.require("sky-0830"))
        val from = WallpaperFrame.Still(morning, cloudsOnly)
        val to = WallpaperFrame.Still(noon, cloudsOnly)
        fun drawFade(target: Canvas, progress: Float) {
            WallpaperFrame.blend(from, to, progress).draw(renderer, target, 1080f, 2400f, context)
        }
        drawFade(canvas, 0.5f)
        assertEquals(2, context.cloudTintFilterBuilds)
        val scenarios: List<Pair<String, (Canvas, Int) -> Unit>> = listOf(
            "cloud crossfade" to { target, frame -> drawFade(target, (frame % 24 + 1) / 25f) },
            "cloud drift only" to { target, time ->
                context.draw(target, 1080f, 2400f, noon, cloudsOnly, cloudT = time / 24.0)
            },
            "moon halo" to { target, time ->
                context.draw(target, 1080f, 2400f, lunarNight, options, animT = time / 24.0)
            },
            "sun halo" to { target, time ->
                context.draw(target, 1080f, 2400f, noon, options, animT = time / 24.0)
            },
        )
        fun record(draw: (Canvas) -> Unit) {
            val recording = node.beginRecording()
            try {
                draw(recording)
            } finally {
                node.endRecording()
            }
        }
        for ((label, draw) in scenarios) {
            measure("$label software", { context.builds() }) { draw(canvas, it) }
            measure("$label recording", { context.builds() }) { frame -> record { draw(it, frame) } }
        }
        measureShootingStars("shooting stars only software", context, lunarNight, options) { it(canvas) }
        measureShootingStars("shooting stars only recording", context, lunarNight, options, ::record)
    }

    private fun SkyRenderer.DrawContext.builds() =
        listOf(sceneBuilds, bodyBuilds, renderer.gradientBuilds, dayMoonMaskBuilds, cloudTintFilterBuilds)

    private fun measureShootingStars(
        label: String, context: SkyRenderer.DrawContext, state: SkyState, options: RenderOptions,
        withCanvas: ((Canvas) -> Unit) -> Unit,
    ) {
        val timer = ShootingStarTimer(celestial.live, TestData.skyEvents.appearance.meteor)
        val step = 1_000_000_000L / celestial.live.fps
        val framesPerBurst = ceil(celestial.live.meteorDuration * 1_000_000_000 / step).toInt() + 1
        var now = 0L
        var wake: Runnable? = null
        var frame: ((Long) -> Unit)? = null
        var rendered = 0
        val loop = RedrawLoop(
            post = { action, _ -> wake = action },
            cancelPost = { wake = null },
            drawFrame = { motion, _ ->
                withCanvas { context.draw(it, 1080f, 2400f, state, options, shootingStars = motion.shootingStars, cacheGradient = true) }
                rendered++
                true
            },
            animation = RedrawLoop.Animation(
                fps = celestial.live.fps,
                shootingStars = timer,
                readScene = { MotionScene(SkyMotion(shootingStars = true)) },
                readShootingStarConditions = { ShootingStarConditions(eligible = true) },
                postFrame = { callback, _ -> frame = callback },
                cancelFrame = { frame = null },
            ),
            nowNanos = { now },
        ).apply {
            configured = true
            visible = true
            surfaceReady = true
        }
        loop.redraw()
        val quietBuilds = context.builds()
        var bursts = 0
        measure(label, { context.builds() + listOf(timer.burstBuilds, timer.traceBuilds) }, prepare = { index ->
            if (index % framesPerBurst == 0) {
                now = checkNotNull(timer.nextStart)
                val tick = checkNotNull(wake)
                wake = null
                tick.run()
                bursts++
                assertEquals(bursts, timer.burstBuilds)
                assertEquals(bursts, timer.traceBuilds)
            } else {
                now += step
            }
        }) {
            val callback = checkNotNull(frame)
            frame = null
            callback(now)
        }
        assertEquals(quietBuilds, context.builds())
        assertEquals(181, rendered)
    }

    private fun measure(label: String, builds: () -> List<Int>, prepare: (Int) -> Unit = {}, draw: (Int) -> Unit) {
        val allocationBean = (ManagementFactory.getThreadMXBean() as? ThreadMXBean)
            ?.takeIf { it.isThreadAllocatedMemorySupported && it.isThreadAllocatedMemoryEnabled }
        repeat(30) { index ->
            prepare(index)
            draw(index)
        }
        var allocated = 0L
        val samples = LongArray(150) { frame ->
            val index = frame + 30
            prepare(index)
            val before = builds()
            val startBytes = allocationBean?.currentThreadAllocatedBytes ?: 0L
            val start = System.nanoTime()
            draw(index)
            val elapsed = System.nanoTime() - start
            allocated += (allocationBean?.currentThreadAllocatedBytes ?: 0L) - startBytes
            assertEquals("Constructions during frame $index: $label", before, builds())
            elapsed
        }
        samples.sort()
        val allocation = if (allocationBean == null) "" else String.format(Locale.ROOT, ", %.0f JVM bytes/frame", allocated.toDouble() / samples.size)
        println(String.format(Locale.ROOT, "F9 %s 1080x2400 JVM/Skia: mean %.3f ms, median %.3f ms, p95 %.3f ms%s",
            label, samples.average() / 1e6, samples[75] / 1e6, samples[142] / 1e6, allocation))
    }
}
