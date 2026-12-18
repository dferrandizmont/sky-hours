package es.skyhours.app.sky

import java.time.Instant
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tan

internal const val NEW_MOON_ILLUMINATION = 0.03f

/**
 * How the moon looks: the lit fraction of the disc, whether it is waxing, and the hemisphere it is
 * seen from. In the northern hemisphere a waxing moon is lit on the right and a waning one on the
 * left; in the southern hemisphere it is the other way round.
 */
data class MoonLook(
    val illumination: Float,
    val waxing: Boolean,
    val north: Boolean = true,
    /** Umbral eclipse depth from 0 (unaffected) to 1 (totality). */
    val eclipse: Float = 0f,
    /**
     * Degrees, clockwise on the screen, that turn the moon drawn as [litRight] says into the moon as seen from the
     * place: its bright limb points at the sun. 0 is the vertical terminator of the still images.
     */
    val tiltDegrees: Float = 0f,
) {
    val litRight: Boolean get() = waxing == north

    companion object {
        /** The still image of the app and the PNGs: a waxing crescent, lit on the right. */
        val CRESCENT = MoonLook(0.40f, waxing = true, north = true)
    }
}

enum class PhaseName {
    NEW, WAXING_CRESCENT, FIRST_QUARTER, WAXING_GIBBOUS, FULL, WANING_GIBBOUS, LAST_QUARTER, WANING_CRESCENT,
}

/**
 * Moon phase for an instant, from the sun-moon elongation (Meeus, Astronomical Algorithms ch. 47,
 * the ten largest lunar longitude terms and the sun's equation of centre): good to well under an
 * hour, far inside the half day the picture needs. No tables, no network.
 */
object MoonPhase {
    internal const val SYNODIC_DAYS = 29.530588853
    internal const val HORIZON = 0.125

    private fun rad(deg: Double) = Math.toRadians(deg)

    private fun julianDay(instant: Instant) = instant.epochSecond / 86400.0 + instant.nano / 86400e9 + 2440587.5

    /** Ecliptic longitude and latitude of the moon in degrees (Meeus ch. 47, truncated series), and the Julian centuries. */
    private class Ecliptic(val lon: Double, val lat: Double, val t: Double)

    private fun ecliptic(jd: Double): Ecliptic {
        val t = (jd - 2451545.0) / 36525.0
        val lMoon = 218.3164477 + 481267.88123421 * t
        val d = 297.8501921 + 445267.1114034 * t
        val m = 357.5291092 + 35999.0502909 * t
        val mm = 134.9633964 + 477198.8675055 * t
        val f = 93.2720950 + 483202.0175233 * t
        val lon = lMoon +
            6.288774 * sin(rad(mm)) +
            1.274027 * sin(rad(2 * d - mm)) +
            0.658314 * sin(rad(2 * d)) +
            0.213618 * sin(rad(2 * mm)) -
            0.185116 * sin(rad(m)) -
            0.114332 * sin(rad(2 * f)) +
            0.058793 * sin(rad(2 * d - 2 * mm)) +
            0.057066 * sin(rad(2 * d - m - mm)) +
            0.053322 * sin(rad(2 * d + mm)) +
            0.045758 * sin(rad(2 * d - m))
        val lat = 5.128122 * sin(rad(f)) +
            0.280602 * sin(rad(mm + f)) +
            0.277693 * sin(rad(mm - f)) +
            0.173237 * sin(rad(2 * d - f)) +
            0.055413 * sin(rad(2 * d - mm + f)) +
            0.046271 * sin(rad(2 * d - mm - f)) +
            0.032573 * sin(rad(2 * d + f)) +
            0.017198 * sin(rad(2 * mm + f)) +
            0.009266 * sin(rad(2 * d + mm - f)) +
            0.008823 * sin(rad(2 * mm - f)) +
            0.008247 * sin(rad(2 * d - m - f))
        return Ecliptic(lon, lat, t)
    }

    /** Ecliptic longitude of the moon minus that of the sun, in degrees 0..360 (0 new, 90 first quarter, 180 full). */
    fun elongation(instant: Instant): Double = elongation(ecliptic(julianDay(instant)))

    private fun elongation(e: Ecliptic): Double {
        val t = e.t
        val m = 357.5291092 + 35999.0502909 * t
        val l0 = 280.46646 + 36000.76983 * t
        val centre = (1.914602 - 0.004817 * t) * sin(rad(m)) + 0.019993 * sin(rad(2 * m))
        val sun = l0 + centre
        return ((e.lon - sun) % 360.0 + 360.0) % 360.0
    }

