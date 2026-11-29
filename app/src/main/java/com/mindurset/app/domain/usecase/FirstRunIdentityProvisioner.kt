package com.mindurset.app.domain.usecase

import com.mindurset.app.domain.auth.AuthErrorCode
import com.mindurset.app.domain.auth.AuthResult
import com.mindurset.app.domain.auth.FirebaseIdentityMapper
import com.mindurset.app.domain.model.SessionInfo
import com.mindurset.app.domain.repository.AuthRepository
import com.mindurset.app.domain.repository.PreferencesStore
import com.mindurset.app.domain.repository.SessionStore
import kotlinx.coroutines.flow.first

sealed interface FirstRunProvisionResult {
    data class SignedIn(val session: SessionInfo, val showOfflineNoticeOnce: Boolean) : FirstRunProvisionResult

    data class Failed(val code: AuthErrorCode, val detailCode: String?) : FirstRunProvisionResult

    data object StaySignedOut : FirstRunProvisionResult
}

/**
 * Ensures every first-time user receives a stable anonymous identity (or an on-device local
 * fallback when offline) without blocking app entry, showing the offline fallback notice once.
 */
class FirstRunIdentityProvisioner(
    private val authRepository: AuthRepository,
    private val sessionStore: SessionStore,
    private val preferencesStore: PreferencesStore,
) {
    suspend fun ensureIfNeeded(): FirstRunProvisionResult {
        val existing = sessionStore.current()
        if (existing != null) {
            return FirstRunProvisionResult.SignedIn(existing, showOfflineNoticeOnce = false)
        }
        if (preferencesStore.explicitSignOut.first()) {
            return FirstRunProvisionResult.StaySignedOut
        }
        return when (val result = authRepository.signInAnonymously()) {
            is AuthResult.Success -> {
                val session = FirebaseIdentityMapper.toSessionInfo(result.value)
                sessionStore.signIn(session)
                val showNotice = if (result.value.isLocalFallback &&
                    !preferencesStore.offlineFallbackNoticeShown.first()
                ) {
                    preferencesStore.setOfflineFallbackNoticeShown(true)
                    true
                } else {
                    false
                }
                FirstRunProvisionResult.SignedIn(session, showOfflineNoticeOnce = showNotice)
            }

            is AuthResult.Failure -> FirstRunProvisionResult.Failed(result.code, result.detailCode)
        }
    }
}
