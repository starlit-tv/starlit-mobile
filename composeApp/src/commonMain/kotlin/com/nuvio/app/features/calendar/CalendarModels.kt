package com.nuvio.app.features.calendar

import com.nuvio.app.core.time.EpisodeReleaseDatePlatform
import com.nuvio.app.features.details.MetaDetails

internal data class CalendarTarget(val id: String, val type: String)

internal data class CalendarEntry(
    val target: CalendarTarget,
    val showName: String,
    val poster: String?,
    val videoId: String,
    val season: Int,
    val episode: Int,
    val episodeTitle: String,
    val released: String,
) {
    val key: String get() = "${target.type}|${target.id}|$season|$episode"
}

internal data class CalendarDay(val epochDay: Long, val entries: List<CalendarEntry>)

internal fun MetaDetails.calendarEntries(target: CalendarTarget, dayRange: LongRange): List<CalendarEntry> =
    videos.mapNotNull { video ->
        val season = video.season?.takeIf { it > 0 } ?: return@mapNotNull null
        val episode = video.episode?.takeIf { it > 0 } ?: return@mapNotNull null
        val id = video.id.takeIf { it.isNotBlank() } ?: return@mapNotNull null
        val released = video.released ?: return@mapNotNull null
        val day = calendarReleaseDay(released) ?: return@mapNotNull null
        if (day !in dayRange) return@mapNotNull null
        CalendarEntry(target, name.ifBlank { target.id }, poster, id, season, episode, video.title, released)
    }

internal fun buildCalendarDays(
    entries: List<CalendarEntry>,
    from: Long,
    to: Long,
    localDateAtEpochMs: (Long) -> String? = EpisodeReleaseDatePlatform::localIsoDateAtEpochMs,
): List<CalendarDay> = entries.mapNotNull { entry ->
    val day = calendarReleaseDay(entry.released, localDateAtEpochMs) ?: return@mapNotNull null
    if (day in from..to) day to entry else null
}.distinctBy { (_, entry) -> entry.key }
    .groupBy({ it.first }, { it.second })
    .entries.sortedBy { it.key }
    .map { (day, episodes) ->
        CalendarDay(day, episodes.sortedWith(compareBy<CalendarEntry> { it.showName.lowercase() }
            .thenBy { it.season }.thenBy { it.episode }.thenBy { it.target.id }))
    }
