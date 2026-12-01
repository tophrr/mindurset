package com.mindurset.app.domain.repository

import com.mindurset.app.domain.model.CheckInDraft
import com.mindurset.app.domain.model.JournalDraft

/** Persists an in-progress check-in so it survives process death. */
interface CheckInDraftRepository {
    suspend fun load(nowMillis: Long): CheckInDraft?

    suspend fun save(draft: CheckInDraft)

    suspend fun clear()
}

/** Persists an in-progress reflection form, keyed by entry id (null for a new entry). */
interface JournalDraftRepository {
    suspend fun load(entryId: String?, nowMillis: Long): JournalDraft?

    suspend fun save(draft: JournalDraft)

    suspend fun clear(entryId: String?)
}
