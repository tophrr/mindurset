package com.mindurset.app.domain.repository

import com.mindurset.app.domain.auth.AuthErrorCode
import com.mindurset.app.domain.auth.AuthResult
import com.mindurset.app.domain.backup.BackupCounts
import com.mindurset.app.domain.backup.BackupErrorCode
import com.mindurset.app.domain.backup.BackupPreview
import com.mindurset.app.domain.backup.BackupResult
import com.mindurset.app.domain.backup.BackupUploadReceipt
import com.mindurset.app.domain.model.CheckIn
import com.mindurset.app.domain.model.ConsentRecord
import com.mindurset.app.domain.model.JournalEntry
import com.mindurset.app.domain.model.MicroAction
import com.mindurset.app.domain.model.OnboardingBaseline
import com.mindurset.app.domain.model.ReframeSession
import com.mindurset.app.domain.model.SafetyEvent
import com.mindurset.app.domain.model.SessionInfo
import com.mindurset.app.domain.model.SessionMessage
import com.mindurset.app.domain.model.SessionSummary
import com.mindurset.app.domain.model.TrustedContact
import com.mindurset.app.domain.model.UserAccount
import com.mindurset.app.domain.model.UserProfile
import com.mindurset.app.domain.recommend.RecommendationChecks
import com.mindurset.app.domain.usecase.ExportSnapshot
import com.mindurset.app.domain.usecase.IsQuietHour
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

interface AuthRepository {
    suspend fun findAccount(email: String): UserAccount?

    /** @throws IllegalArgumentException when the email is already registered. */
    suspend fun register(email: String, password: String): UserAccount

    /** Returns null when the credentials do not match any account. */
    suspend fun signIn(email: String, password: String): UserAccount?

    suspend fun deleteAccount(userId: String)

    /** Signs in anonymously via Firebase, falling back to a local account when offline/unavailable. */
    suspend fun signInAnonymously(): AuthResult<UserAccount> = AuthResult.Failure(AuthErrorCode.FIREBASE_UNAVAILABLE)

    /** Returns the currently signed-in Firebase identity if available, or null. */
    suspend fun currentIdentity(): UserAccount? = null

    /** Reloads the remote identity (e.g. to observe email verification status changes). */
    suspend fun reloadIdentity(): AuthResult<UserAccount?> = AuthResult.Success(null)

    suspend fun signInWithEmail(email: String, password: String): AuthResult<UserAccount> {
        val account = signIn(email, password)
        return if (account != null) {
            AuthResult.Success(account)
        } else {
            AuthResult.Failure(AuthErrorCode.INVALID_CREDENTIALS)
        }
    }

    suspend fun registerWithEmail(email: String, password: String): AuthResult<UserAccount> = try {
        AuthResult.Success(register(email, password))
    } catch (_: IllegalArgumentException) {
        AuthResult.Failure(AuthErrorCode.EMAIL_ALREADY_IN_USE)
    }

    /** Upgrades the current anonymous user to email/password without changing uid. */
    suspend fun upgradeWithEmail(email: String, password: String): AuthResult<UserAccount> =
        AuthResult.Failure(AuthErrorCode.FIREBASE_UNAVAILABLE)

    /** Upgrades the current anonymous user to Google Sign-In without changing uid. */
    suspend fun upgradeWithGoogle(idToken: String): AuthResult<UserAccount> =
        AuthResult.Failure(AuthErrorCode.FIREBASE_UNAVAILABLE)

    suspend fun signInWithGoogle(idToken: String): AuthResult<UserAccount> =
        AuthResult.Failure(AuthErrorCode.FIREBASE_UNAVAILABLE)

    suspend fun sendEmailVerification(): AuthResult<Unit> = AuthResult.Failure(AuthErrorCode.FIREBASE_UNAVAILABLE)

    suspend fun sendPasswordReset(email: String): AuthResult<Unit> =
        AuthResult.Failure(AuthErrorCode.FIREBASE_UNAVAILABLE)

