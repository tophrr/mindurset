package com.mindurset.app.ui.dashboard

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mindurset.app.domain.model.CheckIn
import com.mindurset.app.domain.model.JournalEntry
import com.mindurset.app.domain.model.MicroAction
import com.mindurset.app.domain.model.SessionInfo
import com.mindurset.app.domain.model.UserProfile
import com.mindurset.app.domain.recommend.RecommendationChecks
import com.mindurset.app.domain.recommend.RecommendationIds
import com.mindurset.app.domain.recommend.RecommendationInput
import com.mindurset.app.domain.recommend.Recommendations
import com.mindurset.app.domain.repository.CheckInRepository
import com.mindurset.app.domain.repository.JournalRepository
import com.mindurset.app.domain.repository.MicroActionRepository
import com.mindurset.app.domain.repository.PreferencesStore
import com.mindurset.app.domain.repository.ProfileRepository
import com.mindurset.app.domain.repository.SessionRepository
import com.mindurset.app.domain.repository.SessionStore
import com.mindurset.app.domain.usecase.DashboardSummary
import com.mindurset.app.domain.usecase.SummariseDashboard
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import javax.inject.Inject

/** The four visible dashboard states the project asks for. */
sealed interface DashboardUiState {
    data object Loading : DashboardUiState

    data object Empty : DashboardUiState

    data class Content(val summary: DashboardSummary) : DashboardUiState

    data class Error(val message: String? = null) : DashboardUiState
}

/**
 * The "Recommend for you" checklist. [suggestions] are stable ids from
 * [com.mindurset.app.domain.recommend.RecommendationIds]; the screen owns the copy. Both defaults
 * are the neutral list with nothing ticked, so a loading or empty day still renders the card.
 */
data class RecommendationState(
    val suggestions: List<String> = RecommendationIds.DEFAULT,
    val checked: Set<String> = emptySet(),
)

/**
 * Reads everything the dashboard shows from Room [kotlinx.coroutines.flow.Flow]s and
 * exposes one StateFlow. Subscribes only while the UI is watching, so it keeps
 * updating live after any check-in or reflection is written and never blocks.
 */
