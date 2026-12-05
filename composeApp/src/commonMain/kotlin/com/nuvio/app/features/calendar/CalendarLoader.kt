package com.nuvio.app.features.calendar

import com.nuvio.app.features.addons.AddonRepository
import com.nuvio.app.features.details.MetaDetails
import com.nuvio.app.features.details.MetaDetailsRepository
import com.nuvio.app.features.profiles.KidsContentPolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeoutOrNull

internal data class CalendarLoadState(
    val entries: List<CalendarEntry> = emptyList(),
    val isLoading: Boolean = true,
    val failedCount: Int = 0,
)

/** Foreground-only metadata requests; no independent account, persisted schedule or notifications. */
internal suspend fun loadCalendar(
    selection: CalendarTargetSelection,
    kidsFilter: Boolean,
    today: Long,
    forceRefresh: Boolean,
    onUpdate: (CalendarLoadState) -> Unit,
) {
    try {
        if (selection.targets.isNotEmpty()) {
            AddonRepository.initialize()
            withTimeoutOrNull(10_000L) { AddonRepository.awaitManifestsLoaded() }
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        onUpdate(CalendarLoadState(isLoading = false, failedCount = selection.targets.size))
        return
    }
    // Keep only the visible date window, with a buffer for timezone changes while open.
    val dayRange = (CalendarMonth.of(today).plus(-1).firstDay - 2)..(today + CalendarFutureDays + 2)
    loadCalendarTargets(selection.targets, kidsFilter, dayRange, onUpdate) { target ->
        MetaDetailsRepository.fetch(target.type, target.id, cacheResult = false, forceRefresh = forceRefresh)
    }
}

internal suspend fun loadCalendarTargets(
    targets: List<CalendarTarget>,
    kidsFilter: Boolean,
    dayRange: LongRange,
    onUpdate: (CalendarLoadState) -> Unit,
    fetch: suspend (CalendarTarget) -> MetaDetails?,
) = coroutineScope {
    val entries = mutableListOf<CalendarEntry>()
    var failed = 0
    targets.chunked(4).forEach { batch ->
        val results = batch.map { target ->
            async {
                val meta = try {
                    withTimeoutOrNull(20_000L) { fetch(target) }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    null
                }
                ensureActive()
                when {
                    meta == null -> null
                    kidsFilter && KidsContentPolicy.isRestricted(meta) -> emptyList()
                    else -> meta.calendarEntries(target, dayRange)
                }
            }
        }.awaitAll()
        ensureActive()
        failed += results.count { it == null }
        results.filterNotNull().forEach { entries.addAll(it) }
        onUpdate(CalendarLoadState(entries.toList(), isLoading = true, failedCount = failed))
    }
    ensureActive()
    onUpdate(CalendarLoadState(entries.toList(), isLoading = false, failedCount = failed))
}
