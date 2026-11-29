package com.mindurset.app.domain.usecase

import java.time.Instant
import java.time.ZoneId

enum class ReminderSkipReason {
    DISABLED,
    QUIET_HOURS,
    ALREADY_SENT_TODAY,
}

sealed interface ReminderDeliveryDecision {
    data class Deliver(val epochDay: Long) : ReminderDeliveryDecision

    data class Skip(val reason: ReminderSkipReason) : ReminderDeliveryDecision
}

/**
 * Decides whether a scheduled daily reminder may post a notification right now.
 * Quiet hours are enforced exclusively through [IsQuietHour], skipped rather than delayed,
 * and at most one notification is allowed per local calendar day.
 */
object EvaluateReminderDelivery {
    fun evaluate(
        reminderEnabled: Boolean,
        quietStartHour: Int,
        quietEndHour: Int,
        lastSentEpochDay: Long?,
        nowMillis: Long,
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): ReminderDeliveryDecision {
        if (!reminderEnabled) {
            return ReminderDeliveryDecision.Skip(ReminderSkipReason.DISABLED)
        }
        val nowZoned = Instant.ofEpochMilli(nowMillis).atZone(zoneId)
        if (IsQuietHour.isQuiet(hour = nowZoned.hour, startHour = quietStartHour, endHour = quietEndHour)) {
            return ReminderDeliveryDecision.Skip(ReminderSkipReason.QUIET_HOURS)
        }
        val todayEpochDay = nowZoned.toLocalDate().toEpochDay()
        if (lastSentEpochDay != null && lastSentEpochDay == todayEpochDay) {
            return ReminderDeliveryDecision.Skip(ReminderSkipReason.ALREADY_SENT_TODAY)
        }
        return ReminderDeliveryDecision.Deliver(epochDay = todayEpochDay)
    }
}