@HiltViewModel
@OptIn(ExperimentalCoroutinesApi::class)
class DashboardViewModel
@Inject
constructor(
    private val journalRepository: JournalRepository,
    private val checkInRepository: CheckInRepository,
    private val profileRepository: ProfileRepository,
    private val sessionStore: SessionStore,
    private val microActionRepository: MicroActionRepository,
    private val sessionRepository: SessionRepository,
    private val preferences: PreferencesStore,
    private val summariseDashboard: SummariseDashboard = SummariseDashboard(),
    private val now: () -> Long = System::currentTimeMillis,
) : ViewModel() {
    val uiState: StateFlow<DashboardUiState> =
        sessionStore.session
            .distinctUntilChanged()
            .flatMapLatest { session ->
                if (session == null) {
                    flowOf(DashboardUiState.Content(summary = DashboardSummary.EMPTY))
                } else {
                    dashboardStream(session)
                }
            }.catch { emit(DashboardUiState.Error(it.message)) }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
                initialValue = DashboardUiState.Loading,
            )

    /**
     * The recommendation checklist, derived from the same local data the dashboard already reads:
     * today's newest check-in, micro actions finished today, the latest reframe session and its
     * source topic, plus the ticks stored for today. No network and no Worker are involved.
     */
    val recommendations: StateFlow<RecommendationState> =
        sessionStore.session
            .distinctUntilChanged()
            .flatMapLatest { session ->
                if (session == null) {
                    flowOf(RecommendationState())
                } else {
                    recommendationStream(session)
                }
            }.catch { emit(RecommendationState()) }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
                initialValue = RecommendationState(),
            )

    /**
     * Ticks or unticks one suggestion for today. The store keeps the local day beside the ids, so
     * a tick made yesterday can never be read back as today's.
     */
    fun toggleRecommendation(id: String) {
        val today = localEpochDay(now())
        viewModelScope.launch { preferences.toggleRecommendationCheck(today, id) }
    }

    private fun dashboardStream(session: SessionInfo): Flow<DashboardUiState> {
        val userId = session.userId
        val fallbackName = session.email.substringBefore('@').ifBlank { "there" }
        val zoneId = ZoneId.systemDefault()
        val nowEpochMillis = now()
        val today = Instant.ofEpochMilli(nowEpochMillis).atZone(zoneId).toLocalDate()
        val sinceStartOfDay = summariseDashboard.startOfToday(nowEpochMillis)
        val summary = combine(
            profileRepository.observe(userId),
            journalRepository.count(userId),
            checkInRepository.count(userId),
            journalRepository.observeAll(userId),
            checkInRepository.observeRecent(userId, sinceStartOfDay),
        ) {
                profile: UserProfile?,
                journalCount: Int,
                checkInCount: Int,
                entries: List<JournalEntry>,
                recentCheckIns: List<CheckIn>,
            ->
            summariseDashboard.summarise(
                // A profile row can be missing or unnamed right after signing in; the greeting
                // then falls back to the local part of the session email instead of hiding it.
                profile =
                profile?.takeIf { it.displayName.isNotBlank() }
                    ?: (
                        profile ?: UserProfile(
                            userId = userId,
                            displayName = fallbackName,
                            joinedAt = now(),
                            reminderEnabled = false,
                            reminderHour = 19,
                            language = "en",
                        )
                        ).copy(displayName = fallbackName),
                journalCount = journalCount,
                checkInCount = checkInCount,
                journalEntries = entries,
                recentCheckIns = recentCheckIns,
                nowEpochMillis = nowEpochMillis,
            )
        }
        return summary.map { dashboardSummary -> DashboardUiState.Content(summary = dashboardSummary) }
    }

    private fun recommendationStream(session: SessionInfo): Flow<RecommendationState> {
        val userId = session.userId
        val nowEpochMillis = now()
        val zoneId = ZoneId.systemDefault()
        val todayEpochDay = Instant.ofEpochMilli(nowEpochMillis).atZone(zoneId).toLocalDate().toEpochDay()
        val sinceStartOfDay = summariseDashboard.startOfToday(nowEpochMillis, zoneId)
        return combine(
            checkInRepository.observeRecent(userId, sinceStartOfDay),
            microActionRepository.observeAll(userId),
            preferences.recommendationChecks(),
        ) { recentCheckIns: List<CheckIn>, actions: List<MicroAction>, checks: RecommendationChecks ->
            RecommendationSource(recentCheckIns = recentCheckIns, actions = actions, checks = checks)
        }.map { source ->
            // Reframe rows are a one-shot read, not a stream: they are re-read whenever a check-in,
            // action or tick changes, and whenever the dashboard is opened again.
            val reframe = reframeContext(userId, sinceStartOfDay, nowEpochMillis)
            val input =
                RecommendationInput(
                    moodScore =
                    source.recentCheckIns
                        .filter { it.createdAt in sinceStartOfDay..nowEpochMillis }
                        .maxByOrNull { it.createdAt }
                        ?.emotion
                        ?.score,
                    completedActionToday =
                    source.actions.any { action ->
                        action.done &&
                            action.completedAt?.let { it in sinceStartOfDay..nowEpochMillis } == true
                    },
                    reframeActive = reframe.active,
                    reframeCompletedToday = reframe.completedToday,
                    reframeTopic = reframe.topic,
                )
            RecommendationState(
                suggestions = Recommendations.suggest(input),
                checked = source.checks.checkedOn(todayEpochDay),
            )
        }
    }

    private suspend fun reframeContext(userId: String, sinceStartOfDay: Long, nowEpochMillis: Long): ReframeContext {
        val active = sessionRepository.findActive(userId)
        val completed = sessionRepository.latestCompleted(userId)
        val latest = active ?: completed
        val topic =
            latest
                ?.let { sessionRepository.messages(it.id) }
                ?.lastOrNull { it.sourceIds.isNotEmpty() }
                ?.sourceIds
                ?.firstOrNull()
                ?.substringBefore('#')
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
        return ReframeContext(
            active = active != null,
            completedToday = completed?.completedAt?.let { it in sinceStartOfDay..nowEpochMillis } == true,
            topic = topic,
        )
    }

    private fun localEpochDay(nowEpochMillis: Long): Long =
        Instant.ofEpochMilli(nowEpochMillis).atZone(ZoneId.systemDefault()).toLocalDate().toEpochDay()

    private data class RecommendationSource(
        val recentCheckIns: List<CheckIn>,
        val actions: List<MicroAction>,
        val checks: RecommendationChecks,
    )

    private data class ReframeContext(val active: Boolean, val completedToday: Boolean, val topic: String?)

    private companion object {
        const val STOP_TIMEOUT_MILLIS = 5_000L
    }
}
