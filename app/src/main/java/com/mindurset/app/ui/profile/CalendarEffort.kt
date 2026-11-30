package com.mindurset.app.ui.profile

import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId

/** Pure mapping of activity timestamps onto the day dots inside the mood calendar. */
object CalendarEffort {
    /** A day shows at most three dots; beyond that the count stops being readable at 34 dp. */
    const val MAX_DOTS = 3

    /**
     * Effort per day of one month, capped at [max], for the mood calendar's day dots.
     *
     * Timestamps outside [month] are ignored, so the caller can pass everything it already observes.
     */
    fun dayCounts(timestamps: List<Long>, month: YearMonth, zoneId: ZoneId, max: Int = MAX_DOTS): Map<Int, Int> =
        timestamps
            .map { Instant.ofEpochMilli(it).atZone(zoneId).toLocalDate() }
            .filter { YearMonth.from(it) == month }
            .groupingBy { it.dayOfMonth }
            .fold(0) { count, _ -> (count + 1).coerceAtMost(max) }
}
