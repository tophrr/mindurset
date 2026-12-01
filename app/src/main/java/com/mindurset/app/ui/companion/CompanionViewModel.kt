package com.mindurset.app.ui.companion

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mindurset.app.data.remote.GenerationClient
import com.mindurset.app.data.remote.GenerationResponse
import com.mindurset.app.di.DeviceLanguage
import com.mindurset.app.di.NewId
import com.mindurset.app.domain.companion.CompanionHistory
import com.mindurset.app.domain.companion.CompanionTurn
import com.mindurset.app.domain.model.Emotion
import com.mindurset.app.domain.model.OfflineExercise
import com.mindurset.app.domain.model.ReframeSession
import com.mindurset.app.domain.model.RiskLevel
import com.mindurset.app.domain.model.SafetyEvent
import com.mindurset.app.domain.model.SessionMessage
import com.mindurset.app.domain.repository.CheckInRepository
import com.mindurset.app.domain.repository.MemoryContextProvider
import com.mindurset.app.domain.repository.OfflineExerciseLibrary
import com.mindurset.app.domain.repository.PreferencesStore
import com.mindurset.app.domain.repository.SafetyRepository
import com.mindurset.app.domain.repository.SessionRepository
import com.mindurset.app.domain.repository.SessionStore
import com.mindurset.app.domain.repository.SessionSummaryScheduler
import com.mindurset.app.domain.usecase.SelectOfflineExercise
import com.mindurset.app.safety.AsqFlow
import com.mindurset.app.safety.RiskScreening
import com.mindurset.app.safety.Screening
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.IOException
import java.util.Locale
import java.util.UUID
import javax.inject.Inject

/** The same retention the check-in and journal paths apply to a safety event. */
private const val SAFETY_EVENT_RETENTION_MILLIS = 30L * 24 * 60 * 60 * 1000

/** What the local floor alone saw. */
private const val TRIGGER_MESSAGE = "companion_message"

/** What the Worker's classifier raised the level to. */
private const val TRIGGER_CLASSIFIER = "companion_classifier"

/** A call that could not be made, escalated one tier. */
private const val TRIGGER_CLASSIFIER_UNAVAILABLE = "companion_classifier_unavailable"

/** A positive ASQ screen following an ambiguous L2 signal. */
private const val TRIGGER_ASQ_POSITIVE = "asq_positive"

