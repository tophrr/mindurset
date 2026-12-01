package com.mindurset.app.ui.auth

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mindurset.app.domain.auth.AuthErrorCode
import com.mindurset.app.domain.auth.AuthResult
import com.mindurset.app.domain.auth.FirebaseIdentityMapper
import com.mindurset.app.domain.auth.ValidateCredentials
import com.mindurset.app.domain.repository.AuthRepository
import com.mindurset.app.domain.repository.PreferencesStore
import com.mindurset.app.domain.repository.SessionStore
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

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

@HiltViewModel
class LoginViewModel
@Inject
constructor(
    private val authRepository: AuthRepository,
    private val sessionStore: SessionStore,
    private val preferencesStore: PreferencesStore? = null,
) : ViewModel() {
    private val _uiState = MutableStateFlow(LoginUiState())
    val uiState: StateFlow<LoginUiState> = _uiState.asStateFlow()

    private var state: LoginUiState
        get() = _uiState.value
        set(value) {
            _uiState.value = value
        }

    private val effectChannel = Channel<LoginEffect>(Channel.BUFFERED)
    val effects: Flow<LoginEffect> = effectChannel.receiveAsFlow()

    /** Applies the startup failure MainActivity resolved before the screen existed. */
    fun applyInitialError(key: String?, detail: String?) {
        if (key == null || _uiState.value.formErrorKey != null) return
        _uiState.value = _uiState.value.copy(formErrorKey = key, formErrorDetail = detail)
    }

    fun onEmailChange(value: String) {
        state = state.copy(email = value, emailErrorKey = null, formErrorKey = null, formErrorDetail = null)
    }

    fun onPasswordChange(value: String) {
        state = state.copy(password = value, passwordErrorKey = null, formErrorKey = null, formErrorDetail = null)
    }

    fun onResetEmailChange(value: String) {
        state = state.copy(
            resetEmail = value,
            resetEmailErrorKey = null,
            resetErrorKey = null,
            resetErrorDetail = null,
            resetSent = false,
        )
    }

    fun prepareResetDialog() {
        state = state.copy(
            resetEmail = state.email.trim(),
            resetEmailErrorKey = null,
            resetErrorKey = null,
            resetErrorDetail = null,
            resetSent = false,
        )
    }

    fun submit() {
        if (state.isLoading) return
        val validation = ValidateCredentials.forLogin(state.email, state.password)
        if (!validation.isValid) {
            state =
                state.copy(
                    emailErrorKey = validation.errors[ValidateCredentials.Field.EMAIL],
                    passwordErrorKey = validation.errors[ValidateCredentials.Field.PASSWORD],
                    formErrorKey = null,
                    formErrorDetail = null,
                )
            return
        }

        state = state.copy(isLoading = true, formErrorKey = null, formErrorDetail = null)
        viewModelScope.launch {
            when (val result = authRepository.signInWithEmail(state.email.trim(), state.password)) {
                is AuthResult.Success -> {
                    sessionStore.signIn(FirebaseIdentityMapper.toSessionInfo(result.value))
                    preferencesStore?.setExplicitSignOut(false)
                    state = state.copy(isLoading = false)
                    effectChannel.send(LoginEffect.SignedIn)
                }

                is AuthResult.Failure -> {
                    state = state.copy(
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
        if (state.isLoading) return
        state = state.copy(isLoading = true, formErrorKey = null, formErrorDetail = null)
        viewModelScope.launch {
            when (val result = authRepository.signInWithGoogle(idToken)) {
                is AuthResult.Success -> {
                    sessionStore.signIn(FirebaseIdentityMapper.toSessionInfo(result.value))
                    preferencesStore?.setExplicitSignOut(false)
                    state = state.copy(isLoading = false)
                    effectChannel.send(LoginEffect.SignedIn)
                }

                is AuthResult.Failure -> {
                    state = state.copy(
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
        state = state.copy(
            formErrorKey = AuthErrors.fromCode(code),
            formErrorDetail = if (code == AuthErrorCode.PROVIDER_DISABLED) detailCode else null,
        )
    }

    /**
     * Signs in anonymously via Firebase (with offline fallback to the local guest account),
     * so the person always gets a stable `userId` without creating credentials upfront.
     */
    fun continueAsGuest() {
        if (state.isLoading) return
        state = state.copy(isLoading = true, formErrorKey = null, formErrorDetail = null)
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
                    state = state.copy(isLoading = false)
                    effectChannel.send(LoginEffect.Skipped)
                }

                is AuthResult.Failure -> {
                    state = state.copy(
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
        if (state.resetSending) return
        val emailValidation = ValidateCredentials.forLogin(state.resetEmail, "placeholder")
        val emailError = emailValidation.errors[ValidateCredentials.Field.EMAIL]
        if (emailError != null) {
            state = state.copy(resetEmailErrorKey = emailError, resetErrorKey = null)
            return
        }

        state = state.copy(resetSending = true, resetErrorKey = null, resetErrorDetail = null, resetSent = false)
        viewModelScope.launch {
            when (val result = authRepository.sendPasswordReset(state.resetEmail.trim())) {
                is AuthResult.Success -> {
                    state = state.copy(resetSending = false, resetSent = true)
                }

                is AuthResult.Failure -> {
                    state = state.copy(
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
