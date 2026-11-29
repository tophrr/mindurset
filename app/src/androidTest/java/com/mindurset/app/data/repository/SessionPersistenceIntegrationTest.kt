package com.mindurset.app.data.repository

import android.content.Context
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.mindurset.app.data.local.MIGRATION_1_2
import com.mindurset.app.data.local.MIGRATION_2_3
import com.mindurset.app.data.local.MIGRATION_3_4
import com.mindurset.app.data.local.MIGRATION_4_5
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
    ).addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5)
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

    @Test
    fun migration4To5PreservesExistingSessionsAndMessagesAndIsolatesCompanionFromReframe() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbFile.absolutePath)
                .callback(
                    object : SupportSQLiteOpenHelper.Callback(4) {
                        override fun onCreate(db: SupportSQLiteDatabase) {
                            createV4Schema(db)
                        }

                        override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                    },
                )
                .build(),
        )
        helper.writableDatabase.use { v4Db ->
            v4Db.execSQL(
                "INSERT INTO `reframe_session` " +
                    "(`id`, `userId`, `checkInId`, `currentStep`, `status`, `promptVersion`, `modelVersion`, " +
                    "`startedAt`, `completedAt`, `createdAt`, `updatedAt`) " +
                    "VALUES ('v4-reframe', 'user-1', NULL, 1, 'active', NULL, NULL, 1000, NULL, 1000, 1000)",
            )
            v4Db.execSQL(
                "INSERT INTO `session_message` " +
                    "(`id`, `sessionId`, `role`, `content`, `sequence`, " +
                    "`createdAt`, `promptVersion`, `modelVersion`) " +
                    "VALUES ('v4-msg', 'v4-reframe', 'thought', 'Existing v4 thought', 0, 1000, NULL, NULL)",
            )
        }
        helper.close()

        val upgraded = openDb().also { openDatabase = it }
        val repo = SessionRepositoryImpl(upgraded.reframeSessionDao(), upgraded.sessionMessageDao())

        val companion = repo.startCompanion(userId = "user-1", now = 2_000L)
        assertEquals(ReframeSession.KIND_COMPANION, companion.kind)

        val activeReframe = repo.findActive("user-1")
        assertNotNull(activeReframe)
        assertEquals("v4-reframe", activeReframe?.id)
        assertEquals(ReframeSession.KIND_REFRAME, activeReframe?.kind)

        val activeCompanion = repo.findActiveCompanion("user-1")
        assertEquals(companion.id, activeCompanion?.id)

        val v4Messages = repo.messages("v4-reframe")
        assertEquals(1, v4Messages.size)
        assertEquals("Existing v4 thought", v4Messages.single().content)
        assertEquals(emptyList<String>(), v4Messages.single().sourceIds)
    }

    private fun createV4Schema(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `user_account` (`id` TEXT NOT NULL, `email` TEXT NOT NULL, " +
                "`passwordHash` TEXT NOT NULL, `passwordSalt` TEXT NOT NULL, `iterations` INTEGER NOT NULL, " +
                "`createdAt` INTEGER NOT NULL, PRIMARY KEY(`id`))",
        )
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_user_account_email` ON `user_account` (`email`)")
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `user_profile` (`userId` TEXT NOT NULL, `displayName` TEXT NOT NULL, " +
                "`email` TEXT NOT NULL, `joinedAt` INTEGER NOT NULL, `reminderEnabled` INTEGER NOT NULL, " +
                "`reminderHour` INTEGER NOT NULL, `language` TEXT NOT NULL, PRIMARY KEY(`userId`))",
        )
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `check_in_log` (`id` TEXT NOT NULL, `userId` TEXT NOT NULL, " +
                "`emotion` TEXT NOT NULL, `intensity` INTEGER NOT NULL, `note` TEXT, `createdAt` INTEGER NOT NULL, " +
                "PRIMARY KEY(`id`))",
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_check_in_log_userId` ON `check_in_log` (`userId`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_check_in_log_createdAt` ON `check_in_log` (`createdAt`)")
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `journal_entry` (`id` TEXT NOT NULL, `userId` TEXT NOT NULL, " +
                "`challenge` TEXT NOT NULL, `reframe` TEXT NOT NULL, `gratitude` TEXT NOT NULL, " +
                "`createdAt` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, PRIMARY KEY(`id`))",
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_journal_entry_userId` ON `journal_entry` (`userId`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_journal_entry_createdAt` ON `journal_entry` (`createdAt`)")
        MIGRATION_1_2.migrate(db)
        MIGRATION_2_3.migrate(db)
        MIGRATION_3_4.migrate(db)
    }
}
