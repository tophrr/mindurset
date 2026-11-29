package com.mindurset.app.data.local

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.mindurset.app.data.repository.CheckInRepositoryImpl
import com.mindurset.app.data.repository.JournalRepositoryImpl
import com.mindurset.app.data.repository.MicroActionRepositoryImpl
import com.mindurset.app.data.repository.SafetyRepositoryImpl
import com.mindurset.app.data.repository.SessionRepositoryImpl
import com.mindurset.app.data.repository.TrustedContactRepositoryImpl
import com.mindurset.app.domain.model.CheckIn
import com.mindurset.app.domain.model.Emotion
import com.mindurset.app.domain.model.JournalEntry
import com.mindurset.app.domain.model.MicroAction
import com.mindurset.app.domain.model.RiskLevel
import com.mindurset.app.domain.model.SafetyEvent
import com.mindurset.app.domain.model.SessionMessage
import com.mindurset.app.domain.model.TrustedContact
import com.mindurset.app.domain.repository.PreferencesStore
import com.mindurset.app.domain.repository.SessionSummaryScheduler
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LocalDataWipeIntegrationTest {
    private lateinit var database: MindUrSetDatabase

    @Before
    fun setUp() {
        database =
            Room.inMemoryDatabaseBuilder(
                ApplicationProvider.getApplicationContext(),
                MindUrSetDatabase::class.java,
            ).allowMainThreadQueries().build()
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun wipeAllClearsEveryTableAfterPopulatingAllRepositories() = runTest {
        val userId = "user-1"
        val now = 1_700_000_000_000L

        val checkIns = CheckInRepositoryImpl(database.checkInDao())
        val sessions = SessionRepositoryImpl(database.reframeSessionDao(), database.sessionMessageDao())
        val journal = JournalRepositoryImpl(database.journalDao())
        val actions = MicroActionRepositoryImpl(database.microActionDao())
        val safety = SafetyRepositoryImpl(database.safetyEventDao())
        val contacts = TrustedContactRepositoryImpl(database.trustedContactDao())
        val prefs = RecordingPreferencesStore()
        val wiper =
            LocalDataWiperImpl(
                database = database,
                preferencesStore = prefs,
                summaryScheduler = NoOpSummaryScheduler,
            )

        checkIns.insert(
            CheckIn(
                id = "ci-1",
                userId = userId,
                emotion = Emotion.CALM,
                intensity = 4,
                note = "Steady morning",
                createdAt = now,
            ),
        )
        val session = sessions.start(userId = userId, checkInId = "ci-1", now = now)
        sessions.appendMessage(
            SessionMessage(
                id = "msg-1",
                sessionId = session.id,
                role = "thought",
                content = "Sample thought",
                sequence = 0,
                createdAt = now,
            ),
        )
        journal.upsert(
            JournalEntry(
                id = "j-1",
                userId = userId,
                challenge = "Long deadline",
                reframe = "Break it into steps",
                gratitude = "Warm tea",
                createdAt = now,
                updatedAt = now,
            ),
        )
        actions.add(
            MicroAction(
                id = "act-1",
                userId = userId,
                sessionId = session.id,
                title = "Walk for five minutes",
                minutes = 5,
                done = false,
                snoozedUntil = null,
                createdAt = now,
                completedAt = null,
            ),
        )
        safety.record(
            SafetyEvent(
                id = "saf-1",
                userId = userId,
                level = RiskLevel.L1,
                trigger = "checkin_note",
                patternId = null,
                createdAt = now,
                retentionUntil = now + 86_400_000L,
            ),
        )
        contacts.upsert(
            TrustedContact(
                id = "tc-1",
                userId = userId,
                name = "Alya",
                phone = "08123456789",
                relationship = "Friend",
                createdAt = now,
            ),
        )

        val tables =
            listOf(
                "check_in_log",
                "reframe_session",
                "session_message",
                "journal_entry",
                "micro_action",
                "safety_event",
                "trusted_contact",
            )
        tables.forEach { table ->
            assertEquals("Expected 1 row in $table before wipe", 1, rowCount(table))
        }

        val result = wiper.wipeAll()

        assertTrue(result.completed)
        assertTrue(prefs.cleared)
        assertEquals(0, checkIns.observeAll(userId).first().size)
        assertEquals(0, sessions.all(userId).size)
        assertEquals(0, sessions.messages(session.id).size)
        assertEquals(0, journal.observeAll(userId).first().size)
        assertEquals(0, actions.observeAll(userId).first().size)
        assertEquals(0, safety.all(userId).size)
        assertEquals(0, contacts.observe(userId).first().size)
        tables.forEach { table ->
            assertEquals("Expected 0 rows in $table after wipe", 0, rowCount(table))
        }
    }

    private fun rowCount(table: String): Int {
        val db = database.openHelper.writableDatabase
        db.query("SELECT COUNT(*) FROM $table").use { cursor ->
            return if (cursor.moveToFirst()) cursor.getInt(0) else 0
        }
    }

    private class RecordingPreferencesStore : PreferencesStore {
        var cleared = false
            private set
        override val reminderEnabled: Flow<Boolean> = flowOf(false)
        override val reminderHour: Flow<Int> = flowOf(19)
        override val language: Flow<String> = flowOf("en")
        override val theme: Flow<String> = flowOf("light")
        override val memoryEnabled: Flow<Boolean> = flowOf(true)
        override val onboardingCompleted: Flow<Boolean> = flowOf(true)

        override fun memoryNote(userId: String): Flow<String> = flowOf("")

        override suspend fun setReminderEnabled(enabled: Boolean) = Unit

        override suspend fun setReminderHour(hour: Int) = Unit

        override suspend fun setLanguage(language: String) = Unit

        override suspend fun setTheme(theme: String) = Unit

        override suspend fun setMemoryEnabled(enabled: Boolean) = Unit

        override suspend fun setOnboardingCompleted(completed: Boolean) = Unit

        override suspend fun setMemoryNote(userId: String, note: String) = Unit

        override suspend fun clearAll() {
            cleared = true
        }
    }

    private object NoOpSummaryScheduler : SessionSummaryScheduler {
        override fun enqueue(userId: String, sessionId: String, transcript: List<String>) = Unit
    }
}
