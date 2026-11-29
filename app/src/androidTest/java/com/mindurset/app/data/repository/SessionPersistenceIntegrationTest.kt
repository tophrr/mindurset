package com.mindurset.app.data.repository

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.mindurset.app.data.local.MIGRATION_1_2
import com.mindurset.app.data.local.MIGRATION_2_3
import com.mindurset.app.data.local.MIGRATION_3_4
import com.mindurset.app.data.local.MindUrSetDatabase
import com.mindurset.app.domain.model.ReframeSession
import com.mindurset.app.domain.model.SessionMessage
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class SessionPersistenceIntegrationTest {
    private lateinit var dbFile: File
    private var openDatabase: MindUrSetDatabase? = null

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        dbFile = File(context.cacheDir, "session-reopen-${UUID.randomUUID()}.db")
    }

    @After
    fun tearDown() {
        openDatabase?.close()
        openDatabase = null
        dbFile.delete()
        File("${dbFile.absolutePath}-wal").delete()
        File("${dbFile.absolutePath}-shm").delete()
    }

    private fun openDb(): MindUrSetDatabase = Room.databaseBuilder(
        ApplicationProvider.getApplicationContext(),
        MindUrSetDatabase::class.java,
        dbFile.absolutePath,
    ).addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4)
        .allowMainThreadQueries()
        .build()

    @Test
    fun reframeSessionWithThreeMessagesRoundTripsInOrderAfterDatabaseReopen() = runTest {
        val db1 = openDb().also { openDatabase = it }
        val repo1 = SessionRepositoryImpl(db1.reframeSessionDao(), db1.sessionMessageDao())

        val started = repo1.start(userId = "user-1", checkInId = null, now = 1_700_000_000_000L)
        repo1.save(
            started.copy(
                currentStep = 3,
                status = ReframeSession.STATUS_COMPLETED,
                completedAt = 1_700_000_003_000L,
            ),
        )
        // Insert out of sequence order to verify Room returns rows sorted by sequence ASC.
        repo1.appendMessage(
            SessionMessage(
                id = "msg-2",
                sessionId = started.id,
                role = "alternative",
                content = "One setback does not erase my progress.",
                sequence = 2,
                createdAt = 1_700_000_002_000L,
            ),
        )
        repo1.appendMessage(
            SessionMessage(
                id = "msg-0",
                sessionId = started.id,
                role = "thought",
                content = "I always mess things up.",
                sequence = 0,
                createdAt = 1_700_000_000_000L,
            ),
        )
        repo1.appendMessage(
            SessionMessage(
                id = "msg-1",
                sessionId = started.id,
                role = "evidence",
                content = "I handled two hard meetings this week.",
                sequence = 1,
                createdAt = 1_700_000_001_000L,
            ),
        )

        db1.close()
        openDatabase = null

        val db2 = openDb().also { openDatabase = it }
        val repo2 = SessionRepositoryImpl(db2.reframeSessionDao(), db2.sessionMessageDao())

        val reloadedSession = repo2.findById(started.id)
        assertNotNull(reloadedSession)
        assertEquals("user-1", reloadedSession?.userId)
        assertEquals(ReframeSession.STATUS_COMPLETED, reloadedSession?.status)
        assertEquals(3, reloadedSession?.currentStep)

        val reloadedMessages = repo2.messages(started.id)
        assertEquals(3, reloadedMessages.size)
        assertEquals(listOf(0, 1, 2), reloadedMessages.map { it.sequence })
        assertEquals(listOf("thought", "evidence", "alternative"), reloadedMessages.map { it.role })
        assertEquals(
            listOf(
                "I always mess things up.",
                "I handled two hard meetings this week.",
                "One setback does not erase my progress.",
            ),
            reloadedMessages.map { it.content },
        )
    }
}
