package es.skyhours.app.sky

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tan

/** Local solar geometry (NOAA general solar position formulas). No network, no tables. */
object Solar {
    /** Sunrise/sunset elevation of the disc centre, with standard refraction and semi-diameter. */
    const val HORIZON = -0.833

    private const val MIN_PER_DEG = 4.0

    class Day(
        val latitude: Double,
        val longitude: Double,
        /** Declination in degrees at solar noon. */
        val declination: Double,
        /** Solar noon on the real timeline: minutes since the Unix epoch (UTC). */
        val noonEpochMinutes: Double,
        /** The reference date and zone for the displayed civil times. */
        val date: LocalDate,
        val zone: ZoneId,
    ) {
        /**
         * Solar noon in civil minutes after local midnight of [date] in [zone] (the clock on the wall,
         * daylight saving included). May fall slightly outside 0..1440 when the zone does not match
         * the longitude.
         */
        val noonMinutes: Double get() = toCivilMinutes(noonEpochMinutes)

        /** An instant of the real timeline [offset] minutes from solar noon. */
        fun epochAt(offset: Double): Double = noonEpochMinutes + offset

        /** Civil minutes after local midnight of [date] (unwrapped across days) of a real-timeline instant. */
        fun toCivilMinutes(epochMinutes: Double): Double {
            val sec = Math.floor(epochMinutes * 60.0)
            val ldt = LocalDateTime.ofInstant(Instant.ofEpochSecond(sec.toLong()), zone)
            val days = ldt.toLocalDate().toEpochDay() - date.toEpochDay()
            return days * 1440.0 + ldt.hour * 60.0 + ldt.minute + (ldt.second + (epochMinutes * 60.0 - sec)) / 60.0
        }

        /**
         * Minutes between solar noon and the moment the sun is at [elevation] degrees on its way
         * down (or up, mirrored), or null when it never reaches it that day.
         */
        fun offsetMinutes(elevation: Double): Double? {
            val phi = Math.toRadians(latitude)
            val dec = Math.toRadians(declination)
            val c = (sin(Math.toRadians(elevation)) - sin(phi) * sin(dec)) / (cos(phi) * cos(dec))
            if (c.isNaN() || c <= -1.0 || c >= 1.0) return null
            return Math.toDegrees(acos(c)) * MIN_PER_DEG
        }

        /** Elevation (degrees) of the sun at solar noon. */
        val noonElevation: Double get() = 90.0 - abs(latitude - declination)

        /** Elevation (degrees) at solar midnight. */
        val midnightElevation: Double get() = abs(latitude + declination) - 90.0

        /** Sunrise in civil minutes after local midnight (unwrapped), null on polar day/night. */
        val sunrise: Double? get() = sunriseEpochMinutes?.let(::toCivilMinutes)
        val sunset: Double? get() = sunsetEpochMinutes?.let(::toCivilMinutes)
        internal val sunriseEpochMinutes: Double? get() = offsetMinutes(HORIZON)?.let { epochAt(-it) }
        internal val sunsetEpochMinutes: Double? get() = offsetMinutes(HORIZON)?.let { epochAt(it) }

        fun isPolarDay() = offsetMinutes(HORIZON) == null && noonElevation > HORIZON
        fun isPolarNight() = offsetMinutes(HORIZON) == null && noonElevation <= HORIZON
    }

    /** Select the solar day in [zone] and express its times in the display calendar. */
    fun day(
        date: LocalDate, latitude: Double, longitude: Double, zone: ZoneId,
        displayDate: LocalDate = date, displayZone: ZoneId = zone,
    ): Day {
        // Solar noon in UTC minutes of the UTC day k; pick the one closest to the local noon of [date].
        val localNoonEpochMin = date.atTime(12, 0).atZone(zone).toEpochSecond() / 60.0
        var bestEpoch = 0.0
        var bestDec = 0.0
        var bestDiff = Double.MAX_VALUE
        for (k in -1..1) {
            val utcDay = date.plusDays(k.toLong())
            val (noonUtc, dec) = noonAndDeclination(utcDay, longitude)
            val epoch = utcDay.toEpochDay() * 1440.0 + noonUtc
            val diff = abs(epoch - localNoonEpochMin)
            if (diff < bestDiff) {
                bestDiff = diff; bestEpoch = epoch; bestDec = dec
            }
        }
        return Day(latitude, longitude, bestDec, bestEpoch, displayDate, displayZone)
    }

    /** Geometric solar elevation at an instant, independent of the civil time zone. */
    fun elevation(instant: Instant, latitude: Double, longitude: Double): Double =
        elevation(latitude, hourAngleAndDeclination(instant, longitude))

