package com.mindurset.app.data.repository

import android.content.Context
import android.util.Log
import com.google.android.gms.tasks.Task
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Source
import com.mindurset.app.domain.backup.BackupCodec
import com.mindurset.app.domain.backup.BackupEnvelope
import com.mindurset.app.domain.backup.BackupErrorCode
import com.mindurset.app.domain.backup.BackupResult
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlin.coroutines.resume

/**
 * Android Firestore SDK implementation of [FirestoreBackupGateway].
 * Stores only client-encrypted [BackupEnvelope] documents under `users/{uid}/backups/latest`.
 */
class AndroidFirestoreBackupGateway(
    context: Context,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val timeoutMs: Long = FIRESTORE_TIMEOUT_MS,
) : FirestoreBackupGateway {
    private val appContext = context.applicationContext

    override suspend fun isFirebaseAvailable(): Boolean = withContext(ioDispatcher) {
        obtainFirestore() != null
    }

    override suspend fun currentUid(): String? = withContext(ioDispatcher) {
        if (!hasFirebaseApp()) return@withContext null
        runCatching { FirebaseAuth.getInstance().currentUser?.uid }.getOrNull()
    }

    override suspend fun uploadLatestBackup(uid: String, envelope: BackupEnvelope): BackupResult<Unit> =
        withFirestore(uid) { firestore ->
            val docRef = firestore
                .collection(COLLECTION_USERS)
                .document(uid)
                .collection(COLLECTION_BACKUPS)
                .document(DOC_LATEST)
            withTimeout(timeoutMs) {
                docRef.set(BackupCodec.envelopeToMap(envelope)).awaitResult()
            }
            BackupResult.Success(Unit)
        }

    override suspend fun fetchLatestBackup(uid: String): BackupResult<BackupEnvelope> =
        withFirestore(uid) { firestore ->
            val docRef = firestore
                .collection(COLLECTION_USERS)
                .document(uid)
                .collection(COLLECTION_BACKUPS)
                .document(DOC_LATEST)
            val snapshot = withTimeout(timeoutMs) {
                docRef.get(Source.SERVER).awaitResult()
            }
            if (!snapshot.exists()) {
                return@withFirestore BackupResult.Failure(BackupErrorCode.NO_BACKUP_FOUND)
            }
            val data = snapshot.data
                ?: return@withFirestore BackupResult.Failure(BackupErrorCode.NO_BACKUP_FOUND)
            BackupCodec.envelopeFromMap(data)
        }

    private suspend fun <T> withFirestore(
        uid: String,
        block: suspend (FirebaseFirestore) -> BackupResult<T>,
    ): BackupResult<T> = withContext(ioDispatcher) {
        val firestore = obtainFirestore()
        if (firestore == null) {
            Log.w(TAG, "backup unavailable: FirebaseApp not initialized")
            return@withContext BackupResult.Failure(BackupErrorCode.FIREBASE_UNAVAILABLE)
        }
        val authUser = runCatching { FirebaseAuth.getInstance().currentUser }.getOrNull()
            ?: return@withContext BackupResult.Failure(BackupErrorCode.NOT_SIGNED_IN)
        if (authUser.uid != uid) {
            return@withContext BackupResult.Failure(BackupErrorCode.PERMISSION_DENIED)
        }
        try {
            block(firestore)
        } catch (_: TimeoutCancellationException) {
            Log.w(TAG, "backup failed: TIMEOUT")
            BackupResult.Failure(BackupErrorCode.NETWORK_UNAVAILABLE)
        } catch (e: FirebaseFirestoreException) {
            // Never log uid, passphrase, or payload contents (NFR-08); log only the Firestore error code.
            Log.w(TAG, "backup failed: ${e.code}")
            BackupResult.Failure(mapFirestoreError(e.code))
        } catch (e: Throwable) {
            Log.w(TAG, "backup failed: ${e.javaClass.simpleName}")
            BackupResult.Failure(BackupErrorCode.UNKNOWN)
        }
    }

    private fun mapFirestoreError(code: FirebaseFirestoreException.Code): BackupErrorCode = when (code) {
        FirebaseFirestoreException.Code.UNAVAILABLE,
        FirebaseFirestoreException.Code.DEADLINE_EXCEEDED,
        -> BackupErrorCode.NETWORK_UNAVAILABLE

        FirebaseFirestoreException.Code.PERMISSION_DENIED,
        FirebaseFirestoreException.Code.UNAUTHENTICATED,
        -> BackupErrorCode.PERMISSION_DENIED

        FirebaseFirestoreException.Code.NOT_FOUND -> BackupErrorCode.NO_BACKUP_FOUND

        else -> BackupErrorCode.UNKNOWN
    }

    private fun hasFirebaseApp(): Boolean = try {
        if (FirebaseApp.getApps(appContext).isEmpty()) {
            FirebaseApp.initializeApp(appContext)
        }
        FirebaseApp.getApps(appContext).isNotEmpty()
    } catch (e: Throwable) {
        Log.w(TAG, "FirebaseApp init failed: ${e.javaClass.simpleName}")
        false
    }

    private fun obtainFirestore(): FirebaseFirestore? = try {
        if (!hasFirebaseApp()) null else FirebaseFirestore.getInstance()
    } catch (e: Throwable) {
        Log.w(TAG, "Firestore init failed: ${e.javaClass.simpleName}")
        null
    }

    private suspend fun <T> Task<T>.awaitResult(): T = suspendCancellableCoroutine { cont ->
        addOnCompleteListener { task ->
            if (!cont.isActive) return@addOnCompleteListener
            val ex = task.exception
            if (ex != null) {
                cont.resumeWith(Result.failure(ex))
            } else {
                @Suppress("UNCHECKED_CAST")
                cont.resume(task.result as T)
            }
        }
    }

    companion object {
        private const val TAG = "MindUrSetBackup"
        private const val COLLECTION_USERS = "users"
        private const val COLLECTION_BACKUPS = "backups"
        private const val DOC_LATEST = "latest"
        private const val FIRESTORE_TIMEOUT_MS = 20_000L
    }
}