    /** Geocentric altitude of the moon in degrees above the horizon of a place (north latitude, east longitude, degrees). */
    fun altitude(instant: Instant, latitude: Double, longitude: Double): Double =
        position(instant, latitude, longitude).altitude

    class Position(val altitude: Double, val hourAngle: Double, val declination: Double)

    fun position(instant: Instant, latitude: Double, longitude: Double): Position {
        val jd = julianDay(instant)
        return position(jd, ecliptic(jd), latitude, longitude)
    }

    internal fun positionAndLook(instant: Instant, latitude: Double, longitude: Double): Pair<Position, MoonLook> {
        val jd = julianDay(instant)
        val e = ecliptic(jd)
        val position = position(jd, e, latitude, longitude)
        val look = lookOf(elongation(e), north = latitude >= 0.0)
        return position to look.copy(tiltDegrees = tiltDegrees(instant, latitude, longitude, position, look.litRight))
    }

    /** Altitude (degrees) from where the tilt is blended back into the vertical look, and where it is gone (the zenith). */
    private const val TILT_ZENITH_FROM = 80.0
    private const val TILT_ZENITH_TO = 90.0

    /**
     * How far the moon is turned on screen (degrees, clockwise, -180..180) relative to the vertical look
     * ([litRight] side lit, terminator upright), so that its bright limb points at the sun as it does in the sky.
     * The zenith is up. Meeus ch. 48 and ch. 14: the position angle of the bright limb,
     * `tan chi = cos d0 sin(a0 - a) / (sin d0 cos d - cos d0 sin d cos(a0 - a))` (sun d0, a0; moon d, a; and
     * a0 - a is the moon's hour angle minus the sun's), is measured from the north of the disc towards the east; the
     * parallactic angle `tan q = sin H / (tan phi cos d - sin d cos H)` is how far the sky's north is turned away from
     * the zenith. On screen the limb then lies `q - chi` clockwise from up. Near the zenith "up" stops meaning
     * anything, so over the last 10 degrees of altitude the turn eases back to the vertical look instead of
     * spinning: always finite, never a jump.
     */
    internal fun tiltDegrees(instant: Instant, latitude: Double, longitude: Double, position: Position, litRight: Boolean): Float {
        val (sunHourAngle, sunDeclination) = Solar.hourAngleAndDeclination(instant, longitude)
        val phi = rad(latitude)
        val dec = rad(position.declination)
        val hour = rad(position.hourAngle)
        val sunDec = rad(sunDeclination)
        val dAlpha = rad(position.hourAngle - sunHourAngle) // sun's right ascension minus the moon's
        val chi = atan2(
            cos(sunDec) * sin(dAlpha),
            sin(sunDec) * cos(dec) - cos(sunDec) * sin(dec) * cos(dAlpha),
        )
        val q = atan2(sin(hour), tan(phi) * cos(dec) - sin(dec) * cos(hour))
        val limbFromUp = Math.toDegrees(q - chi) // clockwise from the zenith
        var tilt = limbFromUp - if (litRight) 90.0 else -90.0
        if (!tilt.isFinite()) return 0f
        // Ease to the vertical look at the zenith, on the unit vector so the angle stays continuous.
        val weight = ColorMath.smoothstep(TILT_ZENITH_TO.toFloat(), TILT_ZENITH_FROM.toFloat(), position.altitude.toFloat()).toDouble()
        if (weight < 1.0) {
            val t = rad(tilt)
            val x = weight * sin(t)
            val y = weight * cos(t) + (1.0 - weight)
            tilt = if (x * x + y * y < 1e-9) 0.0 else Math.toDegrees(atan2(x, y))
        }
        return ((tilt + 180.0).mod(360.0) - 180.0).toFloat()
    }

    private fun position(jd: Double, e: Ecliptic, latitude: Double, longitude: Double): Position {
        val eps = rad(23.439291 - 0.0130042 * e.t)
        val lam = rad(e.lon)
        val beta = rad(e.lat)
        val sinDec = sin(beta) * cos(eps) + cos(beta) * sin(eps) * sin(lam)
        val dec = asin(sinDec)
        val ra = atan2(sin(lam) * cos(eps) - tan(beta) * sin(eps), cos(lam))
        val gmst = 280.46061837 + 360.98564736629 * (jd - 2451545.0) + 0.000387933 * e.t * e.t
        val hourAngle = rad(gmst + longitude) - ra
        val phi = rad(latitude)
        val sinAltitude = sin(phi) * sinDec + cos(phi) * cos(dec) * cos(hourAngle)
        return Position(
            altitude = Math.toDegrees(asin(sinAltitude.coerceIn(-1.0, 1.0))),
            hourAngle = (Math.toDegrees(hourAngle) + 180.0).mod(360.0) - 180.0,
            declination = Math.toDegrees(dec),
        )
    }

