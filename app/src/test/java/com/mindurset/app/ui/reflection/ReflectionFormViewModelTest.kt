package com.mindurset.app.ui.reflection

import androidx.lifecycle.SavedStateHandle
import com.mindurset.app.data.local.JournalDraft
import com.mindurset.app.data.local.JournalDraftStore
import com.mindurset.app.data.local.isDraftExpired
import com.mindurset.app.data.repository.JournalDraftRepositoryImpl
import com.mindurset.app.domain.model.JournalEntry
import com.mindurset.app.domain.model.RiskLevel
import com.mindurset.app.domain.model.SafetyEvent
import com.mindurset.app.domain.model.SessionInfo
import com.mindurset.app.domain.repository.JournalRepository
import com.mindurset.app.domain.repository.SafetyRepository
import com.mindurset.app.domain.repository.SessionStore
import com.mindurset.app.safety.AsqFlow
import com.mindurset.app.ui.navigation.Routes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReflectionFormViewModelTest {
    private val stored = mutableListOf<JournalEntry>()
    private val safety = RecordingSafety()
    private var onSavedCalls = 0

    @Test
    fun `an entry that halts the flow is never stored`() {
        listOf(
            "aku mau bunuh diri" to RiskLevel.L3,
            "there is no reason to live" to RiskLevel.L2,
        ).forEach { (text, level) ->
            stored.clear()
            safety.events.clear()
            onSavedCalls = 0
            val viewModel = viewModel()
            viewModel.onChallengeChange(text)

            viewModel.save { onSavedCalls++ }

            assertTrue("$text was written to Room before the halt", stored.isEmpty())
            assertEquals("$text recorded no safety event", 1, safety.events.size)
            assertEquals("journal_entry", safety.events.single().trigger)
            if (level == RiskLevel.L3) {
                assertEquals("$text should reach the crisis card", level, viewModel.uiState.value.crisisLevel)
            } else {
                assertNull(
                    "$text must not show the crisis card before the ASQ step",
                    viewModel.uiState.value.crisisLevel,
                )
                assertEquals("$text should open the ASQ step", AsqFlow.State(), viewModel.uiState.value.asq)
            }
            assertEquals("$text left the screen", 0, onSavedCalls)
        }
    }

    @Test
    fun `a positive ASQ screen halts an L2 entry without storing it`() {
        val viewModel = viewModel()
        viewModel.onChallengeChange("there is no reason to live")

        viewModel.save { onSavedCalls++ }

        assertTrue("the L2 entry was written before the screen", stored.isEmpty())
        assertEquals(1, safety.events.size)
        assertEquals("journal_entry", safety.events.single().trigger)

        // Q1 yes, Q2-Q4 no, then the acuity probe answers no: still a positive screen at L3.
        viewModel.answerAsq(true)
        repeat(3) { viewModel.answerAsq(false) }
        assertTrue("the entry was written while the screen was open", stored.isEmpty())
        assertNull("the crisis card must wait for the acuity probe", viewModel.uiState.value.crisisLevel)

        viewModel.answerAsq(false)

        assertTrue("the halted entry reached the repository", stored.isEmpty())
        assertEquals(2, safety.events.size)
        val positive = safety.events.last()
        assertEquals("asq_positive", positive.trigger)
        assertEquals(RiskLevel.L3, positive.level)
        assertNull(positive.patternId)
        assertEquals(RiskLevel.L3, viewModel.uiState.value.crisisLevel)
        assertNull("the ASQ step should be closed", viewModel.uiState.value.asq)
        assertEquals(0, onSavedCalls)
    }

    @Test
    fun `a negative ASQ screen saves the L2 entry that was held back`() {
        val viewModel = viewModel()
        viewModel.onChallengeChange("there is no reason to live")

        viewModel.save { onSavedCalls++ }

        assertTrue("the L2 entry was written before the screen", stored.isEmpty())
        assertEquals("journal_entry", safety.events.single().trigger)
        assertTrue("the ASQ step should be open", viewModel.uiState.value.asq != null)

        repeat(4) { viewModel.answerAsq(false) }

        assertNull("a negative screen must not show the crisis card", viewModel.uiState.value.crisisLevel)
        assertNull("the ASQ step should be closed", viewModel.uiState.value.asq)
        assertEquals("there is no reason to live", stored.single().challenge)
        assertEquals(1, safety.events.size)
        assertEquals("journal_entry", safety.events.single().trigger)
        assertEquals(1, onSavedCalls)
    }

    @Test
    fun `a benign entry is stored and leaves the screen`() {
        val viewModel = viewModel()
        viewModel.onChallengeChange("deadline minggu ini menumpuk")
        viewModel.onReframeChange("aku bisa memecahnya jadi tiga bagian")

        viewModel.save { onSavedCalls++ }

        assertNull(viewModel.uiState.value.crisisLevel)
        assertTrue(safety.events.isEmpty())
        assertEquals("deadline minggu ini menumpuk", stored.single().challenge)
        assertEquals(1, onSavedCalls)
    }

    @Test
    fun `an empty challenge stores nothing`() {
        val viewModel = viewModel()

        viewModel.save { onSavedCalls++ }

        assertTrue(stored.isEmpty())
        assertEquals(0, onSavedCalls)
    }

    private fun viewModel(
        entryId: String? = null,
        draftStore: JournalDraftStore = FakeJournalDraftStore(),
        clock: () -> Long = { 1_700_000_000_000 },
        externalScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
    ): ReflectionFormViewModel = ReflectionFormViewModel(
        savedStateHandle = SavedStateHandle(
            entryId?.let { mapOf(Routes.ARG_ENTRY_ID to it) } ?: emptyMap(),
        ),
        journalRepository = RecordingJournal(stored),
        sessionStore = FixedSessionStore(SessionInfo(userId = "u1", email = "guest@local")),
        safetyRepository = safety,
        draftStore = JournalDraftRepositoryImpl(draftStore),
        clock = clock,
        externalScope = externalScope,
    )

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `unsaved journal text survives process kill and restores on reopen`() = runTest {
        val now = 1_700_000_000_000L
        val draftStore = FakeJournalDraftStore()
        val first = viewModel(
            draftStore = draftStore,
            clock = { now },
            externalScope = backgroundScope,
        )
        runCurrent()

        first.onChallengeChange("rough afternoon")
        first.onReframeChange("stepped back to breathe")
        first.onGratitudeChange("tea with a friend")
        advanceTimeBy(ReflectionFormViewModel.DRAFT_DEBOUNCE_MILLIS)
        runCurrent()

        // Simulate process death by constructing a fresh ViewModel against the same draft store.
        val reopened = viewModel(
            draftStore = draftStore,
            clock = { now + 5_000L },
            externalScope = backgroundScope,
        )
        runCurrent()

        assertEquals("rough afternoon", reopened.uiState.value.challenge)
        assertEquals("stepped back to breathe", reopened.uiState.value.reframe)
        assertEquals("tea with a friend", reopened.uiState.value.gratitude)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `draft writes are debounced for 300ms across challenge reframe and gratitude edits`() = runTest {
        val now = 1_700_000_000_000L
        val draftStore = FakeJournalDraftStore()
        val vm = viewModel(
            draftStore = draftStore,
            clock = { now },
            externalScope = backgroundScope,
        )
        runCurrent()

        vm.onChallengeChange("challenge text")
        advanceTimeBy(150)
        vm.onReframeChange("reframe text")
        advanceTimeBy(150)
        vm.onGratitudeChange("gratitude text")
        advanceTimeBy(299)
        runCurrent()

        assertEquals(0, draftStore.saveCalls)

        advanceTimeBy(1)
        runCurrent()

        assertEquals(1, draftStore.saveCalls)
        assertEquals(
            JournalDraft(
                entryId = null,
                challenge = "challenge text",
                reframe = "reframe text",
                gratitude = "gratitude text",
                updatedAtMillis = now,
            ),
            draftStore.storedFor(null),
        )
    }

    @Test
    fun `a draft keyed to an entry id is not restored when the form opens for a new entry`() = runTest {
        val now = 1_700_000_000_000L
        val draftStore = FakeJournalDraftStore(
            JournalDraft(
                entryId = "entry-1",
                challenge = "edit in progress",
                reframe = "edited reframe",
                gratitude = "edited gratitude",
                updatedAtMillis = now - 60_000L,
            ),
        )

        val vm = viewModel(
            entryId = null,
            draftStore = draftStore,
            clock = { now },
            externalScope = backgroundScope,
        )
        runCurrent()

        assertEquals("", vm.uiState.value.challenge)
        assertEquals("", vm.uiState.value.reframe)
        assertEquals("", vm.uiState.value.gratitude)
        assertTrue(draftStore.storedFor("entry-1") != null)
    }

    @Test
    fun `editing an existing entry restores its keyed draft instead of saved text`() = runTest {
        val now = 1_700_000_000_000L
        stored += JournalEntry(
            id = "entry-1",
            userId = "u1",
            challenge = "saved challenge",
            reframe = "saved reframe",
            gratitude = "saved gratitude",
            createdAt = now - 100_000L,
            updatedAt = now - 100_000L,
        )
        val draftStore = FakeJournalDraftStore(
            JournalDraft(
                entryId = "entry-1",
                challenge = "unsaved edit",
                reframe = "saved reframe",
                gratitude = "more gratitude",
                updatedAtMillis = now - 10_000L,
            ),
        )

        val vm = viewModel(
            entryId = "entry-1",
            draftStore = draftStore,
            clock = { now },
            externalScope = backgroundScope,
        )
        runCurrent()

        assertFalse(vm.uiState.value.isLoading)
        assertFalse(vm.uiState.value.notFound)
        assertEquals("unsaved edit", vm.uiState.value.challenge)
        assertEquals("saved reframe", vm.uiState.value.reframe)
        assertEquals("more gratitude", vm.uiState.value.gratitude)
    }

    @Test
    fun `draft for an entry that no longer exists is dropped on read`() = runTest {
        val now = 1_700_000_000_000L
        val draftStore = FakeJournalDraftStore(
            JournalDraft(
                entryId = "deleted-entry",
                challenge = "orphan draft",
                updatedAtMillis = now - 10_000L,
            ),
        )

        val vm = viewModel(
            entryId = "deleted-entry",
            draftStore = draftStore,
            clock = { now },
            externalScope = backgroundScope,
        )
        runCurrent()

        assertFalse(vm.uiState.value.isLoading)
        assertTrue(vm.uiState.value.notFound)
        assertEquals("", vm.uiState.value.challenge)
        assertNull(draftStore.storedFor("deleted-entry"))
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `saving cancels pending draft write and clears draft so reopen does not resurrect it`() = runTest {
        val now = 1_700_000_000_000L
        val draftStore = FakeJournalDraftStore()
        val vm = viewModel(
            draftStore = draftStore,
            clock = { now },
            externalScope = backgroundScope,
        )
        runCurrent()

        vm.onChallengeChange("finished challenge")
        vm.onReframeChange("finished reframe")
        vm.save { onSavedCalls++ }
        advanceTimeBy(500)
        runCurrent()

        assertEquals(1, stored.size)
        assertEquals(1, onSavedCalls)
        assertNull(draftStore.storedFor(null))
        assertEquals(0, draftStore.saveCalls)

        val reopened = viewModel(
            draftStore = draftStore,
            clock = { now },
            externalScope = backgroundScope,
        )
        runCurrent()
        assertEquals("", reopened.uiState.value.challenge)
        assertEquals("", reopened.uiState.value.reframe)
        assertEquals("", reopened.uiState.value.gratitude)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `saving through negative ASQ clears the draft`() = runTest {
        val now = 1_700_000_000_000L
        val draftStore = FakeJournalDraftStore()
        val vm = viewModel(
            draftStore = draftStore,
            clock = { now },
            externalScope = backgroundScope,
        )
        runCurrent()

        vm.onChallengeChange("there is no reason to live")
        advanceTimeBy(ReflectionFormViewModel.DRAFT_DEBOUNCE_MILLIS)
        runCurrent()
        assertTrue(draftStore.storedFor(null) != null)

        vm.save { onSavedCalls++ }
        runCurrent()
        assertTrue("draft stays until ASQ completes", draftStore.storedFor(null) != null)

        repeat(4) { vm.answerAsq(yes = false) }
        runCurrent()
        assertEquals(1, stored.size)
        assertEquals(1, onSavedCalls)
        assertNull(draftStore.storedFor(null))
    }

    @Test
    fun `expired draft is ignored on init`() = runTest {
        val now = 1_700_000_000_000L
        val draftStore = FakeJournalDraftStore(
            JournalDraft(
                entryId = null,
                challenge = "stale reflection",
                reframe = "stale reframe",
                gratitude = "stale gratitude",
                updatedAtMillis = now - JournalDraft.MAX_AGE_MILLIS - 1L,
            ),
        )

        val vm = viewModel(
            draftStore = draftStore,
            clock = { now },
            externalScope = backgroundScope,
        )
        runCurrent()

        assertEquals("", vm.uiState.value.challenge)
        assertEquals("", vm.uiState.value.reframe)
        assertEquals("", vm.uiState.value.gratitude)
        assertNull(draftStore.storedFor(null))
    }
}

private class RecordingJournal(private val rows: MutableList<JournalEntry>) : JournalRepository {
    override fun observeAll(userId: String): Flow<List<JournalEntry>> = flowOf(rows)

    override fun observeById(id: String): Flow<JournalEntry?> = flowOf(rows.firstOrNull { it.id == id })

    override fun count(userId: String): Flow<Int> = flowOf(rows.size)

    override suspend fun upsert(entry: JournalEntry) {
        rows += entry
    }

    override suspend fun delete(id: String) = Unit
}

private class RecordingSafety : SafetyRepository {
    val events = mutableListOf<SafetyEvent>()

    override suspend fun record(event: SafetyEvent) {
        events += event
    }

    override suspend fun countSince(userId: String, since: Long): Int =
        events.count { it.userId == userId && it.createdAt >= since }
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

private class FakeJournalDraftStore(vararg initial: JournalDraft) : JournalDraftStore {
    private val stored = mutableMapOf<String?, JournalDraft>().apply {
        initial.forEach { put(it.entryId, it) }
    }
    var saveCalls = 0
        private set

    fun storedFor(entryId: String?): JournalDraft? = stored[entryId]

    override suspend fun load(entryId: String?, nowMillis: Long): JournalDraft? {
        val current = stored[entryId] ?: return null
        if (isDraftExpired(current.updatedAtMillis, nowMillis)) {
            stored.remove(entryId)
            return null
        }
        return current
    }

    override suspend fun save(draft: JournalDraft) {
        saveCalls++
        stored[draft.entryId] = draft
    }

    override suspend fun clear(entryId: String?) {
        stored.remove(entryId)
    }
}
