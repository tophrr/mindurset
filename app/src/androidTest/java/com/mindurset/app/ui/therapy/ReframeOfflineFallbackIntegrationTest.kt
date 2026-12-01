package com.mindurset.app.ui.therapy

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.mindurset.app.data.local.MindUrSetDatabase
import com.mindurset.app.data.remote.GenerationClient
import com.mindurset.app.data.remote.GenerationTransport
import com.mindurset.app.data.remote.OFFLINE_MODEL_VERSION
import com.mindurset.app.data.repository.MicroActionRepositoryImpl
import com.mindurset.app.data.repository.SafetyRepositoryImpl
import com.mindurset.app.data.repository.SessionRepositoryImpl
import com.mindurset.app.domain.model.ReframeSession
import com.mindurset.app.domain.model.SessionInfo
import com.mindurset.app.domain.repository.SessionStore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.atomic.AtomicInteger

@RunWith(AndroidJUnit4::class)
class ReframeOfflineFallbackIntegrationTest {
    private lateinit var database: MindUrSetDatabase
    private lateinit var scope: CoroutineScope

    @Before
    fun setUp() {
        database =
            Room.inMemoryDatabaseBuilder(
                ApplicationProvider.getApplicationContext(),
                MindUrSetDatabase::class.java,
            ).allowMainThreadQueries()
                .setQueryExecutor { it.run() }
                .setTransactionExecutor { it.run() }
                .build()
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    }

    @After
    fun tearDown() {
        scope.cancel()
        database.close()
    }

    @Test
    fun offlineFallbackReplyPersistsNoGenerationRowAndLeavesSessionResumable() = runTest {
        val sessions = SessionRepositoryImpl(database.reframeSessionDao(), database.sessionMessageDao())
        val actions = MicroActionRepositoryImpl(database.microActionDao())
        val safety = SafetyRepositoryImpl(database.safetyEventDao())
        val sessionStore = FixedSessionStore(SessionInfo(userId = "user-1", email = "user1@example.com"))
        val transport = OfflineFallbackTransport()
        val ids = AtomicInteger(0)

        val viewModel =
            ReframeViewModel(
                sessions = sessions,
                actions = actions,
                sessionStore = sessionStore,
                generation = GenerationClient("http://worker.test", transport),
                safetyRepository = safety,
                now = { 1_700_000_000_000L },
                newId = { "id-${ids.incrementAndGet()}" },
                externalScope = scope,
            )

        viewModel.setThought("I will fail the exam")
        viewModel.next()

        withTimeout(5_000) {
            transport.called.await()
            viewModel.state.first { !it.generating && it.step == 1 }
        }

        assertFalse(viewModel.state.value.generated)
        val activeSession = sessions.findActive("user-1")
        assertNotNull(activeSession)
        assertEquals(ReframeSession.STATUS_ACTIVE, activeSession?.status)
        assertEquals(1, activeSession?.currentStep)

        val storedMessages = sessions.messages(activeSession!!.id)
        assertTrue(storedMessages.none { it.role == ReframeViewModel.ROLE_GENERATION })
        assertEquals(listOf(ReframeViewModel.ROLE_THOUGHT), storedMessages.map { it.role })

        val resumedViewModel =
            ReframeViewModel(
                sessions = sessions,
                actions = actions,
                sessionStore = sessionStore,
                generation = GenerationClient("http://worker.test", transport),
                safetyRepository = safety,
                now = { 1_700_000_001_000L },
                newId = { "id-${ids.incrementAndGet()}" },
                externalScope = scope,
            )

        val resumedState =
            withTimeout(5_000) {
                resumedViewModel.state.first { it.step == 1 && it.thought == "I will fail the exam" }
            }
        assertFalse(resumedState.generated)
    }

    private class OfflineFallbackTransport : GenerationTransport {
        val called = CompletableDeferred<Unit>()

        override suspend fun post(path: String, body: String, headers: Map<String, String>): String {
            called.complete(Unit)
            return JSONObject()
                .put("message", "Take a steady breath and look at one small piece.")
                .put("distortion", "all-or-nothing thinking")
                .put(
                    "perspectives",
                    JSONArray()
                        .put("One exam is not the whole semester.")
                        .put("You have prepared before and can take one step now."),
                )
                .put("micro_action", JSONObject().put("title", "Read one page").put("minutes", 5))
                .put("source_ids", JSONArray())
                .put("risk_level", JSONObject().put("level", "L0").put("confidence", 0.9))
                .put("prompt_version", "v1.0.0")
                .put("model_version", OFFLINE_MODEL_VERSION)
                .toString()
        }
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
