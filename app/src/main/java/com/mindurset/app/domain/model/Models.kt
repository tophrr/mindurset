package com.mindurset.app.domain.model

data class CheckIn(
    val id: String,
    val userId: String,
    val emotion: Emotion,
    val intensity: Int,
    val note: String?,
    val createdAt: Long,
)

data class JournalEntry(
    val id: String,
    val userId: String,
    val challenge: String,
    val reframe: String,
    val gratitude: String,
    val createdAt: Long,
    val updatedAt: Long,
)

data class UserAccount(
    val id: String,
    val email: String,
    val createdAt: Long,
    val isAnonymous: Boolean = false,
    val emailVerified: Boolean = false,
    val isLocalFallback: Boolean = false,
    /** Name from the identity provider (a Google account carries one); null for anonymous or email-only. */
    val displayName: String? = null,
)

data class UserProfile(
    val userId: String,
    val displayName: String,
    val joinedAt: Long,
    val reminderHour: Int,
    val reminderEnabled: Boolean,
    val language: String,
)

data class SessionInfo(
    val userId: String,
    val email: String,
    val isAnonymous: Boolean = false,
    val emailVerified: Boolean = false,
    val isLocalFallback: Boolean = false,
    /** Name from the identity provider (a Google account carries one); null for anonymous or email-only. */
    val displayName: String? = null,
)
