package com.nuvio.app.features.calendar

import com.nuvio.app.features.library.LibraryItem
import com.nuvio.app.features.notifications.isSeriesLibraryType
import com.nuvio.app.features.notifications.normalizeSeriesType
import com.nuvio.app.features.profiles.KidsContentPolicy
import com.nuvio.app.features.simkl.SimklListStatus
import com.nuvio.app.features.simkl.simklLibraryStatusDefinitions
import com.nuvio.app.features.watchprogress.WatchProgressEntry

internal const val CalendarMaxTargets = 150
private const val RecentProgressMs = 90L * CalendarDayMs

internal data class CalendarTargetSelection(val targets: List<CalendarTarget>, val limited: Boolean)

private val pausedListKeys = simklLibraryStatusDefinitions
    .filter { it.status == SimklListStatus.DROPPED || it.status == SimklListStatus.ON_HOLD }
    .mapTo(HashSet()) { it.key }

private fun calendarTarget(id: String, type: String): CalendarTarget? =
    if (id.isNotBlank() && isSeriesLibraryType(type)) CalendarTarget(id.trim(), normalizeSeriesType(type)) else null

/** Prefer recently watched series, then saved series. Never follow movies or paused/dropped shows. */
internal fun selectCalendarTargets(
    library: List<LibraryItem>,
    progress: List<WatchProgressEntry>,
    hiddenProgressIds: Set<String>,
    nowMs: Long,
    kidsFilter: Boolean,
    limit: Int = CalendarMaxTargets,
): CalendarTargetSelection {
    val excluded = library.filter { item ->
        item.listKeys.any(pausedListKeys::contains) ||
            (kidsFilter && KidsContentPolicy.isRestricted(item.genres))
    }.mapNotNull { calendarTarget(it.id, it.type) }.toSet()
    val recent = progress.asSequence()
        .filter { it.lastUpdatedEpochMs >= nowMs - RecentProgressMs && it.parentMetaId !in hiddenProgressIds }
        .sortedByDescending { it.lastUpdatedEpochMs }
        .mapNotNull { calendarTarget(it.parentMetaId, it.parentMetaType) }
    val saved = library.asSequence().sortedByDescending { it.savedAtEpochMs }
        .mapNotNull { calendarTarget(it.id, it.type) }
    val selected = (recent + saved).filterNot { it in excluded }.distinct().toList()
    return CalendarTargetSelection(selected.take(limit), selected.size > limit)
}
