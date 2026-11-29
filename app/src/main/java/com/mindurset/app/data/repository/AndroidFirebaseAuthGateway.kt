package com.mindurset.app.data.repository

import android.content.Context
import android.util.Log
import com.google.android.gms.tasks.Task
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseNetworkException
import com.google.firebase.auth.EmailAuthProvider
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthException
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.GoogleAuthProvider
import com.mindurset.app.domain.auth.AuthErrorCode
import com.mindurset.app.domain.auth.AuthIdentitySnapshot
import com.mindurset.app.domain.auth.AuthResult
import com.mindurset.app.domain.auth.FirebaseIdentityMapper
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume

/**
 * Android Firebase Auth SDK implementation of [FirebaseAuthGateway].
 * Every SDK access runs on [ioDispatcher] and safely returns [AuthErrorCode.FIREBASE_UNAVAILABLE]
 * if [FirebaseApp] fails to initialize (for example, on devices without Play Services).
 */
class AndroidFirebaseAuthGateway(context: Context, private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO) :
    FirebaseAuthGateway {
    private val appContext = context.applicationContext

    override suspend fun currentUserSnapshot(): AuthIdentitySnapshot? = withContext(ioDispatcher) {
        obtainAuth()?.currentUser?.toSnapshot()
    }

    override suspend fun signInAnonymously(): AuthResult<AuthIdentitySnapshot> = withAuth { auth ->
        val existing = auth.currentUser
        if (existing != null && existing.isAnonymous) {
            return@withAuth AuthResult.Success(existing.toSnapshot())
        }
        val result = auth.signInAnonymously().awaitResult()
        val user = result.user ?: return@withAuth AuthResult.Failure(AuthErrorCode.UNKNOWN)
        AuthResult.Success(user.toSnapshot())
    }

    override suspend fun createUserWithEmail(email: String, password: String): AuthResult<AuthIdentitySnapshot> =
        withAuth { auth ->
            val result = auth.createUserWithEmailAndPassword(email, password).awaitResult()
            val user = result.user ?: return@withAuth AuthResult.Failure(AuthErrorCode.UNKNOWN)
            AuthResult.Success(user.toSnapshot())
        }

    override suspend fun signInWithEmail(email: String, password: String): AuthResult<AuthIdentitySnapshot> =
        withAuth { auth ->
            val result = auth.signInWithEmailAndPassword(email, password).awaitResult()
            val user = result.user ?: return@withAuth AuthResult.Failure(AuthErrorCode.UNKNOWN)
            AuthResult.Success(user.toSnapshot())
        }

    override suspend fun linkWithEmail(email: String, password: String): AuthResult<AuthIdentitySnapshot> =
        withAuth { auth ->
            val user = auth.currentUser ?: return@withAuth AuthResult.Failure(AuthErrorCode.USER_NOT_FOUND)
            val credential = EmailAuthProvider.getCredential(email, password)
            val result = user.linkWithCredential(credential).awaitResult()
            val linked = result.user ?: auth.currentUser ?: return@withAuth AuthResult.Failure(AuthErrorCode.UNKNOWN)
            AuthResult.Success(linked.toSnapshot())
        }

    override suspend fun linkWithGoogle(idToken: String): AuthResult<AuthIdentitySnapshot> = withAuth { auth ->
        val user = auth.currentUser ?: return@withAuth AuthResult.Failure(AuthErrorCode.USER_NOT_FOUND)
        val credential = GoogleAuthProvider.getCredential(idToken, null)
        val result = user.linkWithCredential(credential).awaitResult()
        val linked = result.user ?: auth.currentUser ?: return@withAuth AuthResult.Failure(AuthErrorCode.UNKNOWN)
        AuthResult.Success(linked.toSnapshot())
    }

    override suspend fun signInWithGoogle(idToken: String): AuthResult<AuthIdentitySnapshot> = withAuth { auth ->
        val credential = GoogleAuthProvider.getCredential(idToken, null)
        val result = auth.signInWithCredential(credential).awaitResult()
        val user = result.user ?: return@withAuth AuthResult.Failure(AuthErrorCode.UNKNOWN)
        AuthResult.Success(user.toSnapshot())
    }

    override suspend fun sendEmailVerification(): AuthResult<Unit> = withAuth { auth ->
        val user = auth.currentUser ?: return@withAuth AuthResult.Failure(AuthErrorCode.USER_NOT_FOUND)
        user.sendEmailVerification().awaitResult()
        AuthResult.Success(Unit)
    }

    override suspend fun reloadCurrentUser(): AuthResult<AuthIdentitySnapshot?> = withAuth { auth ->
        val user = auth.currentUser ?: return@withAuth AuthResult.Success(null)
        user.reload().awaitResult()
        AuthResult.Success(auth.currentUser?.toSnapshot())
    }

    override suspend fun sendPasswordReset(email: String): AuthResult<Unit> = withAuth { auth ->
        auth.sendPasswordResetEmail(email).awaitResult()
        AuthResult.Success(Unit)
    }

    override suspend fun deleteCurrentUser(): AuthResult<Unit> = withAuth { auth ->
        val user = auth.currentUser ?: return@withAuth AuthResult.Success(Unit)
        user.delete().awaitResult()
        AuthResult.Success(Unit)
    }

    override suspend fun signOut() {
        withContext(ioDispatcher) {
            runCatching { obtainAuth()?.signOut() }
        }
    }

    private suspend fun <T> withAuth(block: suspend (FirebaseAuth) -> AuthResult<T>): AuthResult<T> =
        withContext(ioDispatcher) {
            val auth = obtainAuth()
            if (auth == null) {
                Log.w(TAG, "auth unavailable: FirebaseApp not initialized")
                return@withContext AuthResult.Failure(AuthErrorCode.FIREBASE_UNAVAILABLE)
            }
            try {
                block(auth)
            } catch (e: FirebaseNetworkException) {
                Log.w(TAG, "auth failed: NETWORK_UNAVAILABLE")
                AuthResult.Failure(AuthErrorCode.NETWORK_UNAVAILABLE)
            } catch (e: FirebaseAuthException) {
                val mapped = FirebaseIdentityMapper.mapFirebaseErrorCode(e.errorCode)
                // Never log email, uid, token, or credential (NFR-08); log only the error code.
                Log.w(TAG, "auth failed: ${e.errorCode}")
                val detail = if (mapped == AuthErrorCode.PROVIDER_DISABLED) {
                    listOfNotNull(e.errorCode, e.message?.take(200)).joinToString(": ")
                } else {
                    e.errorCode
                }
                AuthResult.Failure(mapped, detail)
            } catch (e: Throwable) {
                Log.w(TAG, "auth failed: ${e.javaClass.simpleName}")
                AuthResult.Failure(AuthErrorCode.UNKNOWN)
            }
        }

    private fun obtainAuth(): FirebaseAuth? = try {
        if (FirebaseApp.getApps(appContext).isEmpty()) {
            FirebaseApp.initializeApp(appContext)
        }
        if (FirebaseApp.getApps(appContext).isEmpty()) null else FirebaseAuth.getInstance()
    } catch (e: Throwable) {
        Log.w(TAG, "FirebaseApp init failed: ${e.javaClass.simpleName}")
        null
    }

    private fun FirebaseUser.toSnapshot(): AuthIdentitySnapshot = AuthIdentitySnapshot(
        uid = uid,
        email = email,
        isAnonymous = isAnonymous,
        emailVerified = isEmailVerified,
        createdAtMillis = metadata?.creationTimestamp,
        displayName = displayName,
    )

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
        private const val TAG = "MindUrSetAuth"
    }
}
