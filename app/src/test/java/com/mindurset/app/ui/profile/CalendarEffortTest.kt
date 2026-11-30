package com.mindurset.app.ui.profile

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

class CalendarEffortTest {
    private val zone = ZoneId.of("Asia/Bangkok")
    private val month = YearMonth.of(2026, 11)

    private fun at(day: Int, hour: Int = 12) =
        LocalDate.of(2026, 11, day).atTime(hour, 0).atZone(zone).toInstant().toEpochMilli()

    @Test
    fun countsCheckInsReframesAndCompletedActionsUpToThreePerDay() {
        val counts = CalendarEffort.dayCounts(
            timestamps = listOf(at(11), at(11), at(10)) + listOf(at(11)) + listOf(at(11), at(10)),
            month = month,
            zoneId = zone,
        )

        assertEquals(3, counts[11])
        assertEquals(2, counts[10])
        assertEquals(setOf(10, 11), counts.keys)
    }

    @Test
    fun ignoresEventsOutsideTheMonthButKeepsTheLastEveningInIt() {
        val december = LocalDate.of(2026, 12, 2).atTime(12, 0).atZone(zone).toInstant().toEpochMilli()
        val counts = CalendarEffort.dayCounts(
            timestamps = listOf(at(30, hour = 23), december),
            month = month,
            zoneId = zone,
        )

        // 30 November 23:00 belongs to the month; 2 December does not.
        assertEquals(mapOf(30 to 1), counts)
    }
}
