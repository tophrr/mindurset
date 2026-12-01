package com.mindurset.app.ui.home.checkin

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mindurset.app.di.NewId
import com.mindurset.app.domain.model.CheckIn
import com.mindurset.app.domain.model.CheckInDraft
import com.mindurset.app.domain.model.ConsentPolicy
import com.mindurset.app.domain.model.Emotion
import com.mindurset.app.domain.model.RiskLevel
import com.mindurset.app.domain.model.SafetyEvent
import com.mindurset.app.domain.repository.CheckInDraftRepository
import com.mindurset.app.domain.repository.CheckInRepository
import com.mindurset.app.domain.repository.ConsentRepository
import com.mindurset.app.domain.repository.SafetyRepository
import com.mindurset.app.domain.repository.SessionStore
import com.mindurset.app.domain.usecase.EvaluateTriage
import com.mindurset.app.safety.AsqFlow
import com.mindurset.app.safety.RiskScreening
import com.mindurset.app.ui.common.DraftDebouncer
import com.mindurset.app.ui.navigation.Routes
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.UUID
import javax.inject.Inject

/**
 * Holds the in-progress check-in. Because the selection, intensity and note live in
 * the ViewModel (not `remember`), they survive configuration changes such as
 * rotation. Saving writes one [CheckIn] to Room through the repository.
 */
