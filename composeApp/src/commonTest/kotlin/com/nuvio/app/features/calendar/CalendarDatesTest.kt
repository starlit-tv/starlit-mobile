package com.nuvio.app.features.calendar

import com.nuvio.app.core.time.isoEpochDay
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class CalendarDatesTest {
    @Test
    fun datesRemainOnTheirCalendarDay() {
        val date = isoEpochDay("2028-02-29")
        assertEquals(date, calendarReleaseDay("2028-02-29") { error("Date-only must not use a timezone") })
        assertEquals(date, calendarReleaseDay("2028-02-29T23:59:59") { error("Local time must stay local") })
        assertEquals("2028-02-29", calendarIsoDate(date))
    }

    @Test
    fun timestampsUseDeviceDateAcrossMidnight() {
        val epoch = isoEpochDay("2026-12-05") * CalendarDayMs + 23 * 3_600_000L
        assertEquals(isoEpochDay("2026-12-06"), calendarReleaseDay("2026-12-06T01:00:00+02:00") {
            assertEquals(epoch, it)
            "2026-12-06"
        })
        assertEquals(isoEpochDay("2026-12-05"), calendarReleaseDay("2026-12-06T01:00:00+02:00") {
            assertEquals(epoch, it)
            "2026-12-05"
        })
    }

    @Test
    fun invalidOrUnknownDatesAreNotScheduled() {
        for (value in listOf(null, "", "TBA", "2026", "2026-02-29", "2026-13-01",
            "2026-12-05 TBA", "2026-12-05T25:00:00", "2026-12-05T23:60:00Z")) {
            assertNull(calendarReleaseDay(value), value)
        }
    }

    @Test
    fun gridUsesLocaleWeekStartAndCrossesYearBoundary() {
        val month = CalendarMonth(2026, 12)
        assertEquals(31, month.length)
        assertEquals(CalendarMonth(2027, 1), month.plus(1))
        assertEquals(CalendarMonth(2026, 11), month.plus(-1))
        val monday = calendarMonthGrid(month, 1)
        val sunday = calendarMonthGrid(month, 7)
        assertEquals(42, monday.size)
        assertEquals("2026-11-30", calendarIsoDate(monday.first()))
        assertEquals("2026-11-29", calendarIsoDate(sunday.first()))
        assertEquals(29, CalendarMonth(2028, 2).length)
    }
}
