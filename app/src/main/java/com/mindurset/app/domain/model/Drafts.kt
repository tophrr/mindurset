package com.mindurset.app.domain.model

/**
 * Uncommitted check-in form state, as the UI and the repository boundary see it.
 * Serialisation details stay in the data layer.
 */
data class CheckInDraft(
    val emotion: Emotion? = null,
    val intensity: Int = DEFAULT_INTENSITY,
    val note: String = "",
    val updatedAtMillis: Long = 0L,
) {
    companion object {
        const val MIN_INTENSITY = 1
        const val MAX_INTENSITY = 10
        const val DEFAULT_INTENSITY = 5
        const val MAX_AGE_MILLIS = 7L * 24 * 60 * 60 * 1000
    }
}

/**
 * Uncommitted reflection form state. An edit is keyed by [entryId] so it never leaks into a new
 * entry.
 */
data class JournalDraft(
    val entryId: String? = null,
    val challenge: String = "",
    val reframe: String = "",
    val gratitude: String = "",
    val updatedAtMillis: Long = 0L,
) {
    companion object {
        const val MAX_AGE_MILLIS = 7L * 24 * 60 * 60 * 1000
    }
}
