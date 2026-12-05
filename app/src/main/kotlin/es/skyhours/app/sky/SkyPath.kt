package es.skyhours.app.sky

import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.sin

/** Projects the hour angle of a body onto the horizontal arc of the sky. All angles are in degrees. */
object SkyPath {
    private fun horizonAngle(declination: Double, latitude: Double, h0: Double): Double? {
        val phi = Math.toRadians(latitude)
        val dec = Math.toRadians(declination)
        val cosine = (sin(Math.toRadians(h0)) - sin(phi) * sin(dec)) / (cos(phi) * cos(dec))
        return if (cosine > -1.0 && cosine < 1.0) Math.toDegrees(acos(cosine)) else null
    }

    /** 0 at rise, 0.5 at transit, 1 at set, or null when the body does not cross the horizon. */
    fun progress(hourAngle: Double, declination: Double, latitude: Double, h0: Double): Double? =
        horizonAngle(declination, latitude, h0)?.let { progress(hourAngle, it) }

    private fun progress(hourAngle: Double, horizonAngle: Double) = 0.5 + hourAngle / (2 * horizonAngle)

    fun x(p: Double, north: Boolean, arc: Arc): Float =
        mirror(arc.xRise + (arc.xSet - arc.xRise) * p.coerceIn(arc.pMin, arc.pMax), north)

    fun circumpolarX(hourAngle: Double, north: Boolean, arc: Arc): Float =
        mirror(0.5 + arc.circumpolarAmplitude * sin(Math.toRadians(hourAngle)), north)

    internal fun xAt(hourAngle: Double, declination: Double, latitude: Double, horizon: Double, arc: Arc): Float {
        val north = latitude >= 0.0
        val angle = horizonAngle(declination, latitude, horizon)
        if (angle == null || angle >= 150.0) return circumpolarX(hourAngle, north, arc)

        val crossing = x(progress(hourAngle, angle), north, arc)
        val polar = circumpolarX(hourAngle, north, arc)
        val longArc = ((angle - 120.0) / 30.0).coerceIn(0.0, 1.0).toFloat()
        // A grazing rise/set can last only a few minutes. Taper out its increasingly steep arc.
        val grazing = ColorMath.smoothstep(0f, 20f, angle.toFloat())
        // Twilight can keep a body visible through lower culmination even when it sets. Join the
        // two ends of the arc there so the hour-angle wrap from +180 to -180 stays continuous.
        val lowerTransit = ColorMath.smoothstep(150f, 180f, abs(hourAngle).toFloat())
        // Near a pole even a small change in declination can move the horizon angle sharply.
        val polarLatitude = ColorMath.smoothstep(80f, 88f, abs(latitude).toFloat())
        val crossingWeight = (1f - longArc) * grazing * (1f - lowerTransit) * (1f - polarLatitude)
        return polar + (crossing - polar) * crossingWeight
    }

    private fun mirror(x: Double, north: Boolean) = (if (north) x else 1.0 - x).toFloat()
}
