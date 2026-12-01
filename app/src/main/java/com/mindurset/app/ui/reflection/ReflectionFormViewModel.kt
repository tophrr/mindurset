package com.mindurset.app.ui.reflection

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mindurset.app.domain.model.JournalDraft
import com.mindurset.app.domain.model.JournalEntry
import com.mindurset.app.domain.model.RiskLevel
import com.mindurset.app.domain.model.SafetyEvent
import com.mindurset.app.domain.repository.JournalDraftRepository
import com.mindurset.app.domain.repository.JournalRepository
import com.mindurset.app.domain.repository.SafetyRepository
import com.mindurset.app.domain.repository.SessionStore
import com.mindurset.app.domain.usecase.ValidateReflection
import com.mindurset.app.safety.AsqFlow
import com.mindurset.app.safety.RiskScreening
import com.mindurset.app.ui.common.DraftDebouncer
import com.mindurset.app.ui.navigation.Routes
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID
import javax.inject.Inject

private const val SAFETY_EVENT_RETENTION_MILLIS = 30L * 24 * 60 * 60 * 1000

data class ReflectionFormUiState(
    val crisisLevel: RiskLevel? = null,
    val crisisThirdParty: Boolean = false,
    /**
     * Set when the floor found ambiguous hopelessness (L2): the entry is held back until the four
     * screening items are answered, because a yes moves it to the crisis card and a no lets it save.
     */
    val asq: AsqFlow.State? = null,
    val challenge: String = "",
    val reframe: String = "",
    val gratitude: String = "",
    val challengeTouched: Boolean = false,
    val reframeTouched: Boolean = false,
    val gratitudeTouched: Boolean = false,
    val isLoading: Boolean = false,
    val notFound: Boolean = false,
    val isSaving: Boolean = false,
) {
    val validation: ValidateReflection.Result
        get() = ValidateReflection.validate(challenge, reframe, gratitude)

    val isValid: Boolean
        get() = validation.isValid
}

/**
 * Holds the create/edit form state. Living in a ViewModel means the text
 * survives rotation (requirement) instead of being lost with `remember`.
 */
