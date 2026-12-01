package com.mindurset.app.ui.profile

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mindurset.app.domain.backup.BackupCounts
import com.mindurset.app.domain.backup.BackupErrorCode
import com.mindurset.app.domain.backup.BackupPreview
import com.mindurset.app.domain.backup.BackupResult
import com.mindurset.app.domain.backup.BackupUploadReceipt
import com.mindurset.app.domain.repository.EncryptedBackupRepository
import com.mindurset.app.domain.repository.SessionStore
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class EncryptedBackupUiState(
    val selectedTab: Int = 0,
    val hasSession: Boolean = false,
    val isAnonymous: Boolean = false,
    val isLocalFallback: Boolean = false,
    val backupPassphrase: String = "",
    val backupConfirmPassphrase: String = "",
    val includeJournal: Boolean = false,
    val backingUp: Boolean = false,
    val backupError: BackupErrorCode? = null,
    val backupReceipt: BackupUploadReceipt? = null,
    val restorePassphrase: String = "",
    val fetchingRestore: Boolean = false,
    val applyingRestore: Boolean = false,
    val restoreError: BackupErrorCode? = null,
    val restorePreview: BackupPreview? = null,
    val restoredCounts: BackupCounts? = null,
) {
    val isBusy: Boolean
        get() = backingUp || fetchingRestore || applyingRestore
}

/**
 * Coordinates client-side encrypted backup upload and confirmed non-destructive restore.
 * Passphrases stay strictly in transient in-memory state and are cleared once used.
 */
@HiltViewModel
class EncryptedBackupViewModel
@Inject
constructor(
    private val backupRepository: EncryptedBackupRepository,
    private val sessionStore: SessionStore,
    externalScope: CoroutineScope? = null,
) : ViewModel() {
    private val scope: CoroutineScope = externalScope ?: viewModelScope
    private val _uiState = MutableStateFlow(EncryptedBackupUiState())
    val uiState: StateFlow<EncryptedBackupUiState> = _uiState.asStateFlow()

    init {
        scope.launch {
            sessionStore.session.collect { session ->
                _uiState.update {
                    it.copy(
                        hasSession = session != null,
                        isAnonymous = session?.isAnonymous == true,
                        isLocalFallback = session?.isLocalFallback == true,
                    )
                }
            }
        }
    }

    fun selectTab(index: Int) {
        if (_uiState.value.isBusy) return
        if (index != 0 && index != 1) return
        _uiState.update { it.copy(selectedTab = index) }
    }

    fun onBackupPassphraseChange(value: String) {
        _uiState.update {
            it.copy(backupPassphrase = value, backupError = null, backupReceipt = null)
        }
    }

    fun onBackupConfirmChange(value: String) {
        _uiState.update {
            it.copy(backupConfirmPassphrase = value, backupError = null, backupReceipt = null)
        }
    }

    fun onIncludeJournalChange(checked: Boolean) {
        _uiState.update { it.copy(includeJournal = checked, backupError = null, backupReceipt = null) }
    }

    fun submitBackup() {
        val current = _uiState.value
        if (current.isBusy) return
        if (current.backupPassphrase.isBlank()) {
            _uiState.update { it.copy(backupError = BackupErrorCode.PASSPHRASE_REQUIRED) }
            return
        }
        if (current.backupPassphrase != current.backupConfirmPassphrase) {
            _uiState.update { it.copy(backupError = BackupErrorCode.PASSPHRASE_MISMATCH) }
            return
        }

        val passphrase = current.backupPassphrase
        val includeJournal = current.includeJournal
        _uiState.update { it.copy(backingUp = true, backupError = null, backupReceipt = null) }
        scope.launch {
            when (val result = backupRepository.createAndUploadBackup(passphrase, includeJournal)) {
                is BackupResult.Success -> {
                    _uiState.update {
                        it.copy(
                            backingUp = false,
                            backupPassphrase = "",
                            backupConfirmPassphrase = "",
                            backupError = null,
                            backupReceipt = result.value,
                        )
                    }
                }

                is BackupResult.Failure -> {
                    _uiState.update {
                        it.copy(
                            backingUp = false,
                            backupError = result.code,
                            backupReceipt = null,
                        )
                    }
                }
            }
        }
    }

    fun onRestorePassphraseChange(value: String) {
        _uiState.update {
            it.copy(restorePassphrase = value, restoreError = null, restoredCounts = null)
        }
    }

    fun fetchAndDecrypt() {
        val current = _uiState.value
        if (current.isBusy) return
        if (current.restorePassphrase.isBlank()) {
            _uiState.update { it.copy(restoreError = BackupErrorCode.PASSPHRASE_REQUIRED) }
            return
        }

        val passphrase = current.restorePassphrase
        _uiState.update {
            it.copy(
                fetchingRestore = true,
                restoreError = null,
                restorePreview = null,
                restoredCounts = null,
            )
        }
        scope.launch {
            when (val result = backupRepository.fetchAndDecryptPreview(passphrase)) {
                is BackupResult.Success -> {
                    _uiState.update {
                        it.copy(
                            fetchingRestore = false,
                            restorePassphrase = "",
                            restoreError = null,
                            restorePreview = result.value,
                        )
                    }
                }

                is BackupResult.Failure -> {
                    _uiState.update {
                        it.copy(
                            fetchingRestore = false,
                            restoreError = result.code,
                            restorePreview = null,
                        )
                    }
                }
            }
        }
    }

    fun confirmRestore() {
        val current = _uiState.value
        val preview = current.restorePreview ?: return
        if (current.isBusy) return
        _uiState.update { it.copy(applyingRestore = true, restoreError = null) }
        scope.launch {
            when (val result = backupRepository.applyRestore(preview)) {
                is BackupResult.Success -> {
                    _uiState.update {
                        it.copy(
                            applyingRestore = false,
                            restorePassphrase = "",
                            restorePreview = null,
                            restoredCounts = result.value,
                        )
                    }
                }

                is BackupResult.Failure -> {
                    _uiState.update {
                        it.copy(
                            applyingRestore = false,
                            restoreError = result.code,
                        )
                    }
                }
            }
        }
    }

    fun cancelRestorePreview() {
        if (_uiState.value.isBusy) return
        _uiState.update {
            it.copy(
                restorePassphrase = "",
                restorePreview = null,
                restoreError = null,
            )
        }
    }

    override fun onCleared() {
        _uiState.update {
            it.copy(
                backupPassphrase = "",
                backupConfirmPassphrase = "",
                restorePassphrase = "",
            )
        }
        super.onCleared()
    }
}
