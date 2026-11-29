package com.mindurset.app.data.repository

import com.mindurset.app.domain.auth.AuthIdentitySnapshot
import com.mindurset.app.domain.auth.AuthResult

/**
 * Thin boundary over Firebase Auth so [FirebaseAuthRepository] can run under pure JVM unit
 * tests with a fake gateway and never touch Android or Play Services SDK classes in tests.
 */
interface FirebaseAuthGateway {
    suspend fun currentUserSnapshot(): AuthIdentitySnapshot?

    suspend fun signInAnonymously(): AuthResult<AuthIdentitySnapshot>

    suspend fun createUserWithEmail(email: String, password: String): AuthResult<AuthIdentitySnapshot>

    suspend fun signInWithEmail(email: String, password: String): AuthResult<AuthIdentitySnapshot>

    suspend fun linkWithEmail(email: String, password: String): AuthResult<AuthIdentitySnapshot>

    suspend fun linkWithGoogle(idToken: String): AuthResult<AuthIdentitySnapshot>

    suspend fun signInWithGoogle(idToken: String): AuthResult<AuthIdentitySnapshot>

    suspend fun sendEmailVerification(): AuthResult<Unit>

    suspend fun reloadCurrentUser(): AuthResult<AuthIdentitySnapshot?>

    suspend fun sendPasswordReset(email: String): AuthResult<Unit>

    suspend fun deleteCurrentUser(): AuthResult<Unit>

    suspend fun signOut()
}