    suspend fun signOutRemote() = Unit
}

interface SessionStore {
    val session: Flow<SessionInfo?>

    suspend fun current(): SessionInfo?

    suspend fun signIn(session: SessionInfo)

    suspend fun signOut()
}

interface JournalRepository {
    fun observeAll(userId: String): Flow<List<JournalEntry>>

    fun observeById(id: String): Flow<JournalEntry?>

    fun count(userId: String): Flow<Int>

    suspend fun upsert(entry: JournalEntry)

    suspend fun delete(id: String)
}

interface CheckInRepository {
    fun observeAll(userId: String): Flow<List<CheckIn>>

    fun observeRecent(userId: String, sinceEpochMillis: Long): Flow<List<CheckIn>>

    fun count(userId: String): Flow<Int>

    suspend fun insert(checkIn: CheckIn)
}

interface ProfileRepository {
    fun observe(userId: String): Flow<UserProfile?>

    suspend fun upsert(profile: UserProfile)

    suspend fun ensureProfile(userId: String, email: String)
}

interface PreferencesStore {
    val reminderEnabled: Flow<Boolean>
    val reminderHour: Flow<Int>
    val reminderMinute: Flow<Int> get() = flowOf(0)
    val quietStartHour: Flow<Int> get() = flowOf(IsQuietHour.START_HOUR)
    val quietEndHour: Flow<Int> get() = flowOf(IsQuietHour.END_HOUR)
    val lastReminderEpochDay: Flow<Long?> get() = flowOf(null)
    val language: Flow<String>
    val theme: Flow<String>
    val memoryEnabled: Flow<Boolean>
    val onboardingCompleted: Flow<Boolean>
    val offlineFallbackNoticeShown: Flow<Boolean> get() = flowOf(false)
    val explicitSignOut: Flow<Boolean> get() = flowOf(false)

    fun memoryNote(userId: String): Flow<String>

    /** Today's ticks on the dashboard checklist, keyed by the local day they were made on. */
    fun recommendationChecks(): Flow<RecommendationChecks> = flowOf(RecommendationChecks.EMPTY)

    suspend fun toggleRecommendationCheck(epochDay: Long, id: String) = Unit

    suspend fun setReminderEnabled(enabled: Boolean)

    suspend fun setReminderHour(hour: Int)

    suspend fun setReminderMinute(minute: Int) = Unit

    suspend fun setQuietStartHour(hour: Int) = Unit

    suspend fun setQuietEndHour(hour: Int) = Unit

    suspend fun setLastReminderEpochDay(epochDay: Long) = Unit

    suspend fun setLanguage(language: String)

    suspend fun setTheme(theme: String)

    suspend fun setMemoryEnabled(enabled: Boolean)

    suspend fun setOnboardingCompleted(completed: Boolean)

    suspend fun setOfflineFallbackNoticeShown(shown: Boolean) = Unit

    suspend fun setExplicitSignOut(signedOut: Boolean) = Unit

    suspend fun setMemoryNote(userId: String, note: String)

    suspend fun clearAll() = Unit
}

interface OnboardingBaselineRepository {
    suspend fun findForUser(userId: String): OnboardingBaseline?

    fun observeForUser(userId: String): Flow<OnboardingBaseline?>

    suspend fun save(baseline: OnboardingBaseline)
}

/** A reframe or companion session and its messages. */
interface SessionRepository {
    suspend fun start(userId: String, checkInId: String?, now: Long): ReframeSession

    suspend fun startCompanion(userId: String, now: Long): ReframeSession =
        start(userId = userId, checkInId = null, now = now)

    suspend fun findActive(userId: String): ReframeSession?

    suspend fun findActiveCompanion(userId: String): ReframeSession? = null

    suspend fun findById(id: String): ReframeSession?

    suspend fun latestCompleted(userId: String): ReframeSession? = null

