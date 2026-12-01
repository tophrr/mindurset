package com.mindurset.app.ui.safety

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mindurset.app.di.NewId
import com.mindurset.app.domain.model.OutreachEntryPoint
import com.mindurset.app.domain.model.RiskLevel
import com.mindurset.app.domain.model.SafetyEvent
import com.mindurset.app.domain.model.TrustedContact
import com.mindurset.app.domain.repository.SafetyRepository
import com.mindurset.app.domain.repository.SessionStore
import com.mindurset.app.domain.repository.TrustedContactRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID
import javax.inject.Inject

/**
 * State for the trusted-contact sheet, shared between the crisis card (S-91) and everyday
 * outreach from Home or a completed Reframe session (UC-14). Nothing here talks to the network.
 */
data class TrustedContactState(
    val contact: TrustedContact? = null,
    val name: String = "",
    val phone: String = "",
    val editing: Boolean = false,
    val invalid: Boolean = false,
    val draftMessage: String = "",
    val outreachOpen: Boolean = false,
    val entryPoint: OutreachEntryPoint? = null,
    val copied: Boolean = false,
    val shareUnavailable: Boolean = false,
) {
    val hasContact: Boolean get() = contact != null
    val canSendOutreach: Boolean get() = contact != null && draftMessage.isNotBlank()
}

@HiltViewModel
class CrisisContactViewModel
@Inject
constructor(
    private val repository: TrustedContactRepository,
    private val sessionStore: SessionStore,
    private val safetyRepository: SafetyRepository? = null,
    private val now: () -> Long = System::currentTimeMillis,
    @NewId private val newId: () -> String = { UUID.randomUUID().toString() },
    externalScope: CoroutineScope? = null,
) : ViewModel() {
    private val scope: CoroutineScope = externalScope ?: viewModelScope
    private val _state = MutableStateFlow(TrustedContactState())
    val state: StateFlow<TrustedContactState> = _state.asStateFlow()

    init {
        scope.launch {
            val userId = sessionStore.current()?.userId ?: return@launch
            repository.observe(userId).collect { contacts ->
                val first = contacts.firstOrNull()
                _state.update {
                    it.copy(
                        contact = first,
                        name = if (it.editing) it.name else first?.name.orEmpty(),
                        phone = if (it.editing) it.phone else first?.phone.orEmpty(),
                    )
                }
            }
        }
    }

    fun startEditing() {
        _state.update {
            it.copy(editing = true, name = it.contact?.name.orEmpty(), phone = it.contact?.phone.orEmpty())
        }
    }

    fun cancelEditing() {
        _state.update { it.copy(editing = false, invalid = false) }
    }

    fun onNameChange(value: String) {
        _state.update { it.copy(name = value, invalid = false) }
    }

    fun onPhoneChange(value: String) {
        _state.update { it.copy(phone = value, invalid = false) }
    }

    /**
     * Opens the everyday outreach sheet (UC-14), prefilling [defaultMessage] and recording one
     * non-crisis [SafetyEvent] per invocation with the entry point and timestamp only.
     */
    fun openOutreach(entryPoint: OutreachEntryPoint, defaultMessage: String) {
        if (_state.value.outreachOpen) return
        _state.update {
            it.copy(
                outreachOpen = true,
                entryPoint = entryPoint,
                draftMessage = defaultMessage,
                copied = false,
                shareUnavailable = false,
            )
        }
        val repo = safetyRepository ?: return
        scope.launch {
            val userId = sessionStore.current()?.userId ?: return@launch
            val at = now()
            repo.record(
                SafetyEvent(
                    id = newId(),
                    userId = userId,
                    level = RiskLevel.L0,
                    trigger = entryPoint.trigger,
                    patternId = null,
                    createdAt = at,
                    retentionUntil = at + SafetyEvent.DEFAULT_RETENTION_MILLIS,
                ),
            )
        }
    }

    fun dismissOutreach() {
        _state.update {
            it.copy(
                outreachOpen = false,
                editing = false,
                invalid = false,
                copied = false,
                shareUnavailable = false,
            )
        }
    }

    fun onDraftMessageChange(value: String) {
        _state.update { it.copy(draftMessage = value, copied = false, shareUnavailable = false) }
    }

    /** Exact text shown on screen, or null when blank. */
    fun sharePayload(): String? = _state.value.draftMessage.takeIf { it.isNotBlank() }

    /** Clipboard fallback always carries the exact same text as the share sheet. */
    fun copyPayload(): String? = sharePayload()

    fun onCopied() {
        _state.update { it.copy(copied = true, shareUnavailable = false) }
    }

    fun onShareFailed() {
        _state.update { it.copy(shareUnavailable = true, copied = false) }
    }

    /**
     * Saves the contact under the current person. A blank name or a number with fewer than four digits
     * is refused rather than stored: a contact that cannot be dialled is worse than none on this card.
     */
    fun save() {
        val current = _state.value
        val name = current.name.trim()
        val phone = current.phone.trim()
        val digits = phone.count { it.isDigit() }
        if (name.isEmpty() || digits < MIN_PHONE_DIGITS) {
            _state.update { it.copy(invalid = true) }
            return
        }
        scope.launch {
            val userId = sessionStore.current()?.userId ?: return@launch
            repository.upsert(
                TrustedContact(
                    id = current.contact?.id ?: newId(),
                    userId = userId,
                    name = name,
                    phone = phone,
                    relationship = current.contact?.relationship,
                    createdAt = current.contact?.createdAt ?: now(),
                ),
            )
            _state.update { it.copy(editing = false, invalid = false) }
        }
    }

    companion object {
        const val MIN_PHONE_DIGITS = 4
    }
}
