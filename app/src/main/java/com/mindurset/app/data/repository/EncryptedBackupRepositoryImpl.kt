package com.mindurset.app.data.repository

import com.mindurset.app.domain.backup.BackupCodec
import com.mindurset.app.domain.backup.BackupCounts
import com.mindurset.app.domain.backup.BackupCrypto
import com.mindurset.app.domain.backup.BackupEnvelope
import com.mindurset.app.domain.backup.BackupErrorCode
import com.mindurset.app.domain.backup.BackupPreview
import com.mindurset.app.domain.backup.BackupResult
import com.mindurset.app.domain.backup.BackupUploadReceipt
import com.mindurset.app.domain.repository.BackupLocalStore
import com.mindurset.app.domain.repository.EncryptedBackupRepository
import com.mindurset.app.domain.repository.SessionStore
import com.mindurset.app.domain.usecase.ExportLocalData
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Coordinates client-side encryption, 900 KiB pre-upload size guarding, Firestore envelope
 * transfer, and atomic non-destructive local merge on restore.
 */
class EncryptedBackupRepositoryImpl(
    private val gateway: FirestoreBackupGateway,
    private val exportLocalData: ExportLocalData,
    private val localStore: BackupLocalStore,
    private val sessionStore: SessionStore,
    private val hasNetwork: () -> Boolean = { true },
    private val clock: () -> Long = System::currentTimeMillis,
    private val cpuDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val iterations: Int = BackupEnvelope.DEFAULT_ITERATIONS,
    private val maxCiphertextBytes: Int = BackupEnvelope.MAX_BASE64_PAYLOAD_BYTES,
) : EncryptedBackupRepository {
    override suspend fun createAndUploadBackup(
        passphrase: String,
        includeJournal: Boolean,
    ): BackupResult<BackupUploadReceipt> {
        if (passphrase.isBlank()) {
            return BackupResult.Failure(BackupErrorCode.PASSPHRASE_REQUIRED)
        }
        if (!gateway.isFirebaseAvailable()) {
            return BackupResult.Failure(BackupErrorCode.FIREBASE_UNAVAILABLE)
        }
        val session = sessionStore.current()
        val uid = gateway.currentUid()
        if (session == null || session.isLocalFallback || uid.isNullOrBlank()) {
            return BackupResult.Failure(BackupErrorCode.NOT_SIGNED_IN)
        }
        if (!hasNetwork()) {
            return BackupResult.Failure(BackupErrorCode.NETWORK_UNAVAILABLE)
        }

        val rawSnapshot = exportLocalData.collectSnapshot()
        val snapshot = if (includeJournal) rawSnapshot else rawSnapshot.copy(journalEntries = emptyList())
        val nowMillis = clock()
        val payloadJson = exportLocalData.buildJson(snapshot, exportedAtMillis = nowMillis)

        val envelope = when (
            val encrypted = withContext(cpuDispatcher) {
                BackupCrypto.encrypt(
                    plaintext = payloadJson,
                    passphrase = passphrase,
                    includesJournal = includeJournal,
                    createdAtMillis = nowMillis,
                    iterations = iterations,
                )
            }
        ) {
            is BackupResult.Success -> encrypted.value
            is BackupResult.Failure -> return encrypted
        }

        // Enforce the Firestore 1 MiB document limit before writing by refusing > 900 KiB ciphertext.
        if (envelope.ciphertext.toByteArray(Charsets.UTF_8).size > maxCiphertextBytes) {
            return BackupResult.Failure(BackupErrorCode.PAYLOAD_TOO_LARGE)
        }

        return when (val upload = gateway.uploadLatestBackup(uid, envelope)) {
            is BackupResult.Success -> BackupResult.Success(
                BackupUploadReceipt(
                    createdAt = envelope.createdAt,
                    includesJournal = includeJournal,
                    counts = BackupCodec.countsOf(snapshot, includeJournal),
                ),
            )

            is BackupResult.Failure -> upload
        }
    }

    override suspend fun fetchAndDecryptPreview(passphrase: String): BackupResult<BackupPreview> {
        if (passphrase.isBlank()) {
            return BackupResult.Failure(BackupErrorCode.PASSPHRASE_REQUIRED)
        }
        if (!gateway.isFirebaseAvailable()) {
            return BackupResult.Failure(BackupErrorCode.FIREBASE_UNAVAILABLE)
        }
        val session = sessionStore.current()
        val uid = gateway.currentUid()
        if (session == null || session.isLocalFallback || uid.isNullOrBlank()) {
            return BackupResult.Failure(BackupErrorCode.NOT_SIGNED_IN)
        }
        if (!hasNetwork()) {
            return BackupResult.Failure(BackupErrorCode.NETWORK_UNAVAILABLE)
        }

        val envelope = when (val fetched = gateway.fetchLatestBackup(uid)) {
            is BackupResult.Success -> fetched.value
            is BackupResult.Failure -> return fetched
        }

        val plaintext = when (
            val decrypted = withContext(cpuDispatcher) {
                BackupCrypto.decrypt(envelope, passphrase)
            }
        ) {
            is BackupResult.Success -> decrypted.value
            is BackupResult.Failure -> return decrypted
        }

        val snapshot = when (
            val parsed = BackupCodec.parseExportPayload(
                json = plaintext,
                targetUserId = uid,
                includesJournal = envelope.includesJournal,
            )
        ) {
            is BackupResult.Success -> parsed.value
            is BackupResult.Failure -> return parsed
        }

        return BackupResult.Success(
            BackupPreview(
                createdAt = envelope.createdAt,
                includesJournal = envelope.includesJournal,
                counts = BackupCodec.countsOf(snapshot, envelope.includesJournal),
                snapshot = snapshot,
            ),
        )
    }

    override suspend fun applyRestore(preview: BackupPreview): BackupResult<BackupCounts> {
        val session = sessionStore.current()
        val uid = gateway.currentUid() ?: session?.takeIf { !it.isLocalFallback }?.userId
        if (session == null || session.isLocalFallback || uid.isNullOrBlank()) {
            return BackupResult.Failure(BackupErrorCode.NOT_SIGNED_IN)
        }
        val safeSnapshot = if (preview.includesJournal) {
            preview.snapshot
        } else {
            preview.snapshot.copy(journalEntries = emptyList())
        }
        localStore.insertMissing(
            userId = uid,
            snapshot = safeSnapshot,
            includeJournal = preview.includesJournal,
        )
        return BackupResult.Success(BackupCodec.countsOf(safeSnapshot, preview.includesJournal))
    }
}