@HiltViewModel
class CheckInViewModel
@Inject
constructor(
    private val checkInRepository: CheckInRepository,
    private val sessionStore: SessionStore,
    private val safetyRepository: SafetyRepository,
    private val consentRepository: ConsentRepository,
    private val draftStore: CheckInDraftRepository,
    savedStateHandle: SavedStateHandle,
    private val clock: () -> Long = System::currentTimeMillis,
    @NewId private val newId: () -> String = { UUID.randomUUID().toString() },
    externalScope: CoroutineScope? = null,
) : ViewModel() {
    /** Emotion already picked on the home card, so the form opens pre-filled. */
    private val initialEmotion: Emotion? =
        savedStateHandle.get<String>(Routes.ARG_EMOTION)?.let { name ->
            Emotion.entries.firstOrNull { it.name == name }
        }
    private val scope: CoroutineScope = externalScope ?: viewModelScope
    private val _emotion = MutableStateFlow(initialEmotion)
    val emotion: StateFlow<Emotion?> = _emotion.asStateFlow()

    private val _intensity = MutableStateFlow(DEFAULT_INTENSITY)
    val intensity: StateFlow<Int> = _intensity.asStateFlow()

    private val _note = MutableStateFlow("")
    val note: StateFlow<String> = _note.asStateFlow()

    private val _saving = MutableStateFlow(false)
    val saving: StateFlow<Boolean> = _saving.asStateFlow()

    private val _offerReframe = MutableStateFlow(false)

    /** True when the triage rule wants to follow this check-in with a reframe. */
    val offerReframe: StateFlow<Boolean> = _offerReframe.asStateFlow()

    private val _crisisLevel = MutableStateFlow<RiskLevel?>(null)

    /** Set when the offline floor found risk in the note, so the screen shows the crisis card. */
    val crisisLevel: StateFlow<RiskLevel?> = _crisisLevel.asStateFlow()

    private val _crisisThirdParty = MutableStateFlow(false)

    /** True when the halted note is a disclosure about someone else. */
    val crisisThirdParty: StateFlow<Boolean> = _crisisThirdParty.asStateFlow()

    private val _asq = MutableStateFlow<AsqFlow.State?>(null)

    /**
     * Set when the note reached L2: the check-in is held back until the four screening items are
     * answered, because a yes moves it to the crisis card and a no lets it save.
     */
    val asq: StateFlow<AsqFlow.State?> = _asq.asStateFlow()

    private var pending: PendingCheckIn? = null

    private val _needsConsent = MutableStateFlow(false)

    /** Set when a save was refused because no consent row exists for this person. */
    val needsConsent: StateFlow<Boolean> = _needsConsent.asStateFlow()

    private val draftDebouncer = DraftDebouncer(scope, DRAFT_DEBOUNCE_MILLIS)

    init {
        scope.launch {
            val draft = draftStore.load(clock())
            if (draft != null && draftDebouncer.canRestore()) {
                _emotion.value = draft.emotion ?: initialEmotion
                _intensity.value = draft.intensity.coerceIn(MIN_INTENSITY, MAX_INTENSITY)
                _note.value = draft.note
            }
        }
    }

    fun dismissConsentPrompt() {
        _needsConsent.value = false
    }

    fun selectEmotion(emotion: Emotion) {
        if (_emotion.value == emotion) return
        _emotion.value = emotion
        onDraftChanged()
    }

    fun setIntensity(value: Int) {
        val clamped = value.coerceIn(MIN_INTENSITY, MAX_INTENSITY)
        if (_intensity.value == clamped) return
        _intensity.value = clamped
        onDraftChanged()
    }

    fun setNote(value: String) {
        if (_note.value == value) return
        _note.value = value
        onDraftChanged()
    }

    private fun onDraftChanged() {
        draftDebouncer.schedule {
            val currentEmotion = _emotion.value
            val currentIntensity = _intensity.value
            val currentNote = _note.value
            if (currentEmotion == null && currentIntensity == DEFAULT_INTENSITY && currentNote.isEmpty()) {
                draftStore.clear()
            } else {
                draftStore.save(
                    CheckInDraft(
                        emotion = currentEmotion,
                        intensity = currentIntensity,
                        note = currentNote,
                        updatedAtMillis = clock(),
                    ),
                )
            }
        }
    }

    private suspend fun clearDraft() {
        draftDebouncer.clear { draftStore.clear() }
    }

    /** Inserts the check-in for the signed-in user, then runs [onSaved] on the main thread. */
    fun save(onSaved: () -> Unit) {
        val selected = _emotion.value ?: return
        if (_saving.value) return
        _saving.value = true
        scope.launch {
            val userId = sessionStore.current()?.userId
            if (userId != null) {
                val consent = consentRepository.find(userId, ConsentPolicy.KIND)
                if (consent == null || consent.revokedAt != null) {
                    _saving.value = false
                    _needsConsent.value = true
                    return@launch
                }
                val noteText = _note.value.trim()
                // Screen before the row exists: a note that halts the flow must not reach Room,
                // otherwise the check-in is stored unmonitored, note text and all.
                val screening = RiskScreening.screenLocal(noteText)
                if (screening.halts) {
                    val at = clock()
                    safetyRepository.record(
                        SafetyEvent(
                            id = newId(),
                            userId = userId,
                            level = screening.level,
                            trigger = TRIGGER_CHECK_IN_NOTE,
                            patternId = screening.patternId,
                            createdAt = at,
                            retentionUntil = at + SAFETY_EVENT_RETENTION_MILLIS,
                        ),
                    )
                    _saving.value = false
                    if (screening.level >= RiskLevel.L3) {
                        _crisisThirdParty.value = screening.thirdParty
                        _crisisLevel.value = screening.level
                    } else {
                        // L2 is the ambiguous rung: the ASQ items decide, not the phrase table alone.
                        pending = PendingCheckIn(
                            id = newId(),
                            userId = userId,
                            emotion = selected,
                            intensity = _intensity.value,
                            note = noteText.ifBlank { null },
                            createdAt = clock(),
                            thirdParty = screening.thirdParty,
                            onSaved = onSaved,
                        )
                        _asq.value = AsqFlow.State()
                    }
                    return@launch
                }
                checkInRepository.insert(
                    CheckIn(
                        id = newId(),
                        userId = userId,
                        emotion = selected,
                        intensity = _intensity.value,
                        note = noteText.ifBlank { null },
                        createdAt = clock(),
                    ),
                )
                clearDraft()
            }
            _saving.value = false
            val offer =
                EvaluateTriage.evaluate(selected, _intensity.value) == EvaluateTriage.Offer.Reframe
            _offerReframe.value = offer
            if (!offer) onSaved()
        }
    }

    /** The user declined the offer, so the screen leaves as it always did. */
    fun skipOffer(onDone: () -> Unit) {
        _offerReframe.value = false
        onDone()
    }

    /** Called when the crisis card has been acknowledged, so it is not shown twice. */
    fun acknowledgeCrisis() {
        _crisisLevel.value = null
        _crisisThirdParty.value = false
    }

    /**
     * Answers the question on screen. A negative screen saves the check-in that was held back; a
     * positive one records an L3 safety event and hands over to the crisis card.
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
        val held = pending
        pending = null
        _asq.value = null
        _saving.value = true
        scope.launch {
            if (held == null) {
                _saving.value = false
                return@launch
            }
            if (result.level >= RiskLevel.L3) {
                val at = clock()
                safetyRepository.record(
                    SafetyEvent(
                        id = newId(),
                        userId = held.userId,
                        level = RiskLevel.L3,
                        trigger = TRIGGER_ASQ_POSITIVE,
                        patternId = null,
                        createdAt = at,
                        retentionUntil = at + SAFETY_EVENT_RETENTION_MILLIS,
                    ),
                )
                _saving.value = false
                _crisisThirdParty.value = held.thirdParty
                _crisisLevel.value = RiskLevel.L3
                return@launch
            }
            checkInRepository.insert(held.toCheckIn())
            clearDraft()
            _saving.value = false
            val offer =
                EvaluateTriage.evaluate(held.emotion, held.intensity) == EvaluateTriage.Offer.Reframe
            _offerReframe.value = offer
            if (!offer) held.onSaved()
        }
    }

    /** The check-in and the callback that the ASQ step holds while it asks its questions. */
    private data class PendingCheckIn(
        val id: String,
        val userId: String,
        val emotion: Emotion,
        val intensity: Int,
        val note: String?,
        val createdAt: Long,
        val thirdParty: Boolean = false,
        val onSaved: () -> Unit,
    ) {
        fun toCheckIn() = CheckIn(
            id = id,
            userId = userId,
            emotion = emotion,
            intensity = intensity,
            note = note,
            createdAt = createdAt,
        )
    }

    companion object {
        const val MIN_INTENSITY = CheckInDraft.MIN_INTENSITY
        const val MAX_INTENSITY = CheckInDraft.MAX_INTENSITY
        const val DRAFT_DEBOUNCE_MILLIS = DraftDebouncer.DEFAULT_DEBOUNCE_MILLIS
        private const val DEFAULT_INTENSITY = CheckInDraft.DEFAULT_INTENSITY
        private const val TRIGGER_CHECK_IN_NOTE = "checkin_note"
        private const val TRIGGER_ASQ_POSITIVE = "asq_positive"

        /** Safety events are kept for thirty days, then pruned by the data policy. */
        private const val SAFETY_EVENT_RETENTION_MILLIS = 30L * 24 * 60 * 60 * 1000
    }
}
