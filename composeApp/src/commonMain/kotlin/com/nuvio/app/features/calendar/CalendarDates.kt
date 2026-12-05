package com.nuvio.app.features.calendar

import com.nuvio.app.core.time.EpisodeReleaseDatePlatform
import com.nuvio.app.core.time.isoEpochDay
import com.nuvio.app.core.time.parseIsoCalendarDate
import com.nuvio.app.core.time.parseZonedIsoDateTimeToEpochMs

internal const val CalendarPastDays = 7L
internal const val CalendarFutureDays = 120L
internal const val CalendarDayMs = 86_400_000L

private val LocalTimestamp = Regex(
    """^(\d{4}-\d{2}-\d{2})T(\d{2}):(\d{2}):(\d{2})(?:\.\d{1,9})?$""",
)

/** Only explicit valid dates count: an embedded date in "TBA" is not a schedule. */
internal fun calendarReleaseDay(
    raw: String?,
    localDateAtEpochMs: (Long) -> String? = EpisodeReleaseDatePlatform::localIsoDateAtEpochMs,
): Long? {
    val value = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    parseIsoCalendarDate(value)?.let { return isoEpochDay(it) }
    parseZonedIsoDateTimeToEpochMs(value)?.let { epoch ->
        return parseIsoCalendarDate(localDateAtEpochMs(epoch))?.let(::isoEpochDay)
    }
    val local = LocalTimestamp.matchEntire(value) ?: return null
    if (local.groupValues[2].toInt() !in 0..23 ||
        local.groupValues[3].toInt() !in 0..59 ||
        local.groupValues[4].toInt() !in 0..59
    ) return null
    return parseIsoCalendarDate(local.groupValues[1])?.let(::isoEpochDay)
}

// Gregorian inverse of isoEpochDay, adapted from NuvioMobile PR #2889 (GPL-3.0).
internal fun calendarIsoDate(epochDay: Long): String {
    val shifted = epochDay + 719_468L
    val era = (if (shifted >= 0L) shifted else shifted - 146_096L) / 146_097L
    val dayOfEra = shifted - era * 146_097L
    val yearOfEra = (dayOfEra - dayOfEra / 1_460L + dayOfEra / 36_524L - dayOfEra / 146_096L) / 365L
    val dayOfYear = dayOfEra - (365L * yearOfEra + yearOfEra / 4L - yearOfEra / 100L)
    val monthIndex = (5L * dayOfYear + 2L) / 153L
    val day = dayOfYear - (153L * monthIndex + 2L) / 5L + 1L
    val month = if (monthIndex < 10L) monthIndex + 3L else monthIndex - 9L
    val year = yearOfEra + era * 400L + if (month <= 2L) 1L else 0L
    return "${year.toString().padStart(4, '0')}-${month.toString().padStart(2, '0')}-${day.toString().padStart(2, '0')}"
}

internal data class CalendarMonth(val year: Int, val month: Int) {
    val index: Int get() = year * 12 + month - 1
    val firstDay: Long get() = isoEpochDay("${year.toString().padStart(4, '0')}-${month.toString().padStart(2, '0')}-01")
    val length: Int get() = (plus(1).firstDay - firstDay).toInt()

    fun plus(months: Int): CalendarMonth = fromIndex(index + months)

    companion object {
        fun fromIndex(index: Int): CalendarMonth = CalendarMonth(index.floorDiv(12), index.mod(12) + 1)

        fun of(epochDay: Long): CalendarMonth {
            val date = calendarIsoDate(epochDay)
            return CalendarMonth(date.substring(0, 4).toInt(), date.substring(5, 7).toInt())
        }
    }
}

internal fun calendarMonthGrid(month: CalendarMonth, firstDayOfWeek: Int): List<Long> {
    require(firstDayOfWeek in 1..7)
    val weekday = (month.firstDay + 3).mod(7L).toInt() + 1
    val start = month.firstDay - (weekday - firstDayOfWeek + 7) % 7
    return List(42) { start + it }
}