    /** Hour angle (-180 to 180) and declination, both in degrees. */
    fun hourAngleAndDeclination(instant: Instant, longitude: Double): Pair<Double, Double> {
        val epochMinutes = instant.epochSecond / 60.0 + instant.nano / 6.0e10
        val t = julianCenturies(epochMinutes)
        val (declination, equationOfTime) = position(t)
        val trueSolarMinutes = (epochMinutes.wrapDay() + equationOfTime + MIN_PER_DEG * longitude).wrapDay()
        return (trueSolarMinutes / MIN_PER_DEG - 180.0) to declination
    }

    /** Apparent ecliptic longitude of date in degrees, in [0, 360). */
    fun eclipticLongitude(instant: Instant): Double {
        val t = julianCenturies(instant.epochSecond / 60.0 + instant.nano / 6.0e10)
        return apparentLongitude(trueLongitude(t, meanLongitude(t), meanAnomaly(t)), node(t)).mod(360.0)
    }

    /** Geometric ecliptic longitude referred to the J2000 equinox, as used by the IMO. */
    internal fun eclipticLongitudeJ2000(instant: Instant): Double {
        val t = julianCenturies(instant.epochSecond / 60.0 + instant.nano / 6.0e10)
        return (trueLongitude(t, meanLongitude(t), meanAnomaly(t)) - 1.397 * t).mod(360.0)
    }

    private fun julianCenturies(epochMinutes: Double) = (epochMinutes / 1440.0 + 2440587.5 - 2451545.0) / 36525.0

    private fun meanLongitude(t: Double) = (280.46646 + t * (36000.76983 + t * 0.0003032)).mod(360.0)

    private fun meanAnomaly(t: Double) = Math.toRadians(357.52911 + t * (35999.05029 - 0.0001537 * t))

    private fun node(t: Double) = Math.toRadians(125.04 - 1934.136 * t)

    private fun trueLongitude(t: Double, l0: Double, mr: Double): Double {
        val centre = sin(mr) * (1.914602 - t * (0.004817 + 0.000014 * t)) +
            sin(2 * mr) * (0.019993 - 0.000101 * t) + sin(3 * mr) * 0.000289
        return l0 + centre
    }

    private fun apparentLongitude(trueLongitude: Double, node: Double) = trueLongitude - 0.00569 - 0.00478 * sin(node)

    internal fun elevation(latitude: Double, angles: Pair<Double, Double>): Double {
        val (hourAngle, declination) = angles
        val dec = Math.toRadians(declination)
        val phi = Math.toRadians(latitude)
        val sinAltitude = sin(phi) * sin(dec) + cos(phi) * cos(dec) * cos(Math.toRadians(hourAngle))
        return Math.toDegrees(asin(sinAltitude.coerceIn(-1.0, 1.0)))
    }

    /** (solar noon in UTC minutes of that UTC day, declination in degrees at that instant). */
    private fun noonAndDeclination(utcDay: LocalDate, longitude: Double): Pair<Double, Double> {
        // Julian day at 12:00 UT of utcDay; refined once with the estimated solar noon.
        val jd0 = utcDay.toEpochDay() + 2440587.5 // 00:00 UT
        var noon = 720.0 - 4.0 * longitude
        var eqTime = 0.0
        var dec = 0.0
        repeat(2) {
            val t = (jd0 + noon / 1440.0 - 2451545.0) / 36525.0
            val p = position(t)
            dec = p.first
            eqTime = p.second
            noon = 720.0 - 4.0 * longitude - eqTime
        }
        return noon to dec
    }

    /** (declination in degrees, equation of time in minutes) at Julian century [t]. */
    private fun position(t: Double): Pair<Double, Double> {
        val l0 = meanLongitude(t)
        val e = 0.016708634 - t * (0.000042037 + 0.0000001267 * t)
        val mr = meanAnomaly(t)
        val omega = node(t)
        val lambda = apparentLongitude(trueLongitude(t, l0, mr), omega)
        val eps0 = 23.0 + (26.0 + (21.448 - t * (46.815 + t * (0.00059 - t * 0.001813))) / 60.0) / 60.0
        val eps = eps0 + 0.00256 * cos(omega)
        val dec = Math.toDegrees(asin(sin(Math.toRadians(eps)) * sin(Math.toRadians(lambda))))
        val y = tan(Math.toRadians(eps) / 2).let { it * it }
        val l0r = Math.toRadians(l0)
        val eqTime = 4.0 * Math.toDegrees(
            y * sin(2 * l0r) - 2 * e * sin(mr) + 4 * e * y * sin(mr) * cos(2 * l0r) -
                0.5 * y * y * sin(4 * l0r) - 1.25 * e * e * sin(2 * mr),
        )
        return dec to eqTime
    }
}

internal fun Double.wrapDay(): Double = this - Math.floor(this / 1440.0) * 1440.0
