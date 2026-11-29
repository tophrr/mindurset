package com.mindurset.app.data.local

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class JournalDraftStoreTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `full draft with newlines and quotes round-trips through serialised form`() {
        val original = JournalDraft(
            entryId = "entry-42",
            challenge = "Hard meeting with \"lead\"\nFelt overwhelmed",
            reframe = "One step at a time\nAsk \"what helps now?\"",
            gratitude = "Friend checked in",
            updatedAtMillis = 1_700_000_123_456L,
        )

        val restored = JournalDraft.fromJson(original.toJson())

        assertEquals(original, restored)
    }

    @Test
    fun `empty draft round-trips through serialised form`() {
        val empty = JournalDraft()

        val restored = JournalDraft.fromJson(empty.toJson())

        assertEquals(empty, restored)
        assertNull(restored?.entryId)
        assertEquals("", restored?.challenge)
        assertEquals("", restored?.reframe)
        assertEquals("", restored?.gratitude)
    }

    @Test
    fun `blank or malformed serialised input returns null without crashing`() {
        assertNull(JournalDraft.fromJson(""))
        assertNull(JournalDraft.fromJson("   "))
        assertNull(JournalDraft.fromJson("{not-json"))
    }

    @Test
    fun `7-day expiry rule keeps fresh draft and drops draft older than 7 days`() {
        val savedAt = 1_700_000_000_000L
        val sevenDays = JournalDraft.MAX_AGE_MILLIS

        assertFalse("6 days old stays fresh", isDraftExpired(savedAt, savedAt + 6L * 24 * 60 * 60 * 1000))
        assertFalse(
            "boundary: exact 7 days is not older than 7 days",
            isDraftExpired(savedAt, savedAt + sevenDays),
        )
        assertTrue(
            "boundary: 7 days plus 1 ms is expired",
            isDraftExpired(savedAt, savedAt + sevenDays + 1L),
        )
        assertTrue("8 days old is expired", isDraftExpired(savedAt, savedAt + 8L * 24 * 60 * 60 * 1000))
    }

    @Test
    fun `datastore store persists loads and clears drafts separately by entry id`() = runTest {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val ds = PreferenceDataStoreFactory.create(
                scope = scope,
                produceFile = { tempFolder.newFile("journal_draft.preferences_pb") },
            )
            val store = DataStoreJournalDraftStore(ds)
            val newDraft = JournalDraft(
                entryId = null,
                challenge = "new entry thought",
                updatedAtMillis = 1_700_000_000_000L,
            )
            val editDraft = JournalDraft(
                entryId = "entry-1",
                challenge = "edited entry thought",
                updatedAtMillis = 1_700_000_000_000L,
            )

            store.save(editDraft)
            assertNull(store.load(entryId = null, nowMillis = 1_700_000_001_000L))
            assertEquals(editDraft, store.load(entryId = "entry-1", nowMillis = 1_700_000_001_000L))

            store.save(newDraft)
            assertEquals(newDraft, store.load(entryId = null, nowMillis = 1_700_000_001_000L))
            assertEquals(editDraft, store.load(entryId = "entry-1", nowMillis = 1_700_000_001_000L))

            store.clear("entry-1")
            assertNull(store.load(entryId = "entry-1", nowMillis = 1_700_000_001_000L))
            assertEquals(newDraft, store.load(entryId = null, nowMillis = 1_700_000_001_000L))
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `datastore store ignores and clears expired draft on read`() = runTest {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val ds = PreferenceDataStoreFactory.create(
                scope = scope,
                produceFile = { tempFolder.newFile("expired_journal_draft.preferences_pb") },
            )
            val store = DataStoreJournalDraftStore(ds)
            val savedAt = 1_700_000_000_000L
            store.save(
                JournalDraft(
                    entryId = null,
                    challenge = "old challenge",
                    updatedAtMillis = savedAt,
                ),
            )

            val expiredNow = savedAt + JournalDraft.MAX_AGE_MILLIS + 1L
            assertNull(store.load(entryId = null, nowMillis = expiredNow))
            assertFalse(ds.data.first().contains(DataStoreJournalDraftStore.preferenceKey(null)))
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `datastore store clears corrupt payload on read`() = runTest {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val ds = PreferenceDataStoreFactory.create(
                scope = scope,
                produceFile = { tempFolder.newFile("corrupt_journal_draft.preferences_pb") },
            )
            val key = DataStoreJournalDraftStore.preferenceKey(null)
            ds.edit { it[key] = "{corrupt" }
            val store = DataStoreJournalDraftStore(ds)

            assertNull(store.load(entryId = null, nowMillis = 1_700_000_000_000L))
            assertFalse(ds.data.first().contains(key))
        } finally {
            scope.cancel()
        }
    }
}
