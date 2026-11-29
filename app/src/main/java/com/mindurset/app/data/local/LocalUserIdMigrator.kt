package com.mindurset.app.data.local

import androidx.room.withTransaction
import com.mindurset.app.domain.repository.PreferencesStore
import kotlinx.coroutines.flow.first

/**
 * Re-keys local rows only when an offline local-fallback account is upgraded to a brand-new
 * remote uid (because no Firebase anonymous user existed at first run). Never called on account
 * collisions.
 */
class LocalUserIdMigrator(private val database: MindUrSetDatabase, private val preferencesStore: PreferencesStore) {
    suspend fun migrate(oldUserId: String, newUserId: String, newEmail: String) {
        if (oldUserId.isBlank() || newUserId.isBlank() || oldUserId == newUserId) return
        val dao = database.userIdMigrationDao()
        database.withTransaction {
            dao.migrateProfile(oldUserId, newUserId, newEmail)
            dao.migrateCheckIns(oldUserId, newUserId)
            dao.migrateJournals(oldUserId, newUserId)
            dao.migrateSessions(oldUserId, newUserId)
            dao.migrateSummaries(oldUserId, newUserId)
            dao.migrateMicroActions(oldUserId, newUserId)
            dao.migrateSafetyEvents(oldUserId, newUserId)
            dao.migrateTrustedContacts(oldUserId, newUserId)
            dao.migrateConsentRecords(oldUserId, newUserId)
            dao.migrateOnboardingBaseline(oldUserId, newUserId)
        }
        val oldNote = preferencesStore.memoryNote(oldUserId).first()
        if (oldNote.isNotBlank()) {
            preferencesStore.setMemoryNote(newUserId, oldNote)
            preferencesStore.setMemoryNote(oldUserId, "")
        }
    }
}
