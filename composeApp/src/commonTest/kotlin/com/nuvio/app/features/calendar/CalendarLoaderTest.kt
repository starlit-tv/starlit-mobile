package com.nuvio.app.features.calendar

import com.nuvio.app.core.time.isoEpochDay
import com.nuvio.app.features.details.MetaDetails
import com.nuvio.app.features.details.MetaVideo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CalendarLoaderTest {
    private val today = isoEpochDay("2026-12-05")

    @Test
    fun keepsPartialDataAndFiltersRestrictedAndUnknownEpisodes() = runTest {
        val targets = listOf("good", "broken", "restricted", "other").map { CalendarTarget(it, "series") }
        val updates = mutableListOf<CalendarLoadState>()
        loadCalendarTargets(targets, kidsFilter = true, dayRange = today..today + 2, onUpdate = { updates.add(it) }) { target ->
            when (target.id) {
                "broken" -> error("metadata source failed")
                "restricted" -> metadata(target).copy(isAdult = true)
                else -> metadata(target)
            }
        }
        val result = updates.last()
        assertFalse(result.isLoading)
        assertEquals(1, result.failedCount)
        assertTrue(updates.first().isLoading)
        val days = buildCalendarDays(result.entries, today, today + 2)
        assertEquals(listOf(today, today + 2), days.map { it.epochDay })
        assertEquals(setOf("good", "other"), days.first().entries.map { it.target.id }.toSet())
        assertEquals(2, days.first().entries.size)
    }

    @Test
    fun cancellationIsNotReportedAsAnOrdinarySourceFailure() = runTest {
        assertFailsWith<CancellationException> {
            loadCalendarTargets(listOf(CalendarTarget("show", "series")), false, today..today, {}) {
                throw CancellationException("profile changed")
            }
        }
    }

    private fun metadata(target: CalendarTarget) = MetaDetails(
        id = target.id,
        type = target.type,
        name = "Same title",
        videos = listOf(
            MetaVideo("one", "First", released = "2026-12-05", season = 1, episode = 1),
            MetaVideo("duplicate", "First", released = "2026-12-05", season = 1, episode = 1),
            MetaVideo("two", "Second", released = "2026-12-07", season = 1, episode = 2),
            MetaVideo("unknown", "Unknown", released = "TBA", season = 1, episode = 3),
            MetaVideo("outside", "Later", released = "2026-12-08", season = 1, episode = 4),
            MetaVideo("special", "Special", released = "2026-12-05", season = 0, episode = 1),
        ),
    )
}
