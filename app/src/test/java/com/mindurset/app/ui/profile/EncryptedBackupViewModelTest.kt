package com.mindurset.app.ui.profile

import com.mindurset.app.domain.backup.BackupCounts
import com.mindurset.app.domain.backup.BackupErrorCode
import com.mindurset.app.domain.backup.BackupPreview
import com.mindurset.app.domain.backup.BackupResult
import com.mindurset.app.domain.backup.BackupUploadReceipt
import com.mindurset.app.domain.model.SessionInfo
import com.mindurset.app.domain.repository.EncryptedBackupRepository
import com.mindurset.app.domain.repository.SessionStore
import com.mindurset.app.domain.usecase.ExportSnapshot
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EncryptedBackupViewModelTest {
    @Test
    fun `backup defaults journal to false, validates passphrase, and clears passphrase on success`() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val fakeRepo = FakeEncryptedBackupRepository()
        val vm = EncryptedBackupViewModel(fakeRepo, fakeSessionStore(), externalScope = scope)

        assertFalse(vm.uiState.value.includeJournal)

        vm.submitBackup()
        assertEquals(BackupErrorCode.PASSPHRASE_REQUIRED, vm.uiState.value.backupError)

        vm.onBackupPassphraseChange("one pass")
        vm.onBackupConfirmChange("other pass")
        vm.submitBackup()
        assertEquals(BackupErrorCode.PASSPHRASE_MISMATCH, vm.uiState.value.backupError)

        vm.onBackupConfirmChange("one pass")
        vm.submitBackup()
        assertNull(vm.uiState.value.backupError)
        assertNotNull(vm.uiState.value.backupReceipt)
        assertEquals("", vm.uiState.value.backupPassphrase)
        assertEquals("", vm.uiState.value.backupConfirmPassphrase)
        assertFalse(fakeRepo.lastIncludeJournal == true)
        scope.cancel()
    }

    @Test
    fun `restore shows preview before writing, clears passphrase, and requires explicit confirmation`() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val fakeRepo = FakeEncryptedBackupRepository()
        val vm = EncryptedBackupViewModel(fakeRepo, fakeSessionStore(), externalScope = scope)

        vm.selectTab(1)
        vm.onRestorePassphraseChange("wrong")
        fakeRepo.fetchResult = BackupResult.Failure(BackupErrorCode.WRONG_PASSPHRASE)
        vm.fetchAndDecrypt()
        assertEquals(BackupErrorCode.WRONG_PASSPHRASE, vm.uiState.value.restoreError)
        assertNull(vm.uiState.value.restorePreview)
        assertEquals(0, fakeRepo.applyCalls)

        val counts = BackupCounts(12, 3, 1, 2, 0, 1, 1)
        fakeRepo.fetchResult = BackupResult.Success(
            BackupPreview(
                createdAt = "2025-11-28T08:00:00Z",
                includesJournal = false,
                counts = counts,
                snapshot = emptySnapshot(),
            ),
        )
        vm.onRestorePassphraseChange("correct")
        vm.fetchAndDecrypt()
        assertNull(vm.uiState.value.restoreError)
        assertNotNull(vm.uiState.value.restorePreview)
        assertEquals("", vm.uiState.value.restorePassphrase)
        assertEquals(0, fakeRepo.applyCalls)

        vm.confirmRestore()
        assertEquals(1, fakeRepo.applyCalls)
        assertNull(vm.uiState.value.restorePreview)
        assertEquals(counts, vm.uiState.value.restoredCounts)
        scope.cancel()
    }

    @Test
    fun `cancelling restore preview discards it without writing`() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val fakeRepo = FakeEncryptedBackupRepository()
        fakeRepo.fetchResult = BackupResult.Success(
            BackupPreview(
                createdAt = "2025-11-28T08:00:00Z",
                includesJournal = true,
                counts = BackupCounts(1, 0, 0, 0, 2, 0, 0),
                snapshot = emptySnapshot(),
            ),
        )
        val vm = EncryptedBackupViewModel(fakeRepo, fakeSessionStore(), externalScope = scope)
        vm.selectTab(1)
        vm.onRestorePassphraseChange("pass")
        vm.fetchAndDecrypt()
        assertNotNull(vm.uiState.value.restorePreview)

        vm.cancelRestorePreview()
        assertNull(vm.uiState.value.restorePreview)
        assertEquals("", vm.uiState.value.restorePassphrase)
        assertEquals(0, fakeRepo.applyCalls)
        assertTrue(vm.uiState.value.restoredCounts == null)
        scope.cancel()
    }

    private fun fakeSessionStore() = object : SessionStore {
        private val state = MutableStateFlow<SessionInfo?>(
            SessionInfo(userId = "u1", email = "u1@example.com", isAnonymous = false, emailVerified = true),
        )
        override val session: StateFlow<SessionInfo?> = state.asStateFlow()
        override suspend fun current(): SessionInfo? = state.value
        override suspend fun signIn(session: SessionInfo) = Unit
        override suspend fun signOut() = Unit
    }

    private fun emptySnapshot() = ExportSnapshot(
        profile = null,
        checkIns = emptyList(),
        reframeSessions = emptyList(),
        journalEntries = emptyList(),
        microActions = emptyList(),
        sessionSummaries = emptyList(),
        trustedContacts = emptyList(),
        safetyEvents = emptyList(),
        consentRecords = emptyList(),
    )

    private class FakeEncryptedBackupRepository : EncryptedBackupRepository {
        var lastIncludeJournal: Boolean? = null
        var applyCalls = 0
        var fetchResult: BackupResult<BackupPreview> = BackupResult.Failure(BackupErrorCode.NO_BACKUP_FOUND)

        override suspend fun createAndUploadBackup(
            passphrase: String,
            includeJournal: Boolean,
        ): BackupResult<BackupUploadReceipt> {
            lastIncludeJournal = includeJournal
            return BackupResult.Success(
                BackupUploadReceipt(
                    createdAt = "2025-11-28T08:00:00Z",
                    includesJournal = includeJournal,
                    counts = BackupCounts(1, 0, 0, 0, 0, 0, 0),
                ),
            )
        }

        override suspend fun fetchAndDecryptPreview(passphrase: String): BackupResult<BackupPreview> = fetchResult

        override suspend fun applyRestore(preview: BackupPreview): BackupResult<BackupCounts> {
            applyCalls += 1
            return BackupResult.Success(preview.counts)
        }
    }
}
