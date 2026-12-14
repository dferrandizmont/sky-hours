package es.skyhours.app.sky

import android.graphics.Bitmap
import android.graphics.Canvas
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Renders the review scenarios of 1.3.0 for before/after comparison. Only runs when COMPARE_OUT is set
 * (a folder) and uses nothing but the API that both the old and the new code have.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class CompareRenderTest {
    private val palette = TestData.palette
    private val celestial = TestData.celestial
    private val renderer = SkyRenderer(celestial, palette.stops)
    private val zone = ZoneId.of("Europe/Madrid")
    private val config = ScheduleConfig(
        mode = SkyMode.Auto(ScheduleKind.SUN), latitude = 40.4168, longitude = -3.7038, cityZone = zone,
    )

    private fun shot(dir: File, name: String, date: LocalDate, minutes: Double) {
        val instant = SkySchedule.civilInstant(date, zone, minutes)
        val state = SkySchedule.resolveAt(palette, celestial, config, instant, zone)
        val w = 1080
        val h = 2400
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        renderer.draw(Canvas(bmp), w.toFloat(), h.toFloat(), state)
        File(dir, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        println("COMPARE $name sunElev=${state.sunElevation} moonIllum=${state.moon.illumination} moonY=${state.moonY} stars=${state.starsOpacity}")
    }

    @Test fun render() {
        val out = System.getenv("COMPARE_OUT")
        assumeTrue(out != null)
        val prefix = System.getenv("COMPARE_PREFIX") ?: "x"
        val dir = File(out!!).apply { mkdirs() }
        for ((label, date) in listOf("jun21" to LocalDate.of(2026, 6, 21), "dec21" to LocalDate.of(2026, 12, 21))) {
            val day = Solar.day(date, config.latitude!!, config.longitude!!, zone)
            shot(dir, "$prefix-madrid-$label-sunrise", date, day.sunrise!!)
            shot(dir, "$prefix-madrid-$label-noon", date, day.noonMinutes)
            shot(dir, "$prefix-madrid-$label-sunset", date, day.sunset!!)
        }
        // Moon nights: full moon 24 Dec 2026, new moon 9 Dec 2026 (checked in the log).
        shot(dir, "$prefix-night-fullmoon", LocalDate.of(2026, 12, 24), 30.0)
        shot(dir, "$prefix-night-newmoon", LocalDate.of(2026, 12, 9), 60.0)
        // Two consecutive days of clouds, sun still high enough for them to show.
        shot(dir, "$prefix-clouds-day1", LocalDate.of(2026, 6, 21), 17 * 60.0)
        shot(dir, "$prefix-clouds-day2", LocalDate.of(2026, 6, 22), 17 * 60.0)
    }
}
