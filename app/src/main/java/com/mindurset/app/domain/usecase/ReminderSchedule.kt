package com.mindurset.app.domain.usecase

import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * Computes the next trigger timestamp and initial delay for the daily reminder from a chosen
 * wall-clock time. Subsequent runs use a fixed 24-hour periodic interval (DST-free spacing).
 */
object ReminderSchedule {
    const val REPEAT_INTERVAL_HOURS = 24L

    fun nextOccurrenceMillis(
        nowMillis: Long,
        hour: Int,
        minute: Int = 0,
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): Long {
        require(hour in 0..23) { "hour must be between 0 and 23, was $hour" }
        require(minute in 0..59) { "minute must be between 0 and 59, was $minute" }

        val nowZoned = Instant.ofEpochMilli(nowMillis).atZone(zoneId)
        val targetTime = LocalTime.of(hour, minute)
        val todayTarget = ZonedDateTime.of(nowZoned.toLocalDate(), targetTime, zoneId)
        val next =
            if (todayTarget.isAfter(nowZoned)) {
                todayTarget
            } else {
                ZonedDateTime.of(nowZoned.toLocalDate().plusDays(1), targetTime, zoneId)
            }
        return next.toInstant().toEpochMilli()
    }

    fun initialDelayMillis(
        nowMillis: Long,
        hour: Int,
        minute: Int = 0,
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): Long = (nextOccurrenceMillis(nowMillis, hour, minute, zoneId) - nowMillis).coerceAtLeast(0L)
}
