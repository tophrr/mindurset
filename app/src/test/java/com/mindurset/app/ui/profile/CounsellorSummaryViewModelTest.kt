package com.mindurset.app.ui.profile

import com.mindurset.app.domain.model.CheckIn
import com.mindurset.app.domain.model.Emotion
import com.mindurset.app.domain.model.JournalEntry
import com.mindurset.app.domain.model.MemoryPolicy
import com.mindurset.app.domain.model.ReframeSession
import com.mindurset.app.domain.model.RiskLevel
import com.mindurset.app.domain.model.SafetyEvent
import com.mindurset.app.domain.model.SessionInfo
import com.mindurset.app.domain.model.SessionMessage
import com.mindurset.app.domain.model.SessionSummary
import com.mindurset.app.domain.repository.CheckInRepository
import com.mindurset.app.domain.repository.JournalRepository
import com.mindurset.app.domain.repository.PreferencesStore
import com.mindurset.app.domain.repository.SafetyRepository
import com.mindurset.app.domain.repository.SessionRepository
import com.mindurset.app.domain.repository.SessionStore
import com.mindurset.app.domain.repository.SessionSummaryRepository
import com.mindurset.app.domain.usecase.BuildCounsellorSummary
import com.mindurset.app.domain.usecase.CounsellorSummaryCopy
import com.mindurset.app.testutil.MainDispatcherRule
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