@HiltViewModel
class ReflectionFormViewModel
@Inject
constructor(
    savedStateHandle: SavedStateHandle,
    private val journalRepository: JournalRepository,
    private val sessionStore: SessionStore,
    private val safetyRepository: SafetyRepository,
    private val draftStore: JournalDraftRepository,
    private val clock: () -> Long = System::currentTimeMillis,
    externalScope: CoroutineScope? = null,
) : ViewModel() {
    private val entryId: String? = savedStateHandle.get<String>(Routes.ARG_ENTRY_ID)
    private val scope: CoroutineScope = externalScope ?: viewModelScope
    private val draftDebouncer = DraftDebouncer(scope, DRAFT_DEBOUNCE_MILLIS)
    val isEdit: Boolean = entryId != null

    private val _uiState = MutableStateFlow(ReflectionFormUiState(isLoading = isEdit))
    val uiState: StateFlow<ReflectionFormUiState> = _uiState.asStateFlow()

    private var original: JournalEntry? = null
    private var pending: PendingEntry? = null

    /** Called when Save is pressed on an invalid form, so every field error becomes visible. */
    fun markAllTouched() {
        _uiState.update { it.copy(challengeTouched = true, reframeTouched = true, gratitudeTouched = true) }
    }

    init {
        if (entryId != null) {
            load(entryId)
        } else {
            restoreNewEntryDraft()
        }
    }

    private fun restoreNewEntryDraft() {
        scope.launch {
            val draft = draftStore.load(entryId = null, nowMillis = clock())
            if (draft != null && draftDebouncer.canRestore()) {
                _uiState.update {
                    it.copy(
                        challenge = draft.challenge,
                        reframe = draft.reframe,
                        gratitude = draft.gratitude,
                    )
                }
            }
        }
    }

    private fun load(id: String) {
        scope.launch {
            val entry = journalRepository.observeById(id).first()
            if (entry == null) {
                _uiState.update { it.copy(notFound = true) }
                draftStore.clear(id)
            } else {
                original = entry
                val draft = draftStore.load(entryId = id, nowMillis = clock())
                if (draftDebouncer.canRestore()) {
                    if (draft != null) {
                        _uiState.update {
                            it.copy(
                                challenge = draft.challenge,
                                reframe = draft.reframe,
                                gratitude = draft.gratitude,
                            )
                        }
                    } else {
                        _uiState.update {
                            it.copy(
                                challenge = entry.challenge,
                                reframe = entry.reframe,
                                gratitude = entry.gratitude,
                            )
                        }
                    }
                }
            }
            _uiState.update { it.copy(isLoading = false) }
        }
    }

    fun onChallengeChange(value: String) {
        _uiState.update { it.copy(challengeTouched = true) }
        if (_uiState.value.challenge == value) return
        _uiState.update { it.copy(challenge = value) }
        onDraftChanged()
    }

    fun onReframeChange(value: String) {
        _uiState.update { it.copy(reframeTouched = true) }
        if (_uiState.value.reframe == value) return
        _uiState.update { it.copy(reframe = value) }
        onDraftChanged()
    }

    fun onGratitudeChange(value: String) {
        _uiState.update { it.copy(gratitudeTouched = true) }
        if (_uiState.value.gratitude == value) return
        _uiState.update { it.copy(gratitude = value) }
        onDraftChanged()
    }

    private fun onDraftChanged() {
        draftDebouncer.schedule {
            val state = _uiState.value
            val matchesOriginal =
                original?.let {
                    it.challenge == state.challenge && it.reframe == state.reframe &&
                        it.gratitude == state.gratitude
                } ?: (state.challenge.isEmpty() && state.reframe.isEmpty() && state.gratitude.isEmpty())
            if (matchesOriginal) {
                draftStore.clear(entryId)
            } else {
                draftStore.save(
                    JournalDraft(
                        entryId = entryId,
                        challenge = state.challenge,
                        reframe = state.reframe,
                        gratitude = state.gratitude,
                        updatedAtMillis = clock(),
                    ),
                )
            }
        }
    }

    private suspend fun clearDraft() {
        draftDebouncer.clear { draftStore.clear(entryId) }
    }

    /** Inserts (new UUID) or updates the row, then calls [onSaved]. */
    fun save(onSaved: () -> Unit) {
        _uiState.update { it.copy(challengeTouched = true, reframeTouched = true, gratitudeTouched = true) }
        val current = _uiState.value
        if (!current.isValid || current.isSaving) return
        _uiState.update { it.copy(isSaving = true) }
        scope.launch {
            val session = sessionStore.current()
            if (session == null) {
                _uiState.update { it.copy(isSaving = false) }
                return@launch
            }
            val state = _uiState.value
            val now = System.currentTimeMillis()
            val previous = original
            val entry =
                JournalEntry(
                    id = previous?.id ?: UUID.randomUUID().toString(),
                    userId = previous?.userId ?: session.userId,
                    challenge = state.challenge.trim(),
                    reframe = state.reframe.trim(),
                    gratitude = state.gratitude.trim(),
                    createdAt = previous?.createdAt ?: now,
                    updatedAt = now,
                )
            // Screen before the row exists, for the same reason as the check-in: a halted entry must
            // not be stored with its text.
            val screening =
                RiskScreening.screenLocal(
                    listOf(entry.challenge, entry.reframe, entry.gratitude).joinToString(" "),
                )
            if (screening.halts) {
                val at = clock()
                safetyRepository.record(
                    SafetyEvent(
                        id = UUID.randomUUID().toString(),
                        userId = entry.userId,
                        level = screening.level,
                        trigger = TRIGGER_JOURNAL_ENTRY,
                        patternId = screening.patternId,
                        createdAt = at,
                        retentionUntil = at + SAFETY_EVENT_RETENTION_MILLIS,
                    ),
                )
                _uiState.update { it.copy(isSaving = false) }
                if (screening.level >= RiskLevel.L3) {
                    _uiState.update {
                        it.copy(crisisThirdParty = screening.thirdParty, crisisLevel = screening.level)
                    }
                } else {
                    // L2 is the ambiguous rung: the ASQ items decide, not the phrase table alone.
                    // The entry, new or edited, is held in memory and never reaches Room here.
                    pending = PendingEntry(entry = entry, thirdParty = screening.thirdParty, onSaved = onSaved)
                    _uiState.update { it.copy(asq = AsqFlow.State()) }
                }
                return@launch
            }
            journalRepository.upsert(entry)
            clearDraft()
            _uiState.update { it.copy(isSaving = false) }
            onSaved()
        }
    }

    /**
     * Answers the question on screen. A negative screen saves the entry that was held back; a
     * positive one records an L3 safety event and hands over to the crisis card.
     */
    fun answerAsq(yes: Boolean) {
        val state = _uiState.value.asq ?: return
        val question = AsqFlow.nextQuestion(state) ?: return
        val next = AsqFlow.answer(state, question.id, yes)
        val result = AsqFlow.result(next)
        if (result == null) {
            _uiState.update { it.copy(asq = next) }
            return
        }
        val held = pending
        pending = null
        _uiState.update { it.copy(asq = null, isSaving = true) }
        scope.launch {
            if (held == null) {
                _uiState.update { it.copy(isSaving = false) }
                return@launch
            }
            if (result.level >= RiskLevel.L3) {
                val at = clock()
                safetyRepository.record(
                    SafetyEvent(
                        id = UUID.randomUUID().toString(),
                        userId = held.entry.userId,
                        level = RiskLevel.L3,
                        trigger = TRIGGER_ASQ_POSITIVE,
                        patternId = null,
                        createdAt = at,
                        retentionUntil = at + SAFETY_EVENT_RETENTION_MILLIS,
                    ),
                )
                _uiState.update {
                    it.copy(isSaving = false, crisisThirdParty = held.thirdParty, crisisLevel = RiskLevel.L3)
                }
                return@launch
            }
            journalRepository.upsert(held.entry)
            clearDraft()
            _uiState.update { it.copy(isSaving = false) }
            held.onSaved()
        }
    }

    /** Clears the flag after the crisis card was shown, so it does not repeat. */
    fun acknowledgeCrisis() {
        _uiState.update { it.copy(crisisLevel = null, crisisThirdParty = false) }
    }

    /** The entry and the callback that the ASQ step holds while it asks its questions. */
    private data class PendingEntry(val entry: JournalEntry, val thirdParty: Boolean = false, val onSaved: () -> Unit)

    companion object {
        const val DRAFT_DEBOUNCE_MILLIS = DraftDebouncer.DEFAULT_DEBOUNCE_MILLIS
        private const val TRIGGER_JOURNAL_ENTRY = "journal_entry"
        private const val TRIGGER_ASQ_POSITIVE = "asq_positive"
    }
}
