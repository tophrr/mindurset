package com.mindurset.app.ui.profile

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mindurset.app.domain.repository.CheckInRepository
import com.mindurset.app.domain.repository.JournalRepository
import com.mindurset.app.domain.repository.PreferencesStore
import com.mindurset.app.domain.repository.SafetyRepository
import com.mindurset.app.domain.repository.SessionRepository
import com.mindurset.app.domain.repository.SessionStore
import com.mindurset.app.domain.repository.SessionSummaryRepository
import com.mindurset.app.domain.usecase.BuildCounsellorSummary
import com.mindurset.app.domain.usecase.CounsellorSummary
import com.mindurset.app.domain.usecase.CounsellorSummaryInput
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import java.time.Clock
import java.time.Instant
import javax.inject.Inject

data class CounsellorSummaryUiState(
    val loading: Boolean = true,
    val summary: CounsellorSummary = BuildCounsellorSummary.build(CounsellorSummaryInput()),
    val consentChecked: Boolean = false,
) {
    val canShare: Boolean
        get() = !loading && !summary.isEmpty && consentChecked
}

/**
 * ViewModel for UC-19 (counsellor summary): aggregates the last two weeks locally without
 * logging summary content (NFR-08) and enforces an un-ticked-by-default sharing consent gate.
 */
@HiltViewModel
@OptIn(ExperimentalCoroutinesApi::class)
class CounsellorSummaryViewModel
@Inject
constructor(
    sessionStore: SessionStore,
    checkInRepository: CheckInRepository,
    sessionRepository: SessionRepository,
    journalRepository: JournalRepository,
    safetyRepository: SafetyRepository,
    sessionSummaryRepository: SessionSummaryRepository,
    preferencesStore: PreferencesStore,
    private val clock: Clock = Clock.systemDefaultZone(),
) : ViewModel() {
    private val consentChecked = MutableStateFlow(false)

    private val windowStartMillis: Long =
        Instant.ofEpochMilli(clock.millis())
            .atZone(clock.zone)
            .toLocalDate()
            .minusDays(BuildCounsellorSummary.WINDOW_DAYS - 1L)
            .atStartOfDay(clock.zone)
            .toInstant()
            .toEpochMilli()

    val uiState: StateFlow<CounsellorSummaryUiState> =
        sessionStore.session
            .flatMapLatest { session ->
                if (session == null) {
                    flowOf(
                        CounsellorSummaryUiState(
                            loading = false,
                            summary = BuildCounsellorSummary.build(CounsellorSummaryInput(), clock),
                            consentChecked = false,
                        ),
                    )
                } else {
                    val userId = session.userId
                    val sessionsAndSafety = flow {
                        emit(sessionRepository.all(userId) to safetyRepository.all(userId))
                    }
                    val summaryFlow = combine(
                        checkInRepository.observeRecent(userId, windowStartMillis),
                        journalRepository.observeAll(userId),
                        sessionSummaryRepository.observe(userId),
                        preferencesStore.memoryEnabled,
                        sessionsAndSafety,
                    ) { checkIns, journals, summaries, memoryEnabled, (sessions, safetyEvents) ->
                        BuildCounsellorSummary.build(
                            input = CounsellorSummaryInput(
                                checkIns = checkIns,
                                reframeSessions = sessions,
                                journalEntries = journals,
                                safetyEvents = safetyEvents,
                                sessionSummaries = summaries,
                                memoryEnabled = memoryEnabled,
                            ),
                            clock = clock,
                        )
                    }
                    combine(summaryFlow, consentChecked) { summary, checked ->
                        CounsellorSummaryUiState(
                            loading = false,
                            summary = summary,
                            consentChecked = checked,
                        )
                    }
                }
            }.stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5_000),
                initialValue = CounsellorSummaryUiState(
                    loading = true,
                    summary = BuildCounsellorSummary.build(CounsellorSummaryInput(), clock),
                    consentChecked = false,
                ),
            )

    fun setConsentChecked(checked: Boolean) {
        consentChecked.value = checked
    }
}
