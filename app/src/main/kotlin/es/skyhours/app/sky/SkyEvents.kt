package es.skyhours.app.sky

import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.MonthDay
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit
import kotlin.math.abs
import kotlin.math.roundToLong
import org.json.JSONObject

internal const val METEOR_STAR_STRENGTH = 0.9f

/** Offline events from the solar ephemeris and the packaged lunar eclipse and meteor shower data. */
class SkyEvents private constructor(
    internal val showers: List<Shower>,
    internal val eclipses: List<LunarEclipse>,
    internal val appearance: Appearance,
) {
    enum class Type { SOLSTICE, EQUINOX, METEOR_SHOWER, LUNAR_ECLIPSE }

    /**
     * [nameKey] is a string resource name. For a shower, it names the shower itself.
     * [days] is the number of local calendar days until the event or the evening it belongs to.
     * [time] is the local time of eclipse maximum, when visible. [tonight] selects the night wording when days is zero.
     * [visibleStart] and [visibleEnd] bound the visible eclipse interval. [darkStart] and [darkEnd]
     * bound the longest moon-free interval of the shower night. These times require a known place;
     * [moonUpAllNight] and [moonDownAllNight] describe the two whole-night cases.
     */
    data class Upcoming(
        val type: Type,
        val nameKey: String,
        val days: Int,
        val time: LocalTime?,
        val tonight: Boolean,
        /** Date of maximum, when different from the calendar day or evening used in the heading. */
        val peakDate: LocalDate? = null,
        val visibleStart: LocalTime? = null,
        val visibleEnd: LocalTime? = null,
        val darkStart: LocalTime? = null,
        val darkEnd: LocalTime? = null,
        val moonUpAllNight: Boolean = false,
        val moonDownAllNight: Boolean = false,
    )

    internal data class Shower(val id: String, val longitude: Double, val zhr: Int, val radiantDec: Double, val around: MonthDay) {
        fun visibleAt(lat: Double?): Boolean =
            if (lat == null) radiantDec in -20.0..60.0 else 90.0 - abs(lat - radiantDec) >= 20.0

        fun peak(year: Int): Instant = longitudeCrossing(around.atYear(year), longitude, Solar::eclipticLongitudeJ2000)
    }

    class LunarEclipse internal constructor(
        val maximum: Instant,
        val total: Boolean,
        val partialMinutes: Double,
        val totalMinutes: Double,
        val magnitude: Double,
    ) {
        private val partialHalf = (partialMinutes * 30_000).roundToLong()
        private val totalHalf = (totalMinutes * 30_000).roundToLong()
        val firstContact: Instant = maximum.minusMillis(partialHalf)
        val lastContact: Instant = maximum.plusMillis(partialHalf)
        val totalStart: Instant? = if (total) maximum.minusMillis(totalHalf) else null
        val totalEnd: Instant? = if (total) maximum.plusMillis(totalHalf) else null

        fun depth(at: Instant): Float {
            if (at <= firstContact || at >= lastContact) return 0f
            val distance = abs(Duration.between(maximum, at).toMillis())
            val fraction = (partialHalf - distance).toDouble() / (partialHalf - totalHalf)
            return (fraction.coerceAtMost(1.0) * if (total) 1.0 else magnitude).toFloat()
        }

        private fun aboveHorizon(at: Instant, lat: Double, lon: Double): Boolean =
            MoonPhase.altitude(at, lat, lon) >= 0.0

        internal fun visibleIntervals(lat: Double, lon: Double): List<Visibility> = buildList {
            // Use the same geometric horizon as the eclipse tint.
            var cursor = firstContact
            var start = cursor.takeIf { aboveHorizon(it, lat, lon) }
            while (cursor < lastContact) {
                val crossing = MoonPhase.nextHorizonCrossing(cursor, lastContact, lat, lon, 0.0)
                val end = crossing?.at ?: lastContact
                start?.takeIf { it < end }?.let { add(Visibility(it, end)) }
                if (crossing == null) break
                start = end.takeIf { crossing.rising }
                cursor = end
            }
        }
    }

    internal data class Visibility(val start: Instant, val end: Instant) {
        operator fun contains(at: Instant) = at >= start && at < end
    }

    internal data class Night(val evening: LocalDate, val start: Instant, val end: Instant) {
        operator fun contains(at: Instant) = at >= start && at < end

        fun distanceFrom(at: Instant): Duration = when {
            at < start -> Duration.between(at, start)
            at >= end -> Duration.between(end, at)
            else -> Duration.ZERO
        }
    }

    class Day internal constructor(val eclipses: List<LunarEclipse>, private val showerNights: List<Night>) {
        fun isShowerNight(at: Instant): Boolean = showerNights.any { at in it }

        /** The peak night's identity is stable across midnight and independent of the still meteor buckets. */
        internal fun showerSeed(at: Instant): Int? = showerNights.firstOrNull { at in it }?.start?.hashCode()

        internal fun eclipseDepth(at: Instant): Float = eclipses.maxOfOrNull { it.depth(at) } ?: 0f

        internal fun meteorSeed(at: Instant, starsOpacity: Float): Int? {
            if (starsOpacity <= METEOR_STAR_STRENGTH || !isShowerNight(at)) return null
            // Mix the three-minute epoch bucket before choosing roughly one in three.
            val bucket = Math.floorDiv(at.epochSecond, 180L)
            var hash = (bucket xor (bucket ushr 32)).toInt()
            hash = (hash xor (hash ushr 16)) * 0x85ebca6b.toInt()
            hash = (hash xor (hash ushr 13)) * 0xc2b2ae35.toInt()
            hash = hash xor (hash ushr 16)
            return hash.takeIf { it % 3 == 0 }
        }
    }

    internal data class MeteorStyle(
        val lengthW: Float,
        val widthW: Float,
        val minWidthPx: Float,
        val headAlpha: Float,
        val xRange: ClosedFloatingPointRange<Float>,
        val yRange: ClosedFloatingPointRange<Float>,
        val angleDegrees: ClosedFloatingPointRange<Float>,
    )

    internal data class Appearance(val meteor: MeteorStyle, val eclipseColor: Int)

    private data class Place(val lat: Double, val lon: Double)

    private data class Candidate(
        val type: Type,
        val nameKey: String,
        val at: Instant,
        val ends: Instant = at,
        val night: Night? = null,
        val peak: Instant? = null,
        val visible: Visibility? = null,
    )

    internal enum class Season(val around: MonthDay, val longitude: Double, val type: Type, val month: String) {
        MARCH(MonthDay.of(3, 20), 0.0, Type.EQUINOX, "march"),
        JUNE(MonthDay.of(6, 21), 90.0, Type.SOLSTICE, "june"),
        SEPTEMBER(MonthDay.of(9, 22), 180.0, Type.EQUINOX, "september"),
        DECEMBER(MonthDay.of(12, 21), 270.0, Type.SOLSTICE, "december");

        fun instant(year: Int): Instant = longitudeCrossing(around.atYear(year), longitude, Solar::eclipticLongitude)

        fun nameKey(lat: Double?): String {
            val name = if (lat == null) month else when (this) {
                MARCH -> if (lat >= 0) "spring" else "autumn"
                JUNE -> if (lat >= 0) "summer" else "winter"
                SEPTEMBER -> if (lat >= 0) "autumn" else "spring"
                DECEMBER -> if (lat >= 0) "winter" else "summer"
            }
            return if (type == Type.SOLSTICE) "event_solstice_$name" else "event_equinox_$name"
        }
    }

    /** Eclipses and shower nights overlapping the given civil day, including after midnight. */
    fun forDay(date: LocalDate, zone: ZoneId, lat: Double?, lon: Double?): Day {
        val place = place(lat, lon)
        val start = date.atStartOfDay(zone).toInstant()
        val end = date.plusDays(1).atStartOfDay(zone).toInstant()
        val lunar = if (place == null) emptyList() else eclipses.filter {
            it.firstContact < end && it.lastContact > start &&
                it.visibleIntervals(place.lat, place.lon).any { visible -> visible.start < end && visible.end > start }
        }
        val nights = showerCandidates(date, date, place, zone).mapNotNull { it.night }
            .filter { it.start < end && it.end > start }
        return Day(lunar, nights)
    }

    /** The next local event from today through [days] calendar days ahead, inclusive. */
    fun upcoming(
        from: Instant,
        days: Int = 3,
        zone: ZoneId = ZoneId.systemDefault(),
        lat: Double? = null,
        lon: Double? = null,
        enabled: Boolean = true,
    ): Upcoming? {
        if (!enabled) return null
        return upcomingForDay(from.atZone(zone).toLocalDate(), days, zone, lat, lon)(from)
    }

    /** Calculates candidates for a civil date once, then selects the next event at any instant that day. */
    internal fun upcomingForDay(
        today: LocalDate,
        days: Int = 3,
        zone: ZoneId,
        lat: Double?,
        lon: Double?,
    ): (Instant) -> Upcoming? {
        val inWindow = windowEvents(today, days, zone, place(lat, lon))
        return { from -> inWindow.firstOrNull { it.ends > from }?.event?.value }
    }

    /** An upcoming event with the civil [date] it is listed under (the evening, for a night event). */
    data class Dated(val date: LocalDate, val event: Upcoming)

    /**
     * Every event of the next twelve months that has not ended at [from], in order, with the day it belongs to.
     * Seasons and meteor showers carry their local time of occurrence in [Upcoming.time] (and [Upcoming.peakDate]
     * when that is not the listed day); eclipses keep the time of their maximum when it is visible.
     * Without a place the lunar eclipses are left out (visibility needs coordinates).
     */
    fun upcomingYear(from: Instant, zone: ZoneId = ZoneId.systemDefault(), lat: Double? = null, lon: Double? = null): List<Dated> {
        val today = from.atZone(zone).toLocalDate()
        val days = ChronoUnit.DAYS.between(today, today.plusYears(1)).toInt()
        return windowEvents(today, days, zone, place(lat, lon))
            .filter { it.ends > from }
            .map { entry ->
                val event = entry.event.value
                if (event.type == Type.LUNAR_ECLIPSE) return@map Dated(entry.date, event)
                val local = entry.at.atZone(zone)
                Dated(entry.date, event.copy(time = local.toLocalTime(), peakDate = local.toLocalDate().takeIf { it != entry.date }))
            }
    }

    private class WindowEvent(
        val at: Instant,
        val ends: Instant,
        val date: LocalDate,
        val event: Lazy<Upcoming>,
    )

    private fun windowEvents(today: LocalDate, days: Int, zone: ZoneId, place: Place?): List<WindowEvent> {
        require(days >= 0)
        val last = today.plusDays(days.toLong())
        val start = today.atStartOfDay(zone).toInstant()
        val candidates = buildList {
            for (year in (today.year - 1)..(last.year + 1)) {
                for (season in Season.entries) {
                    if (nearWindow(season.around.atYear(year), today, last)) {
                        add(Candidate(season.type, season.nameKey(place?.lat), season.instant(year)))
                    }
                }
            }
            addAll(showerCandidates(today, last, place, zone))
            if (place != null) {
                val end = last.plusDays(2).atStartOfDay(zone).toInstant()
                for (eclipse in eclipses) {
                    if (eclipse.lastContact <= start || eclipse.firstContact >= end) continue
                    for (visible in eclipse.visibleIntervals(place.lat, place.lon)) {
                        if (visible.end <= start) continue
                        val seesTotality = eclipse.totalStart != null && eclipse.totalEnd != null &&
                            visible.start < eclipse.totalEnd && visible.end > eclipse.totalStart
                        val key = when {
                            seesTotality -> "event_lunar_total"
                            eclipse.total -> "event_lunar_partial_only"
                            else -> "event_lunar_partial"
                        }
                        val at = eclipse.maximum.coerceIn(visible.start, visible.end.minusNanos(1))
                        val night = nearestNight(at, place, zone)?.takeIf { at in it }
                        val peak = eclipse.maximum.takeIf { it in visible }
                        add(Candidate(Type.LUNAR_ECLIPSE, key, at, visible.end, night, peak, visible))
                    }
                }
            }
        }
        return candidates.map { it to maxOf(today, it.night?.evening ?: it.at.atZone(zone).toLocalDate()) }
            .filter { (_, date) -> date <= last }
            .sortedBy { (event, _) -> event.at }
            .map { (event, date) ->
                val remaining = ChronoUnit.DAYS.between(today, date).toInt()
                val peak = event.peak?.atZone(zone)
                WindowEvent(event.at, event.ends, date, lazy {
                    val dark = if (event.type == Type.METEOR_SHOWER && place != null && event.night != null)
                        darkWindow(event.night, place.lat, place.lon) else null
                    Upcoming(
                        event.type, event.nameKey, remaining, peak?.toLocalTime(),
                        event.night?.evening == today, peak?.toLocalDate()?.takeIf { it != date },
                        event.visible?.start?.atZone(zone)?.toLocalTime(), event.visible?.end?.atZone(zone)?.toLocalTime(),
                        dark?.interval?.start?.atZone(zone)?.toLocalTime(), dark?.interval?.end?.atZone(zone)?.toLocalTime(),
                        dark?.upAllNight == true, dark?.downAllNight == true,
                    )
                })
            }
    }

    internal data class DarkWindow(val interval: Visibility?, val upAllNight: Boolean, val downAllNight: Boolean)

    internal fun darkWindow(night: Night, lat: Double, lon: Double): DarkWindow {
        var cursor = night.start
        var start: Instant? = cursor.takeIf { MoonPhase.altitude(it, lat, lon) < 0.0 }
        val intervals = mutableListOf<Visibility>()
        while (cursor < night.end) {
            val crossing = MoonPhase.nextHorizonCrossing(cursor, night.end, lat, lon, 0.0)
            val end = crossing?.at ?: night.end
            start?.takeIf { it < end }?.let { intervals.add(Visibility(it, end)) }
            if (crossing == null) break
            start = end.takeIf { !crossing.rising }
            cursor = end
        }
        val longest = intervals.maxByOrNull { Duration.between(it.start, it.end) }
        return DarkWindow(longest, longest == null, longest?.start == night.start && longest.end == night.end)
    }

    private fun showerCandidates(first: LocalDate, last: LocalDate, place: Place?, zone: ZoneId): List<Candidate> =
        buildList {
            for (year in (first.year - 1)..(last.year + 1)) {
                for (shower in showers) {
                    if (!shower.visibleAt(place?.lat) || !nearWindow(shower.around.atYear(year), first, last)) continue
                    val peak = shower.peak(year)
                    val night = nearestNight(peak, place, zone) ?: continue
                    add(Candidate(Type.METEOR_SHOWER, "shower_${shower.id}", peak, night.end, night))
                }
            }
        }

    private fun nearestNight(at: Instant, place: Place?, zone: ZoneId): Night? {
        val date = at.atZone(zone).toLocalDate()
        return (-1L..1L).mapNotNull { nightStarting(date.plusDays(it), place, zone) }
            .minByOrNull { it.distanceFrom(at) }
    }

    private fun nightStarting(date: LocalDate, place: Place?, zone: ZoneId): Night? {
        val tomorrow = date.plusDays(1)
        if (place == null) {
            return Night(date, date.atTime(18, 0).atZone(zone).toInstant(), tomorrow.atTime(6, 0).atZone(zone).toInstant())
        }
        val evening = Solar.day(date, place.lat, place.lon, zone)
        val morning = Solar.day(tomorrow, place.lat, place.lon, zone)
        val set = evening.offsetMinutes(Solar.HORIZON)
        val rise = morning.offsetMinutes(Solar.HORIZON)
        if (set == null && rise == null && evening.isPolarDay()) return null
        // A missing contact is bounded by the solar noon in polar night or midnight in polar day.
        val afterNoon = set ?: if (evening.isPolarDay()) 720.0 else 0.0
        val beforeNoon = rise ?: if (morning.isPolarDay()) 720.0 else 0.0
        val sunset = Instant.ofEpochMilli((evening.epochAt(afterNoon) * 60_000).roundToLong())
        val sunrise = Instant.ofEpochMilli((morning.epochAt(-beforeNoon) * 60_000).roundToLong())
        return if (sunset < sunrise) Night(sunset.atZone(zone).toLocalDate(), sunset, sunrise) else null
    }

    companion object {
        fun parse(json: String): SkyEvents {
            val root = JSONObject(json)
            val showers = root.objects("showers").map {
                Shower(it.getString("id"), it.getDouble("solar_longitude"), it.getInt("zhr"),
                    it.getDouble("radiant_dec"), MonthDay.parse("--" + it.getString("around")))
            }
            val eclipses = root.objects("lunar_eclipses").map {
                LunarEclipse(
                    maximum = OffsetDateTime.parse(it.getString("max")).toInstant(),
                    total = it.getString("type") == "total",
                    partialMinutes = it.getDouble("partial_min"),
                    totalMinutes = it.getDouble("total_min"),
                    magnitude = it.getDouble("umbral_mag"),
                )
            }
            val meteor = root.getJSONObject("meteor")
            return SkyEvents(showers, eclipses, Appearance(
                MeteorStyle(
                    meteor.getDouble("length_w").toFloat(), meteor.getDouble("width_w").toFloat(),
                    meteor.getDouble("min_width_px").toFloat(), meteor.getDouble("head_alpha").toFloat(),
                    meteor.range("x_range"), meteor.range("y_range"), meteor.range("angle_degrees"),
                ),
                parseHex(root.getString("eclipse_color")),
            ))
        }

        private fun JSONObject.objects(key: String): List<JSONObject> =
            getJSONArray(key).let { array -> List(array.length()) { array.getJSONObject(it) } }

        private fun JSONObject.range(key: String): ClosedFloatingPointRange<Float> =
            getJSONArray(key).let { it.getDouble(0).toFloat()..it.getDouble(1).toFloat() }

        private fun place(lat: Double?, lon: Double?): Place? =
            if (lat != null && lon != null && lat in -90.0..90.0 && lon in -180.0..180.0) Place(lat, lon) else null

        private fun nearWindow(around: LocalDate, first: LocalDate, last: LocalDate): Boolean =
            around >= first.minusDays(5) && around <= last.plusDays(5)

        private fun longitudeCrossing(around: LocalDate, target: Double, longitude: (Instant) -> Double): Instant {
            var lo = around.minusDays(3).atStartOfDay(ZoneOffset.UTC).toEpochSecond()
            var hi = around.plusDays(4).atStartOfDay(ZoneOffset.UTC).toEpochSecond()
            while (hi - lo > 1) {
                val mid = (lo + hi) / 2
                val distance = (longitude(Instant.ofEpochSecond(mid)) - target + 180.0).mod(360.0) - 180.0
                if (distance < 0) lo = mid else hi = mid
            }
            return Instant.ofEpochSecond(hi)
        }
    }
}
