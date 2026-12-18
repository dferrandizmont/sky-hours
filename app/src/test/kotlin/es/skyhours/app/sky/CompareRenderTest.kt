package es.skyhours.app.sky

import android.graphics.Bitmap
import android.graphics.Canvas
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Renders the review scenarios of 1.3.0 and 1.4.0 (warm horizon, moon tilt) for before/after comparison. Only runs when COMPARE_OUT is set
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

    private fun shot(dir: File, name: String, date: LocalDate, minutes: Double) =
        shot(dir, name, SkySchedule.civilInstant(date, zone, minutes), config, zone)

    private fun shot(dir: File, name: String, instant: Instant, config: ScheduleConfig, zone: ZoneId) {
        val state = SkySchedule.resolveAt(palette, celestial, config, instant, zone)
        val w = 1080
        val h = 2400
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        renderer.draw(Canvas(bmp), w.toFloat(), h.toFloat(), state)
        File(dir, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        val line = "COMPARE $name $instant sunElev=${state.sunElevation} tintElev=${tintElevation(config, instant, state)} sunX=${state.sunX} moonIllum=${state.moon.illumination} moonX=${state.moonX} moonY=${state.moonY} moonOp=${state.moonOpacity} dayMoon=${state.dayMoon != null} stars=${state.starsOpacity}"
        println(line)
        File(dir, "info.txt").appendText(line + "\n")
    }

    /** The elevation the warm tint follows: the real one with Real sun at a place, the palette's otherwise. */
    private fun tintElevation(config: ScheduleConfig, instant: Instant, state: SkyState): Float {
        val lat = config.latitude
        val lon = config.longitude
        val real = (config.mode as? SkyMode.Auto)?.kind == ScheduleKind.SUN && lat != null && lon != null
        return if (real) Solar.elevation(instant, lat!!, lon!!).toFloat() else state.sunElevation
    }

    private val sydneyZone = ZoneId.of("Australia/Sydney")
    private val sydney = ScheduleConfig(
        mode = SkyMode.Auto(ScheduleKind.SUN), latitude = -33.8688, longitude = 151.2093, cityZone = sydneyZone,
    )

    private fun local(date: LocalDate, hour: Int, minute: Int, zone: ZoneId = this.zone): Instant =
        date.atTime(hour, minute).atZone(zone).toInstant()

    private fun minutesAfter(instant: Instant, minutes: Long) = instant.plusSeconds(minutes * 60)

    /** The next moonrise after [from], as the app announces it. */
    private fun moonrise(from: Instant, config: ScheduleConfig = this.config): Instant {
        var t = from
        repeat(10) {
            val e = MoonPhase.nextEvent(t, config.latitude!!, config.longitude!!)!!
            if (e.rising) return e.at
            t = e.at.plusSeconds(60)
        }
        error("no moonrise")
    }

    /** 1.4.0: warm sun and moon near the horizon, and the moon turned like the real one. */
    private fun scenarios140(dir: File, prefix: String) {
        // Sun: winter sunrise and sunset in Madrid are the dec21 shots above. Low sun in the evening, a bit higher up.
        val dec21 = LocalDate.of(2026, 12, 21)
        val day = Solar.day(dec21, config.latitude!!, config.longitude!!, zone)
        shot(dir, "$prefix-madrid-dec21-sunset-minus25", SkySchedule.civilInstant(dec21, zone, day.sunset!! - 25.0), config, zone)
        shot(dir, "$prefix-madrid-dec21-sunrise-plus25", SkySchedule.civilInstant(dec21, zone, day.sunrise!! + 25.0), config, zone)
        // A waxing crescent at dusk (new moon 9 Dec 2026).
        val dec11 = LocalDate.of(2026, 12, 11)
        val set11 = Solar.day(dec11, config.latitude!!, config.longitude!!, zone).sunset!!
        shot(dir, "$prefix-madrid-crescent-dusk", SkySchedule.civilInstant(dec11, zone, set11 + 45.0), config, zone)
        shot(dir, "$prefix-madrid-crescent-day", SkySchedule.civilInstant(dec11, zone, set11 - 12.0), config, zone)
        // First quarter high in the evening sky.
        shot(dir, "$prefix-madrid-quarter-evening", local(LocalDate.of(2026, 12, 17), 19, 30), config, zone)
        // A waning moon at dawn.
        val dec5 = LocalDate.of(2026, 12, 5)
        val rise5 = Solar.day(dec5, config.latitude!!, config.longitude!!, zone).sunrise!!
        shot(dir, "$prefix-madrid-waning-dawn", SkySchedule.civilInstant(dec5, zone, rise5 - 40.0), config, zone)
        shot(dir, "$prefix-madrid-waning-morning", SkySchedule.civilInstant(dec5, zone, rise5 + 90.0), config, zone)
        // The near-full moon (full on 24 Dec 2026) just after it rises, and an hour later.
        val rise = moonrise(local(LocalDate.of(2026, 12, 24), 12, 0))
        shot(dir, "$prefix-madrid-fullmoon-rise", minutesAfter(rise, 10), config, zone)
        shot(dir, "$prefix-madrid-fullmoon-rise-plus40", minutesAfter(rise, 40), config, zone)
        // Sydney: waxing crescent after sunset (lit on the left, leaning down towards the sun), and the same moon later.
        val sydneySet = Solar.day(dec11, sydney.latitude!!, sydney.longitude!!, sydneyZone).sunset!!
        shot(dir, "$prefix-sydney-crescent-dusk", SkySchedule.civilInstant(dec11, sydneyZone, sydneySet + 50.0), sydney, sydneyZone)
        shot(dir, "$prefix-sydney-crescent-sunset", SkySchedule.civilInstant(dec11, sydneyZone, sydneySet - 5.0), sydney, sydneyZone)
    }

    @Test fun render() {
        val out = System.getenv("COMPARE_OUT")
        assumeTrue(out != null)
        val prefix = System.getenv("COMPARE_PREFIX") ?: "x"
        val dir = File(out!!).apply { mkdirs() }
        File(dir, "info.txt").delete()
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
        scenarios140(dir, prefix)
    }
}