    /** What the moon does next: it rises or it sets, at [at]. */
    class Event(val rising: Boolean, val at: Instant)

    /**
     * The next moonrise or moonset after [from] at a place, within 36 hours (null if neither: polar
     * regions). The moon counts as risen above +0.125 degrees of geocentric altitude (parallax,
     * refraction and the radius of the disc together). Search in five-minute steps, checking for a
     * local extremum near the horizon so two crossings in a single step are still found.
     */
    fun nextEvent(from: Instant, latitude: Double, longitude: Double, checkCancellation: () -> Unit = {}): Event? =
        nextHorizonCrossing(from, from.plusSeconds(36 * 3600L), latitude, longitude, HORIZON, checkCancellation)

    internal fun nextHorizonCrossing(
        from: Instant, until: Instant, latitude: Double, longitude: Double, horizon: Double,
        checkCancellation: () -> Unit = {},
    ): Event? {
        fun f(i: Instant): Double {
            checkCancellation()
            return altitude(i, latitude, longitude) - horizon
        }
        fun crossing(lo: Instant, hi: Instant, rising: Boolean): Event {
            var before = lo
            var after = hi
            while (after.toEpochMilli() - before.toEpochMilli() > 1) {
                val mid = before.plusMillis((after.toEpochMilli() - before.toEpochMilli()) / 2)
                if ((f(mid) < 0) == rising) before = mid else after = mid
            }
            return Event(rising, after)
        }

        fun slope(t: Instant) = f(t.plusSeconds(1)) - f(t.minusSeconds(1))

        var t0 = from
        var f0 = f(t0)
        while (t0 < until) {
            val t1 = minOf(t0.plusSeconds(300), until)
            val f1 = f(t1)
            val below = f0 < 0
            if (below != (f1 < 0)) return crossing(t0, t1, rising = below)
            if (abs(f0) < 0.5 && abs(f1) < 0.5) {
                // Below the horizon only a maximum can cross it, above only a minimum.
                val direction = if (below) 1 else -1
                if (direction * slope(t0) > 0 && direction * slope(t1) < 0) {
                    var lo = t0
                    var hi = t1
                    while (hi.toEpochMilli() - lo.toEpochMilli() > 1) {
                        val mid = lo.plusMillis((hi.toEpochMilli() - lo.toEpochMilli()) / 2)
                        if (direction * slope(mid) > 0) lo = mid else hi = mid
                    }
                    if ((f(hi) < 0) != below) return crossing(t0, hi, rising = below)
                }
            }
            t0 = t1
            f0 = f1
        }
        return null
    }

    /** Lit fraction 0..1 for an elongation in degrees. */
    fun illuminationOf(elongation: Double): Double = (1.0 - cos(rad(elongation))) / 2.0

    internal fun illumination(instant: Instant): Double = illuminationOf(elongation(instant))

    /** Waxing: between new and full (elongation 0..180). */
    internal fun isWaxing(instant: Instant): Boolean = elongation(instant) < 180.0

    fun lookAt(instant: Instant, north: Boolean = true): MoonLook = lookOf(elongation(instant), north)

    private fun lookOf(elongation: Double, north: Boolean) =
        MoonLook(illuminationOf(elongation).toFloat(), waxing = elongation < 180.0, north = north)

    /** Name of a look: quarters within 3 % of one half, new and full within 2 % of the ends. */
    fun nameOf(look: MoonLook): PhaseName {
        val k = look.illumination
        return when {
            k < 0.02f -> PhaseName.NEW
            k > 0.98f -> PhaseName.FULL
            abs(k - 0.5f) <= 0.03f -> if (look.waxing) PhaseName.FIRST_QUARTER else PhaseName.LAST_QUARTER
            k < 0.5f -> if (look.waxing) PhaseName.WAXING_CRESCENT else PhaseName.WANING_CRESCENT
            else -> if (look.waxing) PhaseName.WAXING_GIBBOUS else PhaseName.WANING_GIBBOUS
        }
    }
}