@OptIn(ExperimentalCoroutinesApi::class)
class CounsellorSummaryViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val zone = ZoneId.of("Asia/Bangkok")
    private val today = LocalDate.of(2026, 11, 29)
    private val fixedClock = Clock.fixed(today.atTime(12, 0).atZone(zone).toInstant(), zone)

    @Test
    fun `consent starts unticked and blocks sharing until explicitly ticked`() = runTest {
        val vm = viewModel(
            checkIns = listOf(
                CheckIn("c1", "u1", Emotion.LOW, 6, "PRIVATE_NOTE", millis(daysAgo = 5)),
                CheckIn("c2", "u1", Emotion.CALM, 4, null, millis(daysAgo = 1)),
            ),
            journals = listOf(
                JournalEntry("j1", "u1", "SECRET_BODY", "SECRET_REFRAME", "SECRET_GRATITUDE", millis(2), millis(2)),
            ),
            safetyEvents = listOf(
                SafetyEvent(
                    "s1",
                    "u1",
                    RiskLevel.L2,
                    "SECRET_TRIGGER",
                    "SECRET_PATTERN",
                    millis(3),
                    millis(0) + 86_400_000L,
                ),
            ),
            summaries = listOf(
                SessionSummary(
                    "sum1",
                    "u1",
                    "sess1",
                    "Kept steady pace.",
                    millis(1) + MemoryPolicy.RETENTION_MILLIS,
                    millis(1),
                ),
            ),
        )

        val collector = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            vm.uiState.collect {}
        }

        val initial = vm.uiState.value
        assertFalse(initial.loading)
        assertFalse(initial.consentChecked)
        assertFalse(initial.canShare)
        assertEquals(2, initial.summary.checkInCount)
        assertEquals(1, initial.summary.journalEntryCount)
        assertEquals(mapOf(RiskLevel.L2 to 1), initial.summary.safetyEventCounts)

        val preview = BuildCounsellorSummary.formatText(
            initial.summary,
            CounsellorSummaryCopy.english(),
            Locale.ENGLISH,
        )
        assertFalse(preview.contains("PRIVATE_NOTE"))
        assertFalse(preview.contains("SECRET_BODY"))
        assertFalse(preview.contains("SECRET_REFRAME"))
        assertFalse(preview.contains("SECRET_GRATITUDE"))
        assertFalse(preview.contains("SECRET_TRIGGER"))
        assertFalse(preview.contains("SECRET_PATTERN"))
        assertTrue(preview.contains("Kept steady pace."))

        vm.setConsentChecked(true)
        assertTrue(vm.uiState.value.consentChecked)
        assertTrue(vm.uiState.value.canShare)

        vm.setConsentChecked(false)
        assertFalse(vm.uiState.value.consentChecked)
        assertFalse(vm.uiState.value.canShare)

        collector.cancel()
    }

    @Test
    fun `empty summary keeps sharing disabled even if consent is toggled`() = runTest {
        val vm = viewModel()
        val collector = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            vm.uiState.collect {}
        }

        assertFalse(vm.uiState.value.loading)
        assertTrue(vm.uiState.value.summary.isEmpty)
        assertFalse(vm.uiState.value.canShare)

        vm.setConsentChecked(true)
        assertFalse(vm.uiState.value.canShare)

        collector.cancel()
    }

    private fun viewModel(
        checkIns: List<CheckIn> = emptyList(),
        sessions: List<ReframeSession> = emptyList(),
        journals: List<JournalEntry> = emptyList(),
        safetyEvents: List<SafetyEvent> = emptyList(),
        summaries: List<SessionSummary> = emptyList(),
    ): CounsellorSummaryViewModel = CounsellorSummaryViewModel(
        sessionStore = object : SessionStore {
            private val state = MutableStateFlow<SessionInfo?>(SessionInfo("u1", "ana@example.com"))
            override val session = state.asStateFlow()
            override suspend fun current(): SessionInfo? = state.value
            override suspend fun signIn(session: SessionInfo) = Unit
            override suspend fun signOut() = Unit
        },
        checkInRepository = object : CheckInRepository {
            private val flow = MutableStateFlow(checkIns)
            override fun observeAll(userId: String): Flow<List<CheckIn>> = flow
            override fun observeRecent(userId: String, sinceEpochMillis: Long): Flow<List<CheckIn>> =
                flow.map { list -> list.filter { it.userId == userId && it.createdAt >= sinceEpochMillis } }
            override fun count(userId: String): Flow<Int> = flow.map { it.size }
            override suspend fun insert(checkIn: CheckIn) = Unit
        },
        sessionRepository = object : SessionRepository {
            override suspend fun start(userId: String, checkInId: String?, now: Long) = error("unused")
            override suspend fun findActive(userId: String): ReframeSession? = null
            override suspend fun findById(id: String): ReframeSession? = null
            override suspend fun all(userId: String): List<ReframeSession> = sessions
            override suspend fun save(session: ReframeSession) = Unit
            override suspend fun appendMessage(message: SessionMessage) = Unit
            override suspend fun messages(sessionId: String): List<SessionMessage> = emptyList()
        },
        journalRepository = object : JournalRepository {
            override fun observeAll(userId: String): Flow<List<JournalEntry>> = flowOf(journals)
            override fun observeById(id: String): Flow<JournalEntry?> = flowOf(null)
            override fun count(userId: String): Flow<Int> = flowOf(journals.size)
            override suspend fun upsert(entry: JournalEntry) = Unit
            override suspend fun delete(id: String) = Unit
        },
        safetyRepository = object : SafetyRepository {
            override suspend fun record(event: SafetyEvent) = Unit
            override suspend fun countSince(userId: String, since: Long): Int = safetyEvents.size
            override suspend fun all(userId: String): List<SafetyEvent> = safetyEvents
        },
        sessionSummaryRepository = object : SessionSummaryRepository {
            override fun observe(userId: String): Flow<List<SessionSummary>> = flowOf(summaries)
            override suspend fun latest(userId: String, now: Long): List<SessionSummary> = summaries
            override suspend fun saveAndTrim(summary: SessionSummary, now: Long) = Unit
            override suspend fun updateText(id: String, summary: String) = Unit
            override suspend fun delete(id: String) = Unit
            override suspend fun deleteAll(userId: String) = Unit
            override suspend fun purgeExpired(now: Long) = Unit
        },
        preferencesStore = object : PreferencesStore {
            override val reminderEnabled: Flow<Boolean> = flowOf(false)
            override val reminderHour: Flow<Int> = flowOf(19)
            override val language: Flow<String> = flowOf("en")
            override val theme: Flow<String> = flowOf("system")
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
        },
        clock = fixedClock,
    )

    private fun millis(daysAgo: Long): Long =
        today.minusDays(daysAgo).atTime(10, 0).atZone(zone).toInstant().toEpochMilli()
}
