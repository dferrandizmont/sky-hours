package es.skyhours.app.sky

import java.util.Random
import kotlin.math.sin
import org.json.JSONObject

class LiveSky internal constructor(
    val fps: Int,
    internal val starPeriod: ClosedFloatingPointRange<Double>,
    internal val starAlpha: Float,
    internal val sunPeriod: Double,
    internal val sunRadius: Float,
    internal val sunAlpha: Float,
    internal val moonPeriod: Double,
    internal val moonAlpha: Float,
    internal val meteorDuration: Double,
    internal val showerInterval: ClosedFloatingPointRange<Double>,
    internal val sporadicInterval: ClosedFloatingPointRange<Double>,
) {
    internal fun meteorAt(seconds: Double, showerSeed: Int?): Meteor? {
        val interval = if (showerSeed == null) sporadicInterval else showerInterval
        val spacing = (interval.start + interval.endInclusive) / 2
        val jitter = (interval.endInclusive - interval.start) / 4
        val slot = (seconds / spacing + 0.5).toLong()
        if (slot < 1) return null
        val seed = (showerSeed ?: 0).toLong()
        val random = Random(slot * 0x9E3779B9L xor seed)
        // Jitter on both consecutive slots bounds their separation to the configured interval.
        val start = slot * spacing + (2 * random.nextDouble() - 1) * jitter
        val elapsed = seconds - start
        return if (elapsed >= 0.0 && elapsed < meteorDuration) {
            Meteor(random.nextInt(), (elapsed / meteorDuration).toFloat())
        } else {
            null
        }
    }

    internal data class Meteor(val seed: Int, val progress: Float)

    internal companion object {
        fun parse(json: JSONObject): LiveSky {
            fun range(name: String): ClosedFloatingPointRange<Double> {
                val values = json.getJSONArray(name)
                return values.getDouble(0)..values.getDouble(1)
            }
            return LiveSky(
                json.getInt("fps"), range("star_period_s"), json.getDouble("star_alpha").toFloat(),
                json.getDouble("sun_period_s"), json.getDouble("sun_radius").toFloat(),
                json.getDouble("sun_alpha").toFloat(), json.getDouble("moon_period_s"),
                json.getDouble("moon_alpha").toFloat(), json.getDouble("meteor_duration_s"),
                range("shower_interval_s"), range("sporadic_interval_s"),
            )
        }

        fun wave(seconds: Double, period: Double, phase: Double = 0.0): Float =
            sin(2 * Math.PI * (seconds / period + phase)).toFloat()
    }
}

/** Counts elapsed time on screen and accepts at most one frame per configured interval. */
internal class LiveSkyClock(private val fps: Int) {
    private var lastFrame: Long? = null
    var seconds: Double = 0.0
        private set

    fun pause() {
        lastFrame = null
    }

    fun advance(frameNanos: Long): Boolean {
        lastFrame?.let { last ->
            val delta = frameNanos - last
            // Round down to the nearest nanosecond so a display at exactly this rate still works.
            if (delta < 1_000_000_000L / fps) return false
            seconds += delta / 1_000_000_000.0
        }
        lastFrame = frameNanos
        return true
    }
}
