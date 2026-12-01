package com.mindurset.app.ui.companion

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.mindurset.app.data.local.MIGRATION_1_2
import com.mindurset.app.data.local.MIGRATION_2_3
import com.mindurset.app.data.local.MIGRATION_3_4
import com.mindurset.app.data.local.MIGRATION_4_5
import com.mindurset.app.data.local.MindUrSetDatabase
import com.mindurset.app.data.remote.GenerationClient
import com.mindurset.app.data.remote.GenerationTransport
import com.mindurset.app.data.repository.SafetyRepositoryImpl
import com.mindurset.app.data.repository.SessionRepositoryImpl
import com.mindurset.app.domain.model.ReframeSession
import com.mindurset.app.domain.model.SessionInfo
import com.mindurset.app.domain.repository.SessionStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

@RunWith(AndroidJUnit4::class)
class CompanionPersistenceIntegrationTest {
    private lateinit var dbFile: File
    private var openDatabase: MindUrSetDatabase? = null

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        dbFile = File(context.cacheDir, "companion-reopen-${UUID.randomUUID()}.db")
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
    fun groundedReplyPersistsBothSourceIdsAndResumesAfterDatabaseReopen() = runBlocking {
        val db1 = openDb().also { openDatabase = it }
        val sessions1 = SessionRepositoryImpl(db1.reframeSessionDao(), db1.sessionMessageDao())
        val safety1 = SafetyRepositoryImpl(db1.safetyEventDao())
        val sessionStore = FixedSessionStore(SessionInfo(userId = "user-1", email = "user1@example.com"))
        val ids = AtomicInteger(0)
        val scope1 = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val expectedSources = listOf("who-stress-01#p3", "cbt-thought-record#s2")

        val vm1 = CompanionViewModel(
            generationClient = GenerationClient("http://worker.test", GroundedChatTransport(expectedSources)),
            safetyRepository = safety1,
            sessionStore = sessionStore,
            sessionRepository = sessions1,
            now = { 1_700_000_000_000L },
            newId = { "id-${ids.incrementAndGet()}" },
            externalScope = scope1,
        )

        vm1.send("I have three deadlines today")

        withTimeout(5_000) {
            vm1.uiState.first { it.replyState is CompanionReplyState.Reply }
        }

        val active1 = sessions1.findActiveCompanion("user-1")
        assertNotNull(active1)
        assertEquals(ReframeSession.KIND_COMPANION, active1?.kind)
        val stored1 = sessions1.messages(active1!!.id)
        assertEquals(2, stored1.size)
        assertEquals(expectedSources, stored1[1].sourceIds)
        assertEquals("v1.0.0", stored1[1].promptVersion)
        assertEquals("stub-v1", stored1[1].modelVersion)

        scope1.cancel()
        db1.close()
        openDatabase = null

        val db2 = openDb().also { openDatabase = it }
        val sessions2 = SessionRepositoryImpl(db2.reframeSessionDao(), db2.sessionMessageDao())
        val safety2 = SafetyRepositoryImpl(db2.safetyEventDao())
        val scope2 = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)

        val reloadedSession = sessions2.findActiveCompanion("user-1")
        assertNotNull(reloadedSession)
        val reloadedMessages = sessions2.messages(reloadedSession!!.id)
        assertEquals(2, reloadedMessages.size)
        assertEquals(listOf(0, 1), reloadedMessages.map { it.sequence })
        assertEquals(listOf("user", "assistant"), reloadedMessages.map { it.role })
        assertEquals("I have three deadlines today", reloadedMessages[0].content)
        assertEquals(expectedSources, reloadedMessages[1].sourceIds)
        assertEquals("v1.0.0", reloadedMessages[1].promptVersion)
        assertEquals("stub-v1", reloadedMessages[1].modelVersion)

        val resumedVm = CompanionViewModel(
            generationClient = GenerationClient("http://worker.test", GroundedChatTransport(expectedSources)),
            safetyRepository = safety2,
            sessionStore = sessionStore,
            sessionRepository = sessions2,
            now = { 1_700_000_005_000L },
            newId = { "id-${ids.incrementAndGet()}" },
            externalScope = scope2,
        )
        val resumedState = withTimeout(5_000) {
            resumedVm.uiState.first { it.lines.size == 2 }
        }
        assertTrue(resumedState.lines[0].fromUser)
        assertEquals(expectedSources, resumedState.lines[1].sourceIds)
        scope2.cancel()
    }

    private class GroundedChatTransport(private val sourceIds: List<String>) : GenerationTransport {
        override suspend fun post(path: String, body: String, headers: Map<String, String>): String = JSONObject()
            .put("message", "Take one breath and pick the smallest next step.")
            .put("distortion", "all-or-nothing thinking")
            .put(
                "perspectives",
                JSONArray()
                    .put("One deadline does not define the whole week.")
                    .put("Starting with five minutes lowers the weight."),
            )
            .put("micro_action", JSONObject().put("title", "Write one heading").put("minutes", 5))
            .put("source_ids", JSONArray(sourceIds))
            .put("risk_level", JSONObject().put("level", "L0").put("confidence", 0.94))
            .put("prompt_version", "v1.0.0")
            .put("model_version", "stub-v1")
            .toString()
    }

    private class FixedSessionStore(initial: SessionInfo?) : SessionStore {
        private val state = MutableStateFlow(initial)
        override val session: StateFlow<SessionInfo?> = state.asStateFlow()

        override suspend fun current(): SessionInfo? = state.value

        override suspend fun signIn(session: SessionInfo) {
            state.value = session
        }

        override suspend fun signOut() {
            state.value = null
        }
    }
}
