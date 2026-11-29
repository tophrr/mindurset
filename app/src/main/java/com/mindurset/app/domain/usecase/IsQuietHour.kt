package com.mindurset.app.domain.usecase

/** Quiet hours from proposal Sec. 7.5: no notification between 22:00 and 07:00 by default. */
object IsQuietHour {
    const val START_HOUR = 22
    const val END_HOUR = 7

    fun isQuiet(hour: Int, startHour: Int = START_HOUR, endHour: Int = END_HOUR): Boolean {
        require(hour in 0..23) { "hour must be between 0 and 23, was $hour" }
        require(startHour in 0..23) { "startHour must be between 0 and 23, was $startHour" }
        require(endHour in 0..23) { "endHour must be between 0 and 23, was $endHour" }
        return when {
            startHour == endHour -> false
            startHour > endHour -> hour >= startHour || hour < endHour
            else -> hour >= startHour && hour < endHour
        }
    }

    fun canNotify(hour: Int, startHour: Int = START_HOUR, endHour: Int = END_HOUR): Boolean =
        !isQuiet(hour = hour, startHour = startHour, endHour = endHour)
}
