package com.mindurset.app.data.repository

import com.mindurset.app.data.local.CheckInDraftStore
import com.mindurset.app.data.local.JournalDraftStore
import com.mindurset.app.domain.model.CheckInDraft
import com.mindurset.app.domain.model.JournalDraft
import com.mindurset.app.domain.repository.CheckInDraftRepository
import com.mindurset.app.domain.repository.JournalDraftRepository

/** Maps the DataStore-backed check-in draft onto the repository boundary. */
class CheckInDraftRepositoryImpl(private val store: CheckInDraftStore) : CheckInDraftRepository {
    override suspend fun load(nowMillis: Long): CheckInDraft? = store.load(nowMillis)?.toDomain()

    override suspend fun save(draft: CheckInDraft) {
        store.save(draft.toLocal())
    }

    override suspend fun clear() = store.clear()
}

/** Maps the DataStore-backed reflection draft onto the repository boundary. */
class JournalDraftRepositoryImpl(private val store: JournalDraftStore) : JournalDraftRepository {
    override suspend fun load(entryId: String?, nowMillis: Long): JournalDraft? =
        store.load(entryId, nowMillis)?.toDomain()

    override suspend fun save(draft: JournalDraft) {
        store.save(draft.toLocal())
    }

    override suspend fun clear(entryId: String?) = store.clear(entryId)
}

private fun com.mindurset.app.data.local.CheckInDraft.toDomain() = CheckInDraft(
    emotion = emotion,
    intensity = intensity,
    note = note,
    updatedAtMillis = updatedAtMillis,
)

private fun CheckInDraft.toLocal() = com.mindurset.app.data.local.CheckInDraft(
    emotion = emotion,
    intensity = intensity,
    note = note,
    updatedAtMillis = updatedAtMillis,
)

private fun com.mindurset.app.data.local.JournalDraft.toDomain() = JournalDraft(
    entryId = entryId,
    challenge = challenge,
    reframe = reframe,
    gratitude = gratitude,
    updatedAtMillis = updatedAtMillis,
)

private fun JournalDraft.toLocal() = com.mindurset.app.data.local.JournalDraft(
    entryId = entryId,
    challenge = challenge,
    reframe = reframe,
    gratitude = gratitude,
    updatedAtMillis = updatedAtMillis,
)
