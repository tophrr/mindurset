package com.mindurset.app.domain.backup

import com.mindurset.app.domain.usecase.ExportSnapshot

data class BackupEnvelope(
    val version: String = VERSION_V1,
    val createdAt: String,
    val kdf: String = KDF_PBKDF2_HMAC_SHA256,
    val iterations: Int = DEFAULT_ITERATIONS,
    val salt: String,
    val cipher: String = CIPHER_AES_GCM_NO_PADDING,
    val iv: String,
    val ciphertext: String,
    val includesJournal: Boolean,
) {
    companion object {
        const val VERSION_V1 = "mindurset-backup-v1"
        const val KDF_PBKDF2_HMAC_SHA256 = "PBKDF2WithHmacSHA256"
        const val CIPHER_AES_GCM_NO_PADDING = "AES/GCM/NoPadding"
        const val DEFAULT_ITERATIONS = 210_000
        const val MIN_ITERATIONS = 210_000
        const val SALT_BYTES = 16
        const val IV_BYTES = 12
        const val KEY_BITS = 256
        const val GCM_TAG_BITS = 128

        /** Firestore documents cap at 1 MiB; refuse above 900 KiB of Base64 ciphertext before writing. */
        const val MAX_BASE64_PAYLOAD_BYTES = 900 * 1024
    }
}

enum class BackupErrorCode {
    PASSPHRASE_REQUIRED,
    PASSPHRASE_MISMATCH,
    WRONG_PASSPHRASE,
    NOT_SIGNED_IN,
    FIREBASE_UNAVAILABLE,
    NETWORK_UNAVAILABLE,
    NO_BACKUP_FOUND,
    UNSUPPORTED_VERSION,
    CORRUPT_BACKUP,
    PAYLOAD_TOO_LARGE,
    PERMISSION_DENIED,
    UNKNOWN,
}

sealed interface BackupResult<out T> {
    data class Success<T>(val value: T) : BackupResult<T>

    data class Failure(val code: BackupErrorCode) : BackupResult<Nothing>
}

data class BackupCounts(
    val checkIns: Int,
    val reframeSessions: Int,
    val sessionSummaries: Int,
    val microActions: Int,
    val journalEntries: Int,
    val trustedContacts: Int,
    val consentRecords: Int,
)

data class BackupPreview(
    val createdAt: String,
    val includesJournal: Boolean,
    val counts: BackupCounts,
    val snapshot: ExportSnapshot,
)

data class BackupUploadReceipt(val createdAt: String, val includesJournal: Boolean, val counts: BackupCounts)
