package com.mindurset.app.data.prefs

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.mindurset.app.domain.model.MemoryPolicy
import com.mindurset.app.domain.model.SessionInfo
import com.mindurset.app.domain.recommend.RecommendationChecks
import com.mindurset.app.domain.repository.PreferencesStore
import com.mindurset.app.domain.repository.SessionStore
import com.mindurset.app.domain.usecase.IsQuietHour
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "mindurset_prefs")

/**
 * Session and preference storage. The session is a local pointer to the signed-in
 * account row; no password or long-lived token is kept here.
 */
class DataStorePreferences internal constructor(private val store: DataStore<Preferences>) :
    SessionStore,
    PreferencesStore {
    constructor(context: Context) : this(context.applicationContext.dataStore)

    private object Keys {
        val sessionUserId = stringPreferencesKey("session_user_id")
        val sessionEmail = stringPreferencesKey("session_email")
        val sessionIsAnonymous = booleanPreferencesKey("session_is_anonymous")
        val sessionEmailVerified = booleanPreferencesKey("session_email_verified")
        val sessionIsLocalFallback = booleanPreferencesKey("session_is_local_fallback")
        val sessionDisplayName = stringPreferencesKey("session_display_name")
        val reminderEnabled = booleanPreferencesKey("reminder_enabled")
        val reminderHour = intPreferencesKey("reminder_hour")
        val reminderMinute = intPreferencesKey("reminder_minute")
        val quietStartHour = intPreferencesKey("quiet_start_hour")
        val quietEndHour = intPreferencesKey("quiet_end_hour")
        val lastReminderEpochDay = longPreferencesKey("last_reminder_epoch_day")
        val language = stringPreferencesKey("language")
        val theme = stringPreferencesKey("theme")
        val memoryEnabled = booleanPreferencesKey("memory_enabled")
        val onboardingCompleted = booleanPreferencesKey("onboarding_completed")
        val offlineFallbackNoticeShown = booleanPreferencesKey("offline_fallback_notice_shown")
        val explicitSignOut = booleanPreferencesKey("explicit_sign_out")
        val recommendChecksDay = longPreferencesKey("recommend_checks_day")
        val recommendChecksIds = stringPreferencesKey("recommend_checks_ids")

        fun memoryNote(userId: String) = stringPreferencesKey("memory_note_$userId")
    }

    override val session: Flow<SessionInfo?> =
        store.data.map { prefs ->
            val userId = prefs[Keys.sessionUserId]
            val email = prefs[Keys.sessionEmail]
            if (userId.isNullOrBlank()) {
                null
            } else {
                SessionInfo(
                    userId = userId,
                    email = email.orEmpty(),
                    isAnonymous = prefs[Keys.sessionIsAnonymous] ?: false,
                    emailVerified = prefs[Keys.sessionEmailVerified] ?: false,
                    isLocalFallback = prefs[Keys.sessionIsLocalFallback] ?: false,
                    displayName = prefs[Keys.sessionDisplayName]?.takeIf { it.isNotBlank() },
                )
            }
        }

    override suspend fun current(): SessionInfo? = session.first()

    override suspend fun signIn(session: SessionInfo) {
        store.edit { prefs ->
            prefs[Keys.sessionUserId] = session.userId
            prefs[Keys.sessionEmail] = session.email
            prefs[Keys.sessionIsAnonymous] = session.isAnonymous
            prefs[Keys.sessionEmailVerified] = session.emailVerified
            prefs[Keys.sessionIsLocalFallback] = session.isLocalFallback
            val displayName = session.displayName
            if (displayName.isNullOrBlank()) {
                prefs.remove(Keys.sessionDisplayName)
            } else {
                prefs[Keys.sessionDisplayName] = displayName
            }
            prefs[Keys.explicitSignOut] = false
        }
    }

    override suspend fun signOut() {
        store.edit { prefs ->
            prefs.remove(Keys.sessionUserId)
            prefs.remove(Keys.sessionEmail)
            prefs.remove(Keys.sessionIsAnonymous)
            prefs.remove(Keys.sessionEmailVerified)
            prefs.remove(Keys.sessionIsLocalFallback)
            prefs.remove(Keys.sessionDisplayName)
        }
    }

    override val reminderEnabled: Flow<Boolean> = store.data.map { it[Keys.reminderEnabled] ?: false }

    override val reminderHour: Flow<Int> = store.data.map { it[Keys.reminderHour] ?: 19 }

    override val reminderMinute: Flow<Int> = store.data.map { it[Keys.reminderMinute] ?: 0 }

    override val quietStartHour: Flow<Int> = store.data.map { it[Keys.quietStartHour] ?: IsQuietHour.START_HOUR }

    override val quietEndHour: Flow<Int> = store.data.map { it[Keys.quietEndHour] ?: IsQuietHour.END_HOUR }

    override val lastReminderEpochDay: Flow<Long?> = store.data.map { it[Keys.lastReminderEpochDay] }

    override val language: Flow<String> = store.data.map { AppLocale.normalizeStoredLanguage(it[Keys.language]) }

    override val theme: Flow<String> = store.data.map { it[Keys.theme] ?: "system" }

    override val memoryEnabled: Flow<Boolean> = store.data.map { it[Keys.memoryEnabled] ?: true }

    override val onboardingCompleted: Flow<Boolean> = store.data.map { it[Keys.onboardingCompleted] ?: false }

    override val offlineFallbackNoticeShown: Flow<Boolean> =
        store.data.map { it[Keys.offlineFallbackNoticeShown] ?: false }

    override val explicitSignOut: Flow<Boolean> =
        store.data.map { it[Keys.explicitSignOut] ?: false }

    override fun memoryNote(userId: String): Flow<String> = store.data.map { it[Keys.memoryNote(userId)].orEmpty() }

    override fun recommendationChecks(): Flow<RecommendationChecks> = store.data.map { prefs ->
        RecommendationChecks(
            epochDay = prefs[Keys.recommendChecksDay],
            checkedIds = prefs[Keys.recommendChecksIds].toRecommendationIds(),
        )
    }

    /**
     * Read-modify-write inside one [DataStore.edit] so two quick taps cannot lose each other's
     * tick. The day check that discards yesterday's ticks lives in [RecommendationChecks.toggled].
     */
    override suspend fun toggleRecommendationCheck(epochDay: Long, id: String) {
        store.edit { prefs ->
            val current =
                RecommendationChecks(
                    epochDay = prefs[Keys.recommendChecksDay],
                    checkedIds = prefs[Keys.recommendChecksIds].toRecommendationIds(),
                )
            val next = current.toggled(epochDay, id)
            val day = next.epochDay
            if (day == null || next.checkedIds.isEmpty()) {
                prefs.remove(Keys.recommendChecksDay)
                prefs.remove(Keys.recommendChecksIds)
            } else {
                prefs[Keys.recommendChecksDay] = day
                prefs[Keys.recommendChecksIds] = next.checkedIds.sorted().joinToString(SEPARATOR)
            }
        }
    }

    override suspend fun setReminderEnabled(enabled: Boolean) {
        store.edit { it[Keys.reminderEnabled] = enabled }
    }

    override suspend fun setReminderHour(hour: Int) {
        store.edit { it[Keys.reminderHour] = hour.coerceIn(0, 23) }
    }

    override suspend fun setReminderMinute(minute: Int) {
        store.edit { it[Keys.reminderMinute] = minute.coerceIn(0, 59) }
    }

    override suspend fun setQuietStartHour(hour: Int) {
        store.edit { it[Keys.quietStartHour] = hour.coerceIn(0, 23) }
    }

    override suspend fun setQuietEndHour(hour: Int) {
        store.edit { it[Keys.quietEndHour] = hour.coerceIn(0, 23) }
    }

    override suspend fun setLastReminderEpochDay(epochDay: Long) {
        store.edit { it[Keys.lastReminderEpochDay] = epochDay }
    }

    override suspend fun setLanguage(language: String) {
        store.edit { it[Keys.language] = AppLocale.normalizeStoredLanguage(language) }
    }

    override suspend fun setTheme(theme: String) {
        store.edit { it[Keys.theme] = theme }
    }

    override suspend fun setMemoryEnabled(enabled: Boolean) {
        store.edit { it[Keys.memoryEnabled] = enabled }
    }

    override suspend fun setOnboardingCompleted(completed: Boolean) {
        store.edit { it[Keys.onboardingCompleted] = completed }
    }

    override suspend fun setOfflineFallbackNoticeShown(shown: Boolean) {
        store.edit { it[Keys.offlineFallbackNoticeShown] = shown }
    }

    override suspend fun setExplicitSignOut(signedOut: Boolean) {
        store.edit { it[Keys.explicitSignOut] = signedOut }
    }

    override suspend fun setMemoryNote(userId: String, note: String) {
        val clean = note.trim().take(MemoryPolicy.MAX_USER_NOTE_LENGTH)
        store.edit { prefs ->
            val key = Keys.memoryNote(userId)
            if (clean.isEmpty()) prefs.remove(key) else prefs[key] = clean
        }
    }

    override suspend fun clearAll() {
        store.edit { it.clear() }
    }
}

/** Comma is safe here: recommendation ids are lowercase words without punctuation. */
private const val SEPARATOR = ","

private fun String?.toRecommendationIds(): Set<String> = this
    ?.split(SEPARATOR)
    ?.map { it.trim() }
    ?.filter { it.isNotEmpty() }
    ?.toSet()
    .orEmpty()
