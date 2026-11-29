package com.mindurset.app.domain.auth

import com.mindurset.app.domain.model.SessionInfo
import com.mindurset.app.domain.model.UserAccount

/**
 * Pure-JVM representation of an authenticated Firebase user so domain rules and
 * unit tests never depend on Android or Play Services SDK classes.
 */
data class AuthIdentitySnapshot(
    val uid: String,
    val email: String?,
    val isAnonymous: Boolean,
    val emailVerified: Boolean,
    val createdAtMillis: Long?,
    val displayName: String? = null,
)

enum class AuthErrorCode {
    INVALID_CREDENTIALS,
    EMAIL_ALREADY_IN_USE,
    CREDENTIAL_ALREADY_IN_USE,
    WEAK_PASSWORD,
    NETWORK_UNAVAILABLE,
    PROVIDER_DISABLED,
    FIREBASE_UNAVAILABLE,
    RECENT_LOGIN_REQUIRED,
    USER_NOT_FOUND,
    CANCELLED,
    UNKNOWN,
}

sealed interface AuthResult<out T> {
    data class Success<T>(val value: T) : AuthResult<T>

    /** [detailCode] carries only non-PII error codes or SDK diagnostics, never emails, UIDs, or tokens. */
    data class Failure(val code: AuthErrorCode, val detailCode: String? = null) : AuthResult<Nothing>
}

enum class FirstRunIdentityChoice {
    FIREBASE_ANONYMOUS,
    LOCAL_FALLBACK,
}

object FirebaseIdentityMapper {
    fun toUserAccount(snapshot: AuthIdentitySnapshot, fallbackCreatedAt: Long): UserAccount? {
        val uid = snapshot.uid.trim()
        if (uid.isEmpty()) return null
        val email = snapshot.email?.trim()?.lowercase().orEmpty()
        return UserAccount(
            id = uid,
            email = email,
            createdAt = snapshot.createdAtMillis ?: fallbackCreatedAt,
            isAnonymous = snapshot.isAnonymous,
            emailVerified = snapshot.emailVerified,
            isLocalFallback = false,
            displayName = snapshot.displayName?.trim()?.takeIf { it.isNotEmpty() },
        )
    }

    fun toSessionInfo(account: UserAccount): SessionInfo = SessionInfo(
        userId = account.id,
        email = account.email,
        isAnonymous = account.isAnonymous,
        emailVerified = account.emailVerified,
        isLocalFallback = account.isLocalFallback,
        displayName = account.displayName,
    )

    fun chooseFirstRunStrategy(isFirebaseAvailable: Boolean, hasNetwork: Boolean): FirstRunIdentityChoice =
        if (isFirebaseAvailable && hasNetwork) {
            FirstRunIdentityChoice.FIREBASE_ANONYMOUS
        } else {
            FirstRunIdentityChoice.LOCAL_FALLBACK
        }

    fun mapFirebaseErrorCode(
        errorCode: String?,
        isNetworkError: Boolean = false,
        isFirebaseUnavailable: Boolean = false,
    ): AuthErrorCode = when {
        isFirebaseUnavailable -> AuthErrorCode.FIREBASE_UNAVAILABLE

        isNetworkError -> AuthErrorCode.NETWORK_UNAVAILABLE

        errorCode == null -> AuthErrorCode.UNKNOWN

        errorCode == "ERROR_OPERATION_NOT_ALLOWED" -> AuthErrorCode.PROVIDER_DISABLED

        errorCode == "ERROR_EMAIL_ALREADY_IN_USE" -> AuthErrorCode.EMAIL_ALREADY_IN_USE

        errorCode == "ERROR_CREDENTIAL_ALREADY_IN_USE" -> AuthErrorCode.CREDENTIAL_ALREADY_IN_USE

        errorCode == "ERROR_ACCOUNT_EXISTS_WITH_DIFFERENT_CREDENTIAL" -> AuthErrorCode.CREDENTIAL_ALREADY_IN_USE

        errorCode == "ERROR_WEAK_PASSWORD" -> AuthErrorCode.WEAK_PASSWORD

        errorCode == "ERROR_INVALID_CREDENTIAL" ||
            errorCode == "ERROR_WRONG_PASSWORD" ||
            errorCode == "ERROR_INVALID_EMAIL" ||
            errorCode == "ERROR_USER_MISMATCH" -> AuthErrorCode.INVALID_CREDENTIALS

        errorCode == "ERROR_USER_NOT_FOUND" -> AuthErrorCode.USER_NOT_FOUND

        errorCode == "ERROR_REQUIRES_RECENT_LOGIN" -> AuthErrorCode.RECENT_LOGIN_REQUIRED

        else -> AuthErrorCode.UNKNOWN
    }

    fun preservesUid(beforeUid: String, afterUid: String): Boolean = beforeUid.isNotBlank() && beforeUid == afterUid
}