@HiltViewModel
class CompanionViewModel
@Inject
constructor(
    private val generationClient: GenerationClient,
    private val safetyRepository: SafetyRepository,
    private val sessionStore: SessionStore,
    private val sessionRepository: SessionRepository? = null,
    private val checkInRepository: CheckInRepository? = null,
    private val preferencesStore: PreferencesStore? = null,
    private val exerciseLibrary: OfflineExerciseLibrary? = null,
    @DeviceLanguage private val deviceLanguage: () -> String = { Locale.getDefault().language },
    private val memoryContextProvider: MemoryContextProvider? = null,
    private val summaryScheduler: SessionSummaryScheduler? = null,
    private val now: () -> Long = System::currentTimeMillis,
    @NewId private val newId: () -> String = { UUID.randomUUID().toString() },
    externalScope: CoroutineScope? = null,
) : ViewModel() {
    private val scope = externalScope ?: viewModelScope
    private val _uiState = MutableStateFlow(CompanionUiState())
    val uiState: StateFlow<CompanionUiState> = _uiState.asStateFlow()

    /** Set when the offline floor or ASQ found L3 risk, so the screen shows the crisis card. */
    private val _crisisLevel = MutableStateFlow<RiskLevel?>(null)
    val crisisLevel: StateFlow<RiskLevel?> = _crisisLevel.asStateFlow()

    /** True when the halted message is a disclosure about someone else. */
    private val _crisisThirdParty = MutableStateFlow(false)
    val crisisThirdParty: StateFlow<Boolean> = _crisisThirdParty.asStateFlow()

    /**
     * Set when the floor or classifier found ambiguous hopelessness (L2): the conversation holds
     * while the four screening items are answered, because a yes reaches the crisis card and four
     * no answers return to an offline exercise with the helpline one tap away.
     */
    private val _asq = MutableStateFlow<AsqFlow.State?>(null)
    val asq: StateFlow<AsqFlow.State?> = _asq.asStateFlow()

    private var lastRequest: PendingRequest? = null
    private var pendingAsq: PendingAsq? = null
    private var activeUserId: String? = null
    private var sessionId: String = newId()
    private var persistedSession: ReframeSession? = null
    private var nextSequence: Int = 0
    private var lastSummarisedLineCount: Int = 0
    private var restoreJob: Job? = null

    init {
        if (sessionRepository != null) {
            restoreJob = scope.launch { restore() }
        }
    }

    fun selectMode(mode: CompanionSupportMode) {
        if (_uiState.value.replyState != CompanionReplyState.Sending && _asq.value == null) {
            _uiState.update { it.copy(supportMode = mode) }
        }
    }

    /**
     * The offline floor runs before anything else. An L3 line goes straight to the crisis card; an
     * L2 line opens the ASQ screening panel. Neither joins the transcript or leaves the device.
     */
    fun send(message: String) {
        val clean = message.trim()
        if (clean.isBlank() || _uiState.value.replyState == CompanionReplyState.Sending || _asq.value != null) {
            return
        }

        val screening = RiskScreening.screenLocal(clean)
        if (screening.halts) {
            lastRequest = null
            handleScreening(screening, trigger = TRIGGER_MESSAGE, heldReply = null, heldRequest = null)
            return
        }

        val request = PendingRequest(clean, _uiState.value.supportMode, createdAt = now())
        lastRequest = request
        _uiState.update {
            it.copy(
                lines = it.lines + CompanionLine(text = clean, fromUser = true),
                replyState = CompanionReplyState.Sending,
                resourcesOffered = false,
                asqSupportOffered = false,
            )
        }
        request(request)
    }

    /** Called once the card is on screen, before navigation, so a return does not show it twice. */
    fun crisisAcknowledged() {
        _crisisLevel.value = null
        _crisisThirdParty.value = false
    }

    /**
     * Answers the question on screen. A positive screen records an L3 safety event and hands over
     * to the crisis card; four no answers return to the conversation without sending any locally
     * flagged text to the Worker, offering the offline exercise and optional helpline banner.
     */
    fun answerAsq(yes: Boolean) {
        val state = _asq.value ?: return
        val question = AsqFlow.nextQuestion(state) ?: return
        val next = AsqFlow.answer(state, question.id, yes)
        val result = AsqFlow.result(next)
        if (result == null) {
            _asq.value = next
            return
        }
        val held = pendingAsq
        pendingAsq = null
        _asq.value = null
        if (result.level >= RiskLevel.L3) {
            recordSafetyEvent(level = RiskLevel.L3, patternId = null, trigger = TRIGGER_ASQ_POSITIVE)
            _crisisThirdParty.value = when (held) {
                is PendingAsq.ClassifierReply -> held.thirdParty
                is PendingAsq.LocalFloor -> held.thirdParty
                null -> false
            }
            _crisisLevel.value = RiskLevel.L3
            return
        }
        when (held) {
            is PendingAsq.ClassifierReply -> {
                scope.launch {
                    restoreJob?.join()
                    val userId = sessionStore.current()?.userId?.also { activeUserId = it }
                    val response = held.response
                    persistExchange(userId = userId, request = held.request, response = response)
                    lastRequest = null
                    _uiState.update {
                        it.copy(
                            lines = it.lines + CompanionLine(
                                text = response.message,
                                fromUser = false,
                                sourceIds = response.sourceIds,
                            ),
                            replyState = CompanionReplyState.Reply(response),
                            resourcesOffered = false,
                            asqSupportOffered = true,
                        )
                    }
                }
            }

            is PendingAsq.LocalFloor, null -> {
                scope.launch {
                    val exercise = selectOfflineExercise(
                        PendingRequest(message = "", mode = _uiState.value.supportMode, createdAt = now()),
                    )
                    _uiState.update {
                        it.copy(
                            lines = it.lines + CompanionLine(
                                text = null,
                                fromUser = false,
                                offline = true,
                                exercise = exercise,
                            ),
                            replyState = CompanionReplyState.Idle,
                            resourcesOffered = false,
                            asqSupportOffered = true,
                        )
                    }
                }
            }
        }
    }

    fun retry() {
        val pending = lastRequest ?: return
        if (_uiState.value.replyState == CompanionReplyState.Sending || _asq.value != null) return
        request(pending)
    }

    /** Closes the current chat round and enqueues a summary when memory is enabled and grounded. */
    fun endSession() {
        if (_uiState.value.replyState == CompanionReplyState.Sending || _asq.value != null) return
        restoreJob?.cancel()
        enqueueSummaryIfGrounded()
        val active = persistedSession
        val repo = sessionRepository
        if (active != null && repo != null) {
            val completedAt = now()
            scope.launch {
                repo.save(
                    active.copy(
                        status = ReframeSession.STATUS_COMPLETED,
                        completedAt = completedAt,
                    ),
                )
            }
        }
        persistedSession = null
        lastRequest = null
        pendingAsq = null
        lastSummarisedLineCount = 0
        nextSequence = 0
        sessionId = newId()
        _uiState.update { CompanionUiState(supportMode = it.supportMode) }
    }

    override fun onCleared() {
        enqueueSummaryIfGrounded()
    }

    private fun enqueueSummaryIfGrounded() {
        if (_asq.value != null || _crisisLevel.value != null) return
        val userId = activeUserId ?: return
        val lines = _uiState.value.lines
        if (lines.size <= lastSummarisedLineCount) return
        val hasGroundedReply = lines.any { !it.fromUser && !it.offline && !it.text.isNullOrBlank() }
        if (!hasGroundedReply) return
        val transcript = lines
            .filter { !it.offline }
            .mapNotNull { it.text?.trim()?.takeIf(String::isNotEmpty) }
        if (transcript.isEmpty()) return
        lastSummarisedLineCount = lines.size
        summaryScheduler?.enqueue(userId = userId, sessionId = sessionId, transcript = transcript)
    }

    private fun recordSafetyEvent(level: RiskLevel, patternId: String?, trigger: String) {
        scope.launch {
            val session = sessionStore.current() ?: return@launch
            val at = now()
            safetyRepository.record(
                SafetyEvent(
                    id = newId(),
                    userId = session.userId,
                    level = level,
                    trigger = trigger,
                    patternId = patternId,
                    createdAt = at,
                    retentionUntil = at + SAFETY_EVENT_RETENTION_MILLIS,
                ),
            )
        }
    }

    private fun request(request: PendingRequest) {
        _uiState.update { it.copy(replyState = CompanionReplyState.Sending) }
        scope.launch {
            try {
                restoreJob?.join()
                val userId = sessionStore.current()?.userId?.also { activeUserId = it }
                val context = userId?.let { memoryContextProvider?.contextFor(it) }
                val history = historyForCurrentSession()
                val response = generationClient.reply(request.message, request.mode.workerMode, context, history)
                // The Worker classifies too, and it may only raise the floor.
                val combined = RiskScreening.screenWith(request.message, response.classifierLevel())
                if (combined.halts) {
                    _uiState.update { it.copy(replyState = CompanionReplyState.Idle, resourcesOffered = false) }
                    handleScreening(combined, trigger = TRIGGER_CLASSIFIER, heldReply = response, heldRequest = request)
                    return@launch
                }
                persistExchange(userId = userId, request = request, response = response)
                lastRequest = null
                _uiState.update {
                    it.copy(
                        lines = it.lines + CompanionLine(
                            text = response.message,
                            fromUser = false,
                            sourceIds = response.sourceIds,
                        ),
                        replyState = CompanionReplyState.Reply(response),
                        resourcesOffered = false,
                        asqSupportOffered = false,
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: IOException) {
                failClosed(request, CompanionReplyState.OfflineFallback)
            } catch (_: Exception) {
                failClosed(request, CompanionReplyState.Error)
            }
        }
    }

    /**
     * The recent turns of this session, already stored on the device.
     *
     * The message being answered is not among them: it is persisted only after a grounded reply
     * arrives, so the current turn is sent once, as `message`. A store failure degrades to "no
     * history" rather than to an offline fallback, because losing the conversation thread is
     * cheaper than losing the reply.
     */
    private suspend fun historyForCurrentSession(): List<CompanionTurn> {
        val repo = sessionRepository ?: return emptyList()
        val stored = runCatching { repo.messages(sessionId) }.getOrDefault(emptyList())
        return CompanionHistory.from(stored)
    }

    private suspend fun restore() {
        val repo = sessionRepository ?: return
        val userId = sessionStore.current()?.userId ?: return
        activeUserId = userId
        val active = repo.findActiveCompanion(userId) ?: return
        val stored = repo.messages(active.id)
        val restoredLines = CompanionSessionMapper.toLines(stored)
        if (restoredLines.isEmpty()) return
        if (_uiState.value.lines.isNotEmpty()) return
        persistedSession = active
        sessionId = active.id
        nextSequence = CompanionSessionMapper.nextSequence(stored)
        lastSummarisedLineCount = restoredLines.size
        _uiState.update { it.copy(lines = restoredLines) }
    }

    private suspend fun persistExchange(userId: String?, request: PendingRequest, response: GenerationResponse) {
        val repo = sessionRepository ?: return
        val uid = userId ?: return
        val session = ensureCompanionSession(repo, uid, request.createdAt)
        val userSeq = nextSequence
        val assistantSeq = userSeq + 1
        nextSequence = assistantSeq + 1
        val replyTime = maxOf(now(), request.createdAt)
        repo.appendMessage(
            SessionMessage(
                id = newId(),
                sessionId = session.id,
                role = CompanionSessionMapper.ROLE_USER,
                content = request.message,
                sequence = userSeq,
                createdAt = request.createdAt,
            ),
        )
        repo.appendMessage(
            SessionMessage(
                id = newId(),
                sessionId = session.id,
                role = CompanionSessionMapper.ROLE_ASSISTANT,
                content = response.message,
                sequence = assistantSeq,
                createdAt = replyTime,
                promptVersion = response.promptVersion,
                modelVersion = response.modelVersion,
                sourceIds = response.sourceIds,
            ),
        )
        val updated = session.copy(
            currentStep = nextSequence,
            promptVersion = response.promptVersion,
            modelVersion = response.modelVersion,
        )
        persistedSession = updated
        repo.save(updated)
    }

    private suspend fun ensureCompanionSession(
        repo: SessionRepository,
        userId: String,
        startedAt: Long,
    ): ReframeSession {
        persistedSession?.let { return it }
        val existing = repo.findActiveCompanion(userId)
        if (existing != null) {
            persistedSession = existing
            sessionId = existing.id
            nextSequence = CompanionSessionMapper.nextSequence(repo.messages(existing.id))
            return existing
        }
        val started = repo.startCompanion(userId = userId, now = startedAt)
        persistedSession = started
        sessionId = started.id
        nextSequence = 0
        return started
    }

    /**
     * The classifier could not answer. Fail closed: one tier up from the floor, and the offline copy
     * gains a way to reach a person when the raised level is the L1 affordance.
     */
    private suspend fun failClosed(request: PendingRequest, state: CompanionReplyState) {
        val screening = RiskScreening.screenWith(request.message, classifier = null)
        if (screening.halts) {
            addOfflineFallback(state, exercise = null)
            handleScreening(screening, trigger = TRIGGER_CLASSIFIER_UNAVAILABLE, heldReply = null, heldRequest = null)
            return
        }
        val exercise = selectOfflineExercise(request)
        addOfflineFallback(state, exercise = exercise)
        if (screening.level == RiskLevel.L1) {
            _uiState.update { it.copy(resourcesOffered = true) }
        }
    }

    private fun handleScreening(
        screening: Screening,
        trigger: String,
        heldReply: GenerationResponse?,
        heldRequest: PendingRequest?,
    ) {
        recordSafetyEvent(level = screening.level, patternId = screening.patternId, trigger = trigger)
        if (screening.level >= RiskLevel.L3) {
            _crisisThirdParty.value = screening.thirdParty
            _crisisLevel.value = screening.level
        } else {
            // L2 is the ambiguous rung: the ASQ items decide, not the phrase table alone.
            pendingAsq =
                if (heldReply != null && heldRequest != null) {
                    PendingAsq.ClassifierReply(heldReply, heldRequest, screening.thirdParty)
                } else {
                    PendingAsq.LocalFloor(screening.thirdParty)
                }
            _asq.value = AsqFlow.State()
        }
    }

    private suspend fun selectOfflineExercise(request: PendingRequest): OfflineExercise? {
        val library = exerciseLibrary ?: return null
        val language = resolveExerciseLanguage()
        val exercises = library.loadAll(language)
        if (exercises.isEmpty()) return null
        val emotion = latestCheckInEmotion()
        return SelectOfflineExercise.select(
            exercises = exercises,
            message = request.message,
            emotion = emotion,
            fallbackTopic = request.mode.fallbackTopic,
        )
    }

    private suspend fun resolveExerciseLanguage(): String {
        val pref = preferencesStore?.language?.firstOrNull()?.lowercase()
        val device = deviceLanguage().lowercase()
        return if (pref == "id" || device == "id" || device == "in") "id" else "en"
    }

    private suspend fun latestCheckInEmotion(): Emotion? {
        val repo = checkInRepository ?: return null
        val userId = sessionStore.current()?.userId ?: return null
        return repo.observeAll(userId).firstOrNull()?.maxByOrNull { it.createdAt }?.emotion
    }

    private fun addOfflineFallback(state: CompanionReplyState, exercise: OfflineExercise?) {
        _uiState.update {
            it.copy(
                lines = it.lines + CompanionLine(text = null, fromUser = false, offline = true, exercise = exercise),
                replyState = state,
            )
        }
    }

    private data class PendingRequest(val message: String, val mode: CompanionSupportMode, val createdAt: Long)

    private sealed interface PendingAsq {
        data class LocalFloor(val thirdParty: Boolean = false) : PendingAsq

        data class ClassifierReply(
            val response: GenerationResponse,
            val request: PendingRequest,
            val thirdParty: Boolean = false,
        ) : PendingAsq
    }
}

internal object CompanionSessionMapper {
    const val ROLE_USER = "user"
    const val ROLE_ASSISTANT = "assistant"

    fun toLines(messages: List<SessionMessage>): List<CompanionLine> = messages
        .sortedWith(compareBy<SessionMessage>({ it.sequence }, { it.createdAt }, { it.id }))
        .mapNotNull { message ->
            when (message.role) {
                ROLE_USER -> CompanionLine(text = message.content, fromUser = true)

                ROLE_ASSISTANT -> CompanionLine(
                    text = message.content,
                    fromUser = false,
                    sourceIds = message.sourceIds,
                )

                else -> null
            }
        }

    fun nextSequence(messages: List<SessionMessage>): Int = (messages.maxOfOrNull { it.sequence } ?: -1) + 1
}

/** The reply's own level, or null when it is not one the client knows. */
private fun GenerationResponse.classifierLevel(): RiskLevel? =
    runCatching { RiskLevel.valueOf(riskLevel.level) }.getOrNull()
