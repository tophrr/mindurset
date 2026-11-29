package com.mindurset.app.domain.usecase

import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class IsQuietHourTest {
    @Test
    fun `quiet hours run from ten in the evening to seven in the morning`() {
        assertFalse(IsQuietHour.isQuiet(21))
        assertTrue(IsQuietHour.isQuiet(22))
        assertTrue(IsQuietHour.isQuiet(23))
        assertTrue(IsQuietHour.isQuiet(0))
        assertTrue(IsQuietHour.isQuiet(6))
        assertFalse(IsQuietHour.isQuiet(7))
        assertFalse(IsQuietHour.isQuiet(12))
    }

    @Test
    fun `canNotify is the inverse of quiet`() {
        assertTrue(IsQuietHour.canNotify(8))
        assertFalse(IsQuietHour.canNotify(23))
    }

    @Test
    fun `rejects an hour that does not exist`() {
        assertThrows(IllegalArgumentException::class.java) { IsQuietHour.isQuiet(24) }
        assertThrows(IllegalArgumentException::class.java) { IsQuietHour.isQuiet(-1) }
        assertThrows(IllegalArgumentException::class.java) { IsQuietHour.isQuiet(12, startHour = 24, endHour = 7) }
        assertThrows(IllegalArgumentException::class.java) { IsQuietHour.isQuiet(12, startHour = 22, endHour = -1) }
    }

    @Test
    fun `supports editable overnight and daytime quiet windows`() {
        // Overnight 21:00 -> 08:00
        assertFalse(IsQuietHour.isQuiet(20, startHour = 21, endHour = 8))
        assertTrue(IsQuietHour.isQuiet(21, startHour = 21, endHour = 8))
        assertTrue(IsQuietHour.isQuiet(7, startHour = 21, endHour = 8))
        assertFalse(IsQuietHour.isQuiet(8, startHour = 21, endHour = 8))

        // Same-day 13:00 -> 15:00
        assertFalse(IsQuietHour.isQuiet(12, startHour = 13, endHour = 15))
        assertTrue(IsQuietHour.isQuiet(13, startHour = 13, endHour = 15))
        assertTrue(IsQuietHour.isQuiet(14, startHour = 13, endHour = 15))
        assertFalse(IsQuietHour.isQuiet(15, startHour = 13, endHour = 15))

        // Equal start and end disables quiet window
        assertFalse(IsQuietHour.isQuiet(22, startHour = 22, endHour = 22))
    }
}
