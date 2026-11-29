package com.mindurset.app.ui.auth

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mindurset.app.domain.auth.AuthErrorCode
import com.mindurset.app.domain.auth.AuthResult
import com.mindurset.app.domain.auth.FirebaseIdentityMapper
import com.mindurset.app.domain.auth.ValidateCredentials
import com.mindurset.app.domain.repository.AuthRepository
import com.mindurset.app.domain.repository.PreferencesStore
import com.mindurset.app.domain.repository.SessionStore
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch

data class LoginUiState(
    val email: String = "",
    val password: String = "",
    val emailErrorKey: String? = null,
    val passwordErrorKey: String? = null,
    val formErrorKey: String? = null,
    val formErrorDetail: String? = null,
    val resetEmail: String = "",
    val resetEmailErrorKey: String? = null,
    val resetSending: Boolean = false,
    val resetSent: Boolean = false,
    val resetErrorKey: String? = null,
    val resetErrorDetail: String? = null,
    val isLoading: Boolean = false,
)

/** One-shot navigation signals for the login screen; never stored in UI state. */
sealed interface LoginEffect {
    data object SignedIn : LoginEffect

    data object Skipped : LoginEffect
}

class LoginViewModel(
    private val authRepository: AuthRepository,
    private val sessionStore: SessionStore,
    private val preferencesStore: PreferencesStore? = null,
    initialErrorKey: String? = null,
    initialErrorDetail: String? = null,
) : ViewModel() {
    var uiState by mutableStateOf(
        LoginUiState(
            formErrorKey = initialErrorKey,
            formErrorDetail = initialErrorDetail,
        ),
    )
        private set

    private val effectChannel = Channel<LoginEffect>(Channel.BUFFERED)
    val effects: Flow<LoginEffect> = effectChannel.receiveAsFlow()

    fun onEmailChange(value: String) {
        uiState = uiState.copy(email = value, emailErrorKey = null, formErrorKey = null, formErrorDetail = null)
    }

    fun onPasswordChange(value: String) {
        uiState = uiState.copy(password = value, passwordErrorKey = null, formErrorKey = null, formErrorDetail = null)
    }

    fun onResetEmailChange(value: String) {
        uiState = uiState.copy(
            resetEmail = value,
            resetEmailErrorKey = null,
            resetErrorKey = null,
            resetErrorDetail = null,
            resetSent = false,
        )
    }

    fun prepareResetDialog() {
        uiState = uiState.copy(
            resetEmail = uiState.email.trim(),
            resetEmailErrorKey = null,
            resetErrorKey = null,
            resetErrorDetail = null,
            resetSent = false,
        )
    }

    fun submit() {
        if (uiState.isLoading) return
        val validation = ValidateCredentials.forLogin(uiState.email, uiState.password)
        if (!validation.isValid) {
            uiState =
                uiState.copy(
                    emailErrorKey = validation.errors[ValidateCredentials.Field.EMAIL],
                    passwordErrorKey = validation.errors[ValidateCredentials.Field.PASSWORD],
                    formErrorKey = null,
                    formErrorDetail = null,
                )
            return
        }

        uiState = uiState.copy(isLoading = true, formErrorKey = null, formErrorDetail = null)
        viewModelScope.launch {
            when (val result = authRepository.signInWithEmail(uiState.email.trim(), uiState.password)) {
                is AuthResult.Success -> {
                    sessionStore.signIn(FirebaseIdentityMapper.toSessionInfo(result.value))
                    preferencesStore?.setExplicitSignOut(false)
                    uiState = uiState.copy(isLoading = false)
                    effectChannel.send(LoginEffect.SignedIn)
                }

                is AuthResult.Failure -> {
                    uiState = uiState.copy(
                        isLoading = false,
                        formErrorKey = AuthErrors.fromCode(result.code),
                        formErrorDetail = if (result.code ==
                            AuthErrorCode.PROVIDER_DISABLED
                        ) {
                            result.detailCode
                        } else {
                            null
                        },
                    )
                }
            }
        }
    }

    fun signInWithGoogle(idToken: String) {
        if (uiState.isLoading) return
        uiState = uiState.copy(isLoading = true, formErrorKey = null, formErrorDetail = null)
        viewModelScope.launch {
            when (val result = authRepository.signInWithGoogle(idToken)) {
                is AuthResult.Success -> {
                    sessionStore.signIn(FirebaseIdentityMapper.toSessionInfo(result.value))
                    preferencesStore?.setExplicitSignOut(false)
                    uiState = uiState.copy(isLoading = false)
                    effectChannel.send(LoginEffect.SignedIn)
                }

                is AuthResult.Failure -> {
                    uiState = uiState.copy(
                        isLoading = false,
                        formErrorKey = AuthErrors.fromCode(result.code),
                        formErrorDetail = if (result.code ==
                            AuthErrorCode.PROVIDER_DISABLED
                        ) {
                            result.detailCode
                        } else {
                            null
                        },
                    )
                }
            }
        }
    }

    fun reportGoogleError(code: AuthErrorCode, detailCode: String?) {
        if (code == AuthErrorCode.CANCELLED) return
        uiState = uiState.copy(
            formErrorKey = AuthErrors.fromCode(code),
            formErrorDetail = if (code == AuthErrorCode.PROVIDER_DISABLED) detailCode else null,
        )
    }

    /**
     * Signs in anonymously via Firebase (with offline fallback to the local guest account),
     * so the person always gets a stable `userId` without creating credentials upfront.
     */
    fun continueAsGuest() {
        if (uiState.isLoading) return
        uiState = uiState.copy(isLoading = true, formErrorKey = null, formErrorDetail = null)
        viewModelScope.launch {
            when (val result = authRepository.signInAnonymously()) {
                is AuthResult.Success -> {
                    sessionStore.signIn(FirebaseIdentityMapper.toSessionInfo(result.value))
                    preferencesStore?.setExplicitSignOut(false)
                    if (result.value.isLocalFallback && preferencesStore != null) {
                        val shown = preferencesStore.offlineFallbackNoticeShown.first()
                        if (!shown) {
                            preferencesStore.setOfflineFallbackNoticeShown(true)
                        }
                    }
                    uiState = uiState.copy(isLoading = false)
                    effectChannel.send(LoginEffect.Skipped)
                }

                is AuthResult.Failure -> {
                    uiState = uiState.copy(
                        isLoading = false,
                        formErrorKey = AuthErrors.fromCode(result.code),
                        formErrorDetail = if (result.code ==
                            AuthErrorCode.PROVIDER_DISABLED
                        ) {
                            result.detailCode
                        } else {
                            null
                        },
                    )
                }
            }
        }
    }

    fun sendPasswordReset() {
        if (uiState.resetSending) return
        val emailValidation = ValidateCredentials.forLogin(uiState.resetEmail, "placeholder")
        val emailError = emailValidation.errors[ValidateCredentials.Field.EMAIL]
        if (emailError != null) {
            uiState = uiState.copy(resetEmailErrorKey = emailError, resetErrorKey = null)
            return
        }

        uiState = uiState.copy(resetSending = true, resetErrorKey = null, resetErrorDetail = null, resetSent = false)
        viewModelScope.launch {
            when (val result = authRepository.sendPasswordReset(uiState.resetEmail.trim())) {
                is AuthResult.Success -> {
                    uiState = uiState.copy(resetSending = false, resetSent = true)
                }

                is AuthResult.Failure -> {
                    uiState = uiState.copy(
                        resetSending = false,
                        resetErrorKey = AuthErrors.fromCode(result.code),
                        resetErrorDetail = if (result.code ==
                            AuthErrorCode.PROVIDER_DISABLED
                        ) {
                            result.detailCode
                        } else {
                            null
                        },
                    )
                }
            }
        }
    }

    companion object {
        const val GUEST_EMAIL = "guest@mindurset.local"

        /** Fixed strong password for the shared guest account; never shown to the user. */
        const val GUEST_PASSWORD = "MindUrSet-guest-2026-local!"
    }
}
