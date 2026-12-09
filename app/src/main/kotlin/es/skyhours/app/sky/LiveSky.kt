package es.skyhours.app.sky

import java.util.Random
import kotlin.math.cos
import kotlin.math.roundToLong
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
    internal val showerBurst: IntRange,
    internal val showerBurstGap: ClosedFloatingPointRange<Double>,
) {
    internal companion object {
        fun parse(json: JSONObject): LiveSky {
            fun range(name: String): ClosedFloatingPointRange<Double> {
                val values = json.getJSONArray(name)
                return values.getDouble(0)..values.getDouble(1)
            }
            val burst = json.getJSONArray("shower_burst")
            return LiveSky(
                json.getInt("fps"), range("star_period_s"), json.getDouble("star_alpha").toFloat(),
                json.getDouble("sun_period_s"), json.getDouble("sun_radius").toFloat(),
                json.getDouble("sun_alpha").toFloat(), json.getDouble("moon_period_s"),
                json.getDouble("moon_alpha").toFloat(), json.getDouble("meteor_duration_s"),
                range("shower_interval_s"), range("sporadic_interval_s"),
                burst.getInt(0)..burst.getInt(1), range("shower_burst_gap_s"),
            )
        }

        fun wave(seconds: Double, period: Double, phase: Double = 0.0): Float =
            sin(2 * Math.PI * (seconds / period + phase)).toFloat()
    }
}

/** Origin in fractions of the canvas; direction is a unit vector in screen coordinates. */
data class ShootingStar(
    val originX: Float,
    val originY: Float,
    val directionX: Float,
    val directionY: Float,
    val progress: Float,
)

/** A frame shares its burst's paths and start times so it can also be drawn after the timer advances. */
internal data class ShootingStarFrame(
    private val paths: List<ShootingStar>,
    private val starts: LongArray? = null,
    private val first: Int = 0,
    private val end: Int = paths.size,
    private val now: Long = 0L,
    private val duration: Long = 1L,
) {
    val size: Int get() = end - first
    fun isEmpty() = size == 0
    fun isNotEmpty() = size > 0

    inline fun forEach(draw: (ShootingStar, Float) -> Unit) {
        for (i in first until end) {
            val path = paths[i]
            val progress = if (starts == null) path.progress else ((now - starts[i]).toDouble() / duration).toFloat()
            draw(path, progress)
        }
    }

    companion object {
        val EMPTY = ShootingStarFrame(emptyList())
    }
}

/** Counts eligible night time. Pausing discards an in-flight burst and freezes the next wait. */
internal class ShootingStarTimer(
    private val live: LiveSky,
    private val style: SkyEvents.MeteorStyle,
    private val seed: Long = 20261209L,
) {
    private class Burst(val paths: List<ShootingStar>, val starts: LongArray)

    private val duration = live.meteorDuration.toNanos()
    private var random = Random(seed)
    private var shower: Int? = null
    private var remaining: Long? = null
    var nextStart: Long? = null
        private set
    private var burst: Burst? = null
    internal var burstBuilds = 0
        private set
    internal var traceBuilds = 0
        private set

    fun update(now: Long, enabled: Boolean, showerSeed: Int?) {
        if (!enabled) {
            pause(now)
            return
        }
        if (shower != showerSeed) {
            shower = showerSeed
            random = Random(seed xor (showerSeed?.toLong() ?: 0L))
            remaining = null
            nextStart = null
            burst = null
        }
        if (nextStart == null) nextStart = now + (remaining ?: interval())
    }

    fun pause(now: Long) {
        nextStart?.let { remaining = (it - now).takeIf { wait -> wait > 0 } ?: interval() }
        nextStart = null
        burst = null
    }

    fun isBurstActive(now: Long): Boolean =
        burst?.let { now - it.starts.last() < duration } == true

    fun startIfDue(now: Long) {
        val next = nextStart ?: return
        if (now >= next) {
            // A late wake starts a single new burst at the current time.
            burst = newBurst(now)
            nextStart = now + interval()
        }
    }

    fun frame(now: Long): ShootingStarFrame {
        val current = burst ?: return ShootingStarFrame.EMPTY
        val starts = current.starts
        var first = 0
        while (first < starts.size && now - starts[first] >= duration) first++
        if (first == starts.size) {
            burst = null
            return ShootingStarFrame.EMPTY
        }
        var end = first
        while (end < starts.size && starts[end] <= now) end++
        return if (end == first) ShootingStarFrame.EMPTY
        else ShootingStarFrame(current.paths, starts, first, end, now, duration)
    }

    private fun interval(): Long =
        random.sample(if (shower == null) live.sporadicInterval else live.showerInterval).toNanos()

    private fun newBurst(now: Long): Burst {
        burstBuilds++
        val peak = shower
        if (peak == null) {
            val right = random.nextBoolean()
            val x = if (right) style.xRange.start else style.xRange.endInclusive
            val path = trajectory(x, random.sample(style.yRange), right, random.sample(style.angleDegrees))
            return Burst(listOf(path), longArrayOf(now))
        }
        val radiant = Random(seed xor peak.toLong())
        val x = (style.xRange.start + style.xRange.endInclusive) / 2f
        val y = radiant.sample(style.yRange)
        val count = live.showerBurst.first + random.nextInt(live.showerBurst.last - live.showerBurst.first + 1)
        val firstRight = random.nextBoolean()
        val angles = style.angleDegrees
        val span = angles.endInclusive - angles.start
        var start = now
        val starts = LongArray(count)
        val paths = List(count) { index ->
            if (index > 0) start += random.sample(live.showerBurstGap).toNanos()
            starts[index] = start
            val angle = angles.start + (index + random.nextFloat()) * span / count
            trajectory(x, y, (index % 2 == 0) == firstRight, angle)
        }
        return Burst(paths, starts)
    }

    private fun trajectory(x: Float, y: Float, right: Boolean, degrees: Float): ShootingStar {
        traceBuilds++
        val angle = Math.toRadians(degrees.toDouble())
        val dx = cos(angle).toFloat() * if (right) 1f else -1f
        return ShootingStar(x, y, dx, sin(angle).toFloat(), 0f)
    }

    private fun Random.sample(range: ClosedFloatingPointRange<Float>): Float =
        range.start + nextFloat() * (range.endInclusive - range.start)

    private fun Random.sample(range: ClosedFloatingPointRange<Double>): Double =
        range.start + nextDouble() * (range.endInclusive - range.start)

    private fun Double.toNanos(): Long = (this * 1_000_000_000).roundToLong()
}

/** Counts time between accepted frames and supports changing cadence without resetting phase. */
internal class LiveSkyClock {
    private var lastFrame: Long? = null
    var seconds: Double = 0.0
        private set

    fun pause() {
        lastFrame = null
    }

    fun advance(frameNanos: Long, fps: Int): Boolean {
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
