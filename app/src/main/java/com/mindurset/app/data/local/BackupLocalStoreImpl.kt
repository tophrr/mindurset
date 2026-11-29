package com.mindurset.app.data.local

import androidx.room.withTransaction
import com.mindurset.app.data.repository.SessionSourceIds
import com.mindurset.app.domain.repository.BackupLocalStore
import com.mindurset.app.domain.repository.PreferencesStore
import com.mindurset.app.domain.usecase.ExportSnapshot
import kotlinx.coroutines.flow.first

/**
 * Atomically merges a decrypted backup snapshot into Room using `OnConflictStrategy.IGNORE`
 * so existing rows (matched by primary key `id`) are left untouched and nothing on the device
 * is ever deleted.
 */
class BackupLocalStoreImpl(
    private val database: MindUrSetDatabase,
    private val preferencesStore: PreferencesStore,
    private val clock: () -> Long = System::currentTimeMillis,
) : BackupLocalStore {
    override suspend fun insertMissing(userId: String, snapshot: ExportSnapshot, includeJournal: Boolean) {
        val dao = database.backupRestoreDao()
        val now = clock()
        database.withTransaction {
            snapshot.profile?.let { profile ->
                dao.insertProfileIfAbsent(
                    UserProfileEntity(
                        userId = userId,
                        displayName = profile.displayName,
                        email = profile.email.orEmpty(),
                        joinedAt = profile.joinedAt,
                        reminderEnabled = profile.reminderEnabled,
                        reminderHour = profile.reminderHour,
                        language = profile.language,
                    ),
                )
            }
            if (snapshot.checkIns.isNotEmpty()) {
                dao.insertCheckInsIfAbsent(
                    snapshot.checkIns.map { checkIn ->
                        CheckInLogEntity(
                            id = checkIn.id,
                            userId = userId,
                            emotion = checkIn.emotion.name,
                            intensity = checkIn.intensity,
                            note = checkIn.note,
                            createdAt = checkIn.createdAt,
                        )
                    },
                )
            }
            if (snapshot.microActions.isNotEmpty()) {
                dao.insertMicroActionsIfAbsent(
                    snapshot.microActions.map { action ->
                        MicroActionEntity(
                            id = action.id,
                            userId = userId,
                            sessionId = action.sessionId,
                            title = action.title,
                            minutes = action.minutes,
                            done = action.done,
                            snoozedUntil = action.snoozedUntil,
                            createdAt = action.createdAt,
                            completedAt = action.completedAt,
                        )
                    },
                )
            }
            if (snapshot.reframeSessions.isNotEmpty()) {
                dao.insertSessionsIfAbsent(
                    snapshot.reframeSessions.map { item ->
                        val s = item.session
                        ReframeSessionEntity(
                            id = s.id,
                            userId = userId,
                            checkInId = s.checkInId,
                            currentStep = s.currentStep,
                            status = s.status,
                            promptVersion = s.promptVersion,
                            modelVersion = s.modelVersion,
                            startedAt = s.startedAt,
                            completedAt = s.completedAt,
                            createdAt = s.startedAt,
                            updatedAt = s.completedAt ?: now,
                            kind = s.kind,
                        )
                    },
                )
                val allMessages = snapshot.reframeSessions.flatMap { item ->
                    item.messages.map { msg ->
                        SessionMessageEntity(
                            id = msg.id,
                            sessionId = item.session.id,
                            role = msg.role,
                            content = msg.content,
                            sequence = msg.sequence,
                            createdAt = msg.createdAt,
                            promptVersion = msg.promptVersion,
                            modelVersion = msg.modelVersion,
                            sourceIds = SessionSourceIds.encode(msg.sourceIds),
                        )
                    }
                }
                if (allMessages.isNotEmpty()) {
                    dao.insertMessagesIfAbsent(allMessages)
                }
            }
            if (snapshot.sessionSummaries.isNotEmpty()) {
                dao.insertSummariesIfAbsent(
                    snapshot.sessionSummaries.map { summary ->
                        SessionSummaryEntity(
                            id = summary.id,
                            userId = userId,
                            sessionId = summary.sessionId,
                            summary = summary.summary,
                            retentionUntil = summary.retentionUntil,
                            createdAt = summary.createdAt,
                        )
                    },
                )
            }
            if (snapshot.trustedContacts.isNotEmpty()) {
                dao.insertTrustedContactsIfAbsent(
                    snapshot.trustedContacts.map { contact ->
                        TrustedContactEntity(
                            id = contact.id,
                            userId = userId,
                            name = contact.name,
                            phone = contact.phone,
                            relationship = contact.relationship,
                            createdAt = contact.createdAt,
                        )
                    },
                )
            }
            if (snapshot.consentRecords.isNotEmpty()) {
                dao.insertConsentRecordsIfAbsent(
                    snapshot.consentRecords.map { record ->
                        ConsentRecordEntity(
                            id = record.id,
                            userId = userId,
                            kind = record.kind,
                            policyVersion = record.policyVersion,
                            grantedAt = record.grantedAt,
                            revokedAt = record.revokedAt,
                        )
                    },
                )
            }
            if (includeJournal && snapshot.journalEntries.isNotEmpty()) {
                dao.insertJournalEntriesIfAbsent(
                    snapshot.journalEntries.map { entry ->
                        JournalEntryEntity(
                            id = entry.id,
                            userId = userId,
                            challenge = entry.challenge,
                            reframe = entry.reframe,
                            gratitude = entry.gratitude,
                            createdAt = entry.createdAt,
                            updatedAt = entry.updatedAt,
                        )
                    },
                )
            }
        }
        val restoredNote = snapshot.profile?.memoryNote.orEmpty()
        if (restoredNote.isNotBlank() && preferencesStore.memoryNote(userId).first().isBlank()) {
            preferencesStore.setMemoryNote(userId, restoredNote)
        }
    }
}
