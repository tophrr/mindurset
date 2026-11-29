package com.mindurset.app.domain.usecase

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.time.ZoneOffset
import java.time.ZonedDateTime

class ReminderScheduleTest {
    private val utc = ZoneOffset.UTC

    @Test
    fun `chosen time in the future today schedules for today`() {
        val now = ZonedDateTime.of(2026, 11, 29, 10, 15, 0, 0, utc)
        val expected = ZonedDateTime.of(2026, 11, 29, 19, 30, 0, 0, utc)

        val next = ReminderSchedule.nextOccurrenceMillis(
            nowMillis = now.toInstant().toEpochMilli(),
            hour = 19,
            minute = 30,
            zoneId = utc,
        )
        val delay = ReminderSchedule.initialDelayMillis(
            nowMillis = now.toInstant().toEpochMilli(),
            hour = 19,
            minute = 30,
            zoneId = utc,
        )

        assertEquals(expected.toInstant().toEpochMilli(), next)
        assertEquals((9 * 60 + 15) * 60_000L, delay)
    }

    @Test
    fun `chosen time already past today schedules for tomorrow`() {
        val now = ZonedDateTime.of(2026, 11, 29, 20, 0, 0, 0, utc)
        val expected = ZonedDateTime.of(2026, 11, 30, 19, 30, 0, 0, utc)

        val next = ReminderSchedule.nextOccurrenceMillis(
            nowMillis = now.toInstant().toEpochMilli(),
            hour = 19,
            minute = 30,
            zoneId = utc,
        )
        val delay = ReminderSchedule.initialDelayMillis(
            nowMillis = now.toInstant().toEpochMilli(),
            hour = 19,
            minute = 30,
            zoneId = utc,
        )

        assertEquals(expected.toInstant().toEpochMilli(), next)
        assertEquals((23 * 60 + 30) * 60_000L, delay)
    }

    @Test
    fun `chosen time equal to current time schedules for tomorrow`() {
        val now = ZonedDateTime.of(2026, 11, 29, 19, 30, 0, 0, utc)
        val expected = ZonedDateTime.of(2026, 11, 30, 19, 30, 0, 0, utc)

        val next = ReminderSchedule.nextOccurrenceMillis(
            nowMillis = now.toInstant().toEpochMilli(),
            hour = 19,
            minute = 30,
            zoneId = utc,
        )

        assertEquals(expected.toInstant().toEpochMilli(), next)
    }

    @Test
    fun `rejects out-of-range hour or minute`() {
        assertThrows(IllegalArgumentException::class.java) {
            ReminderSchedule.nextOccurrenceMillis(0L, hour = 24, minute = 0, zoneId = utc)
        }
        assertThrows(IllegalArgumentException::class.java) {
            ReminderSchedule.nextOccurrenceMillis(0L, hour = 19, minute = 60, zoneId = utc)
        }
    }
}
