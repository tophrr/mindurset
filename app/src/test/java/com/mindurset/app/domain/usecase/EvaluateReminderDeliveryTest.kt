package com.mindurset.app.domain.usecase

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneOffset
import java.time.ZonedDateTime

class EvaluateReminderDeliveryTest {
    private val utc = ZoneOffset.UTC

    @Test
    fun `reminder inside default quiet hours is skipped via IsQuietHour`() {
        val at2200 = ZonedDateTime.of(2026, 11, 29, 22, 0, 0, 0, utc)
        val at0659 = ZonedDateTime.of(2026, 11, 30, 6, 59, 0, 0, utc)

        assertTrue(IsQuietHour.isQuiet(at2200.hour))
        assertTrue(IsQuietHour.isQuiet(at0659.hour))

        assertEquals(
            ReminderDeliveryDecision.Skip(ReminderSkipReason.QUIET_HOURS),
            EvaluateReminderDelivery.evaluate(
                reminderEnabled = true,
                quietStartHour = IsQuietHour.START_HOUR,
                quietEndHour = IsQuietHour.END_HOUR,
                lastSentEpochDay = null,
                nowMillis = at2200.toInstant().toEpochMilli(),
                zoneId = utc,
            ),
        )
        assertEquals(
            ReminderDeliveryDecision.Skip(ReminderSkipReason.QUIET_HOURS),
            EvaluateReminderDelivery.evaluate(
                reminderEnabled = true,
                quietStartHour = IsQuietHour.START_HOUR,
                quietEndHour = IsQuietHour.END_HOUR,
                lastSentEpochDay = null,
                nowMillis = at0659.toInstant().toEpochMilli(),
                zoneId = utc,
            ),
        )
    }

    @Test
    fun `reminder just outside quiet hours is delivered via IsQuietHour`() {
        val at2159 = ZonedDateTime.of(2026, 11, 29, 21, 59, 0, 0, utc)
        val at0700 = ZonedDateTime.of(2026, 11, 30, 7, 0, 0, 0, utc)

        assertTrue(IsQuietHour.canNotify(at2159.hour))
        assertTrue(IsQuietHour.canNotify(at0700.hour))

        assertEquals(
            ReminderDeliveryDecision.Deliver(at2159.toLocalDate().toEpochDay()),
            EvaluateReminderDelivery.evaluate(
                reminderEnabled = true,
                quietStartHour = IsQuietHour.START_HOUR,
                quietEndHour = IsQuietHour.END_HOUR,
                lastSentEpochDay = null,
                nowMillis = at2159.toInstant().toEpochMilli(),
                zoneId = utc,
            ),
        )
        assertEquals(
            ReminderDeliveryDecision.Deliver(at0700.toLocalDate().toEpochDay()),
            EvaluateReminderDelivery.evaluate(
                reminderEnabled = true,
                quietStartHour = IsQuietHour.START_HOUR,
                quietEndHour = IsQuietHour.END_HOUR,
                lastSentEpochDay = null,
                nowMillis = at0700.toInstant().toEpochMilli(),
                zoneId = utc,
            ),
        )
    }

    @Test
    fun `custom quiet hours window is enforced through IsQuietHour`() {
        val at1400 = ZonedDateTime.of(2026, 11, 29, 14, 0, 0, 0, utc)
        val at1500 = ZonedDateTime.of(2026, 11, 29, 15, 0, 0, 0, utc)

        assertTrue(IsQuietHour.isQuiet(at1400.hour, startHour = 13, endHour = 15))
        assertFalse(IsQuietHour.isQuiet(at1500.hour, startHour = 13, endHour = 15))

        assertEquals(
            ReminderDeliveryDecision.Skip(ReminderSkipReason.QUIET_HOURS),
            EvaluateReminderDelivery.evaluate(
                reminderEnabled = true,
                quietStartHour = 13,
                quietEndHour = 15,
                lastSentEpochDay = null,
                nowMillis = at1400.toInstant().toEpochMilli(),
                zoneId = utc,
            ),
        )
        assertEquals(
            ReminderDeliveryDecision.Deliver(at1500.toLocalDate().toEpochDay()),
            EvaluateReminderDelivery.evaluate(
                reminderEnabled = true,
                quietStartHour = 13,
                quietEndHour = 15,
                lastSentEpochDay = null,
                nowMillis = at1500.toInstant().toEpochMilli(),
                zoneId = utc,
            ),
        )
    }

    @Test
    fun `disabled reminder and second reminder on the same day are skipped`() {
        val at1900 = ZonedDateTime.of(2026, 11, 29, 19, 0, 0, 0, utc)
        val todayEpochDay = at1900.toLocalDate().toEpochDay()

        assertEquals(
            ReminderDeliveryDecision.Skip(ReminderSkipReason.DISABLED),
            EvaluateReminderDelivery.evaluate(
                reminderEnabled = false,
                quietStartHour = IsQuietHour.START_HOUR,
                quietEndHour = IsQuietHour.END_HOUR,
                lastSentEpochDay = null,
                nowMillis = at1900.toInstant().toEpochMilli(),
                zoneId = utc,
            ),
        )
        assertEquals(
            ReminderDeliveryDecision.Skip(ReminderSkipReason.ALREADY_SENT_TODAY),
            EvaluateReminderDelivery.evaluate(
                reminderEnabled = true,
                quietStartHour = IsQuietHour.START_HOUR,
                quietEndHour = IsQuietHour.END_HOUR,
                lastSentEpochDay = todayEpochDay,
                nowMillis = at1900.toInstant().toEpochMilli(),
                zoneId = utc,
            ),
        )
        assertEquals(
            ReminderDeliveryDecision.Deliver(todayEpochDay),
            EvaluateReminderDelivery.evaluate(
                reminderEnabled = true,
                quietStartHour = IsQuietHour.START_HOUR,
                quietEndHour = IsQuietHour.END_HOUR,
                lastSentEpochDay = todayEpochDay - 1L,
                nowMillis = at1900.toInstant().toEpochMilli(),
                zoneId = utc,
            ),
        )
    }
}