    suspend fun all(userId: String): List<ReframeSession> = emptyList()

    suspend fun save(session: ReframeSession)

    suspend fun appendMessage(message: SessionMessage)

    suspend fun messages(sessionId: String): List<SessionMessage>
}

interface MicroActionRepository {
    fun observeOpen(userId: String): Flow<List<MicroAction>>

    /** Everything for one user, done items included, so a screen can show today, done and tomorrow. */
    fun observeAll(userId: String): Flow<List<MicroAction>>

    suspend fun add(action: MicroAction)

    suspend fun markDone(id: String, at: Long)

    suspend fun snooze(id: String, until: Long)
}

/** Safety events never carry the text that triggered them. */
interface SafetyRepository {
    suspend fun record(event: SafetyEvent)

    suspend fun countSince(userId: String, since: Long): Int

    suspend fun all(userId: String): List<SafetyEvent> = emptyList()
}

interface ConsentRepository {
    fun observeAll(userId: String): Flow<List<ConsentRecord>>

    suspend fun find(userId: String, kind: String): ConsentRecord?

    suspend fun grant(record: ConsentRecord)

    suspend fun revoke(id: String, at: Long)
}

/**
 * The person the crisis card offers to reach (S-91). The number belongs to someone else, so it stays
 * out of the data export; see ADR 0006.
 */
interface TrustedContactRepository {
    fun observe(userId: String): Flow<List<TrustedContact>>

    suspend fun upsert(contact: TrustedContact)

    suspend fun delete(id: String)
}

/**
 * Layer 2 of contextual memory (proposal Sec. 9.3): up to three user-visible session summaries
 * kept locally, automatically trimmed and purged on retention expiry.
 */
interface SessionSummaryRepository {
    fun observe(userId: String): Flow<List<SessionSummary>>

    suspend fun latest(userId: String, now: Long): List<SessionSummary>

    suspend fun saveAndTrim(summary: SessionSummary, now: Long)

    suspend fun updateText(id: String, summary: String)

    suspend fun delete(id: String)

    suspend fun deleteAll(userId: String)

    suspend fun purgeExpired(now: Long)
}

/** Assembles the compact three-layer memory string for generation prompts, or null when off. */
interface MemoryContextProvider {
    suspend fun contextFor(userId: String): String?
}

/** Schedules or cancels the daily check-in reminder in the background. */
interface ReminderScheduler {
    fun scheduleDaily(hour: Int, minute: Int)

    fun cancel()
}

/** Schedules background session summarisation when a reframe or companion session closes. */
interface SessionSummaryScheduler {
    fun enqueue(userId: String, sessionId: String, transcript: List<String>)

    fun cancelPending() = Unit
}

data class WipeResult(val completed: Boolean, val tableCount: Int)

/** Wipes every local table and preference store on consent withdrawal. */
interface LocalDataWiper {
    suspend fun wipeAll(): WipeResult
}

/** Inserts restored rows only when their id is absent; never overwrites or deletes existing rows. */
interface BackupLocalStore {
    suspend fun insertMissing(userId: String, snapshot: ExportSnapshot, includeJournal: Boolean)
}

/** Client-side encrypted backup and restore over Firestore (`users/{uid}/backups/latest`). */
interface EncryptedBackupRepository {
    suspend fun createAndUploadBackup(
        passphrase: String,
        includeJournal: Boolean = false,
    ): BackupResult<BackupUploadReceipt> = BackupResult.Failure(BackupErrorCode.FIREBASE_UNAVAILABLE)

    suspend fun fetchAndDecryptPreview(passphrase: String): BackupResult<BackupPreview> =
        BackupResult.Failure(BackupErrorCode.FIREBASE_UNAVAILABLE)

    suspend fun applyRestore(preview: BackupPreview): BackupResult<BackupCounts> =
        BackupResult.Failure(BackupErrorCode.FIREBASE_UNAVAILABLE)
}
