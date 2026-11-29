package com.mindurset.app.data.repository

import com.mindurset.app.domain.backup.BackupEnvelope
import com.mindurset.app.domain.backup.BackupResult

/**
 * Thin boundary over Firestore backup storage (`users/{uid}/backups/latest`) so
 * [EncryptedBackupRepositoryImpl] can run under pure JVM unit tests with a fake gateway.
 */
interface FirestoreBackupGateway {
    suspend fun isFirebaseAvailable(): Boolean

    suspend fun currentUid(): String?

    suspend fun uploadLatestBackup(uid: String, envelope: BackupEnvelope): BackupResult<Unit>

    suspend fun fetchLatestBackup(uid: String): BackupResult<BackupEnvelope>
}
