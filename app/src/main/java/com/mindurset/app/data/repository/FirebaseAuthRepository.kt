package com.mindurset.app.data.repository

import com.mindurset.app.data.local.LocalUserIdMigrator
import com.mindurset.app.domain.auth.AuthErrorCode
import com.mindurset.app.domain.auth.AuthIdentitySnapshot
import com.mindurset.app.domain.auth.AuthResult
import com.mindurset.app.domain.auth.FirebaseIdentityMapper
import com.mindurset.app.domain.auth.FirstRunIdentityChoice
import com.mindurset.app.domain.model.UserAccount
import com.mindurset.app.domain.repository.AuthRepository

/**
 * Firebase-backed [AuthRepository] with anonymous-first identity, credential linking
 * (`linkWithCredential` via [FirebaseAuthGateway]) that preserves the local `userId`, and an
 * offline / Play-Services-less fallback to the on-device [AuthRepositoryImpl].
 */
class FirebaseAuthRepository(
    private val gateway: FirebaseAuthGateway,
    private val localFallback: AuthRepositoryImpl,
    private val hasNetwork: () -> Boolean = { true },
    private val localUserIdMigrator: LocalUserIdMigrator? = null,
    private val now: () -> Long = System::currentTimeMillis,
) : AuthRepository {
    override suspend fun findAccount(email: String): UserAccount? = localFallback.findAccount(email)

    override suspend fun register(email: String, password: String): UserAccount =
        when (val result = registerWithEmail(email, password)) {
            is AuthResult.Success -> result.value

            is AuthResult.Failure -> throw when (result.code) {
                AuthErrorCode.EMAIL_ALREADY_IN_USE,
                AuthErrorCode.CREDENTIAL_ALREADY_IN_USE,
                -> IllegalArgumentException("email already registered")

                else -> IllegalStateException(result.code.name)
            }
        }

    override suspend fun signIn(email: String, password: String): UserAccount? =
        when (val result = signInWithEmail(email, password)) {
            is AuthResult.Success -> result.value

            is AuthResult.Failure -> when (result.code) {
                AuthErrorCode.INVALID_CREDENTIALS, AuthErrorCode.USER_NOT_FOUND -> null
                else -> throw IllegalStateException(result.code.name)
            }
        }

    override suspend fun deleteAccount(userId: String) {
        val current = gateway.currentUserSnapshot()
        if (current != null && current.uid == userId) {
            gateway.deleteCurrentUser()
        }
        localFallback.deleteAccount(userId)
    }

    override suspend fun signInAnonymously(): AuthResult<UserAccount> {
        val existing = gateway.currentUserSnapshot()
        if (existing != null) {
            val mapped = FirebaseIdentityMapper.toUserAccount(existing, now())
            if (mapped != null) {
                localFallback.ensureProfile(mapped.id, mapped.email)
                return AuthResult.Success(mapped)
            }
        }

        val strategy = FirebaseIdentityMapper.chooseFirstRunStrategy(
            isFirebaseAvailable = true,
            hasNetwork = hasNetwork(),
        )
        if (strategy == FirstRunIdentityChoice.LOCAL_FALLBACK) {
            return AuthResult.Success(provisionLocalGuest())
        }

        return when (val remote = gateway.signInAnonymously()) {
            is AuthResult.Success -> {
                val account = mapOrFail(remote.value) ?: return AuthResult.Failure(AuthErrorCode.UNKNOWN)
                localFallback.ensureProfile(account.id, account.email)
                AuthResult.Success(account)
            }

            is AuthResult.Failure -> when (remote.code) {
                AuthErrorCode.NETWORK_UNAVAILABLE,
                AuthErrorCode.FIREBASE_UNAVAILABLE,
                -> AuthResult.Success(provisionLocalGuest())

                else -> remote
            }
        }
    }

    override suspend fun currentIdentity(): UserAccount? {
        val snapshot = gateway.currentUserSnapshot() ?: return null
        return FirebaseIdentityMapper.toUserAccount(snapshot, now())
    }

    override suspend fun reloadIdentity(): AuthResult<UserAccount?> = when (val result = gateway.reloadCurrentUser()) {
        is AuthResult.Success -> {
            val account = result.value?.let { FirebaseIdentityMapper.toUserAccount(it, now()) }
            if (account != null) {
                localFallback.ensureProfile(account.id, account.email)
            }
            AuthResult.Success(account)
        }

        is AuthResult.Failure -> result
    }

    override suspend fun signInWithEmail(email: String, password: String): AuthResult<UserAccount> {
        val normalised = email.trim().lowercase()
        if (!hasNetwork()) {
            // Keep explicit sign-in reachable if Firebase is unavailable on a Play-Services-less device.
            if (gateway.currentUserSnapshot() == null) {
                val local = localFallback.findAccount(normalised)
                if (local != null) {
                    val signedIn = localFallback.signIn(normalised, password)
                    if (signedIn != null) return AuthResult.Success(signedIn.copy(isLocalFallback = true))
                }
            }
            return AuthResult.Failure(AuthErrorCode.NETWORK_UNAVAILABLE)
        }
        return when (val result = gateway.signInWithEmail(normalised, password)) {
            is AuthResult.Success -> {
                val account = mapOrFail(result.value) ?: return AuthResult.Failure(AuthErrorCode.UNKNOWN)
                localFallback.ensureProfile(account.id, account.email)
                AuthResult.Success(account)
            }

            is AuthResult.Failure -> if (result.code == AuthErrorCode.FIREBASE_UNAVAILABLE) {
                val local = localFallback.signIn(normalised, password)
                if (local != null) {
                    AuthResult.Success(local.copy(isLocalFallback = true))
                } else {
                    AuthResult.Failure(AuthErrorCode.INVALID_CREDENTIALS)
                }
            } else {
                result
            }
        }
    }

    override suspend fun registerWithEmail(email: String, password: String): AuthResult<UserAccount> {
        val normalised = email.trim().lowercase()
        val current = gateway.currentUserSnapshot()
        if (current != null && current.isAnonymous) {
            return upgradeWithEmail(normalised, password)
        }
        if (!hasNetwork()) {
            return AuthResult.Failure(AuthErrorCode.NETWORK_UNAVAILABLE)
        }
        return when (val result = gateway.createUserWithEmail(normalised, password)) {
            is AuthResult.Success -> {
                val account = mapOrFail(result.value) ?: return AuthResult.Failure(AuthErrorCode.UNKNOWN)
                localFallback.ensureProfile(account.id, account.email)
                gateway.sendEmailVerification()
                AuthResult.Success(account)
            }

            is AuthResult.Failure -> if (result.code == AuthErrorCode.FIREBASE_UNAVAILABLE) {
                try {
                    AuthResult.Success(localFallback.register(normalised, password).copy(isLocalFallback = true))
                } catch (_: IllegalArgumentException) {
                    AuthResult.Failure(AuthErrorCode.EMAIL_ALREADY_IN_USE)
                }
            } else {
                result
            }
        }
    }

    override suspend fun upgradeWithEmail(email: String, password: String): AuthResult<UserAccount> {
        val normalised = email.trim().lowercase()
        if (!hasNetwork()) {
            return AuthResult.Failure(AuthErrorCode.NETWORK_UNAVAILABLE)
        }
        val current = gateway.currentUserSnapshot()
        if (current != null && current.isAnonymous) {
            val result = gateway.linkWithEmail(normalised, password)
            return when (result) {
                is AuthResult.Success -> {
                    val account = mapOrFail(result.value) ?: return AuthResult.Failure(AuthErrorCode.UNKNOWN)
                    localFallback.ensureProfile(account.id, account.email)
                    gateway.sendEmailVerification()
                    AuthResult.Success(account)
                }

                is AuthResult.Failure -> result
            }
        }

        // Offline first-run user now online: create remote user and migrate local guest rows.
        val localGuest = localFallback.findAccount(LOCAL_GUEST_EMAIL)
        return when (val created = gateway.createUserWithEmail(normalised, password)) {
            is AuthResult.Success -> {
                val account = mapOrFail(created.value) ?: return AuthResult.Failure(AuthErrorCode.UNKNOWN)
                if (localGuest != null && localGuest.id != account.id) {
                    localUserIdMigrator?.migrate(localGuest.id, account.id, account.email)
                }
                localFallback.ensureProfile(account.id, account.email)
                gateway.sendEmailVerification()
                AuthResult.Success(account)
            }

            is AuthResult.Failure -> created
        }
    }

    override suspend fun upgradeWithGoogle(idToken: String): AuthResult<UserAccount> {
        if (!hasNetwork()) {
            return AuthResult.Failure(AuthErrorCode.NETWORK_UNAVAILABLE)
        }
        val current = gateway.currentUserSnapshot()
        if (current != null && current.isAnonymous) {
            return when (val result = gateway.linkWithGoogle(idToken)) {
                is AuthResult.Success -> {
                    val account = mapOrFail(result.value) ?: return AuthResult.Failure(AuthErrorCode.UNKNOWN)
                    localFallback.ensureProfile(account.id, account.email)
                    AuthResult.Success(account)
                }

                is AuthResult.Failure -> result
            }
        }

        val localGuest = localFallback.findAccount(LOCAL_GUEST_EMAIL)
        return when (val signedIn = gateway.signInWithGoogle(idToken)) {
            is AuthResult.Success -> {
                val account = mapOrFail(signedIn.value) ?: return AuthResult.Failure(AuthErrorCode.UNKNOWN)
                if (localGuest != null && localGuest.id != account.id) {
                    localUserIdMigrator?.migrate(localGuest.id, account.id, account.email)
                }
                localFallback.ensureProfile(account.id, account.email)
                AuthResult.Success(account)
            }

            is AuthResult.Failure -> signedIn
        }
    }

    override suspend fun signInWithGoogle(idToken: String): AuthResult<UserAccount> {
        if (!hasNetwork()) {
            return AuthResult.Failure(AuthErrorCode.NETWORK_UNAVAILABLE)
        }
        return when (val result = gateway.signInWithGoogle(idToken)) {
            is AuthResult.Success -> {
                val account = mapOrFail(result.value) ?: return AuthResult.Failure(AuthErrorCode.UNKNOWN)
                localFallback.ensureProfile(account.id, account.email)
                AuthResult.Success(account)
            }

            is AuthResult.Failure -> result
        }
    }

    override suspend fun sendEmailVerification(): AuthResult<Unit> {
        if (!hasNetwork()) return AuthResult.Failure(AuthErrorCode.NETWORK_UNAVAILABLE)
        return gateway.sendEmailVerification()
    }

    override suspend fun sendPasswordReset(email: String): AuthResult<Unit> {
        if (!hasNetwork()) return AuthResult.Failure(AuthErrorCode.NETWORK_UNAVAILABLE)
        return gateway.sendPasswordReset(email.trim().lowercase())
    }

    override suspend fun signOutRemote() {
        gateway.signOut()
    }

    private suspend fun provisionLocalGuest(): UserAccount {
        val account = try {
            localFallback.findAccount(LOCAL_GUEST_EMAIL)
                ?: localFallback.register(LOCAL_GUEST_EMAIL, LOCAL_GUEST_PASSWORD)
        } catch (_: IllegalArgumentException) {
            localFallback.signIn(LOCAL_GUEST_EMAIL, LOCAL_GUEST_PASSWORD)
                ?: error("local guest account missing after collision")
        }
        return account.copy(isAnonymous = true, isLocalFallback = true)
    }

    private fun mapOrFail(snapshot: AuthIdentitySnapshot): UserAccount? =
        FirebaseIdentityMapper.toUserAccount(snapshot, now())

    companion object {
        const val LOCAL_GUEST_EMAIL = "guest@mindurset.local"
        const val LOCAL_GUEST_PASSWORD = "MindUrSet-guest-2026-local!"
    }
}
