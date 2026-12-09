package es.skyhours.app.ui

import es.skyhours.app.data.AppSettings
import es.skyhours.app.sky.Anchor
import es.skyhours.app.sky.Celestial
import es.skyhours.app.sky.ScheduleConfig
import es.skyhours.app.sky.ScheduleKind
import es.skyhours.app.sky.Sky
import es.skyhours.app.sky.SkyPalette
import es.skyhours.app.sky.SkySchedule
import es.skyhours.app.sky.SkyState
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * [time] is null when the sky has no time today. [clockGap] tells why when the anchor exists but sits in the hour a
 * clock change skips (so the sky is not "skipped" the way a polar day skips it): it simply has no set time today.
 */
internal data class SkyTilePreview(
    val state: SkyState, val time: DatedTime?, val clockGap: Boolean = false, val instant: Instant? = null,
)

internal data class SkyGrid(
    val tiles: Map<String, SkyTilePreview>,
    val showToday: Boolean,
    val skippedWithoutDate: Boolean,
)

/** Caches scheduled previews for the day and follows the current solar occurrence across day boundaries. */
internal class SkyGridCache(
    private val palette: SkyPalette,
    private val celestial: Celestial,
    private val resolve: (AppSettings, Instant, ZoneId, Sky) -> SkyState,
) {
    private data class Key(
        val config: ScheduleConfig,
        val phoneDate: LocalDate,
        val phoneZone: ZoneId,
        val placeDay: SkySchedule.SunDaySelection,
        val stars: Boolean,
        val oledNight: Boolean,
    )

    private class Day(
        val key: Key,
        val grid: SkyGrid,
        val anchors: Map<String, Anchor>,
        val sunTimeline: List<Anchor>?,
    ) {
        var activeOverride: Pair<Anchor, SkyGrid>? = null
    }

    private var cached: Day? = null

    fun get(settings: AppSettings, now: ZonedDateTime): SkyGrid {
        val config = settings.toConfig()
        val placeDay = SkySchedule.selectSunDay(config, now)
        val key = Key(config, now.toLocalDate(), now.zone, placeDay, settings.stars, settings.oledNight)
        val day = cached?.takeIf { it.key == key } ?: buildDay(settings, now, key).also { cached = it }
        val timeline = day.sunTimeline ?: return day.grid
        val active = SkySchedule.dominantSunAnchor(timeline, now.toInstant())
        val id = active.sky.id
        if (day.anchors[id]?.epochMinutes == active.minutes) return day.grid
        day.activeOverride?.let { (anchor, grid) -> if (anchor === active) return grid }

        val preview = sunPreview(settings, active.sky, active.minutes, now.zone)
        return day.grid.copy(tiles = day.grid.tiles + (id to preview)).also { day.activeOverride = active to it }
    }

    private fun buildDay(settings: AppSettings, now: ZonedDateTime, key: Key): Day {
        val date = key.phoneDate
        val zone = key.phoneZone
        val sunDay = key.placeDay.takeIf { !settings.fixed && settings.schedule == ScheduleKind.SUN }
        val anchors = if (settings.fixed) emptyMap() else
            SkySchedule.anchors(palette, key.config, now, sunDay).associateBy { it.sky.id }
        val tiles = palette.skies.associate { sky ->
            val preview = anchors[sky.id]?.let { anchor ->
                val epoch = anchor.epochMinutes
                if (epoch != null) {
                    sunPreview(settings, sky, epoch, zone)
                } else {
                    val time = datedTime(anchor.minutes, date)
                    val local = time.date.atStartOfDay().plusMinutes(time.minutes.toLong())
                    // atZone shifts a nonexistent wall time forward across the gap.
                    val instant = local.atZone(zone).takeIf { it.toLocalDateTime() == local }?.toInstant()
                    if (instant == null) SkyTilePreview(SkySchedule.fixedState(celestial, sky), null, clockGap = true)
                    else SkyTilePreview(resolve(settings, instant, zone, sky), time, instant = instant)
                }
            }
            sky.id to (preview ?: SkyTilePreview(SkySchedule.fixedState(celestial, sky), null))
        }
        val grid = SkyGrid(
            tiles = tiles,
            showToday = sunDay?.isDistant == true,
            skippedWithoutDate = sunDay != null && (sunDay.isDistant || sunDay.date != date),
        )
        val timeline = sunDay?.let { SkySchedule.sunTimeline(palette, key.config, now) }
        return Day(key, grid, anchors, timeline)
    }

    private fun sunPreview(settings: AppSettings, sky: Sky, epochMinutes: Double, zone: ZoneId): SkyTilePreview {
        val instant = Instant.ofEpochMilli(Math.round(epochMinutes * 60_000.0))
        return SkyTilePreview(resolve(settings, instant, zone, sky), datedTime(epochMinutes, zone), instant = instant)
    }
}
