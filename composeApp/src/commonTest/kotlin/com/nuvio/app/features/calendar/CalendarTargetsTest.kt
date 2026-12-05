package com.nuvio.app.features.calendar

import com.nuvio.app.features.library.LibraryItem
import com.nuvio.app.features.watchprogress.WatchProgressEntry
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CalendarTargetsTest {
    private val now = 200 * CalendarDayMs

    @Test
    fun recentProgressAndSavedSeriesAreDeduplicatedAndFiltered() {
        val library = listOf(
            saved("recent", type = "tv"),
            saved("saved"),
            saved("film", type = "movie"),
            saved("paused", listKeys = setOf("simkl:status:hold")),
            saved("restricted", genres = listOf("Horror")),
        )
        val progress = listOf(
            progress("recent"), progress("another"), progress("paused"),
            progress("restricted"), progress("hidden"), progress("old", now - 91 * CalendarDayMs),
        )
        val selection = selectCalendarTargets(library, progress, setOf("hidden"), now, kidsFilter = true)
        assertEquals(listOf("recent", "another", "saved"), selection.targets.map { it.id })
        assertTrue(selection.targets.all { it.type == "series" })
    }

    @Test
    fun budgetIsExplicitAndRecentSeriesTakePriority() {
        val selection = selectCalendarTargets(
            listOf(saved("saved")), listOf(progress("recent")), emptySet(), now,
            kidsFilter = false, limit = 1,
        )
        assertEquals(listOf(CalendarTarget("recent", "series")), selection.targets)
        assertTrue(selection.limited)
    }

    private fun saved(id: String, type: String = "series", listKeys: Set<String> = emptySet(), genres: List<String> = emptyList()) =
        LibraryItem(id, type, id, listKeys = listKeys, genres = genres, savedAtEpochMs = now)

    private fun progress(id: String, updated: Long = now) = WatchProgressEntry(
        contentType = "series",
        parentMetaId = id,
        parentMetaType = "series",
        videoId = "$id:1:1",
        title = id,
        lastPositionMs = 10L,
        durationMs = 100L,
        lastUpdatedEpochMs = updated,
    )
}
