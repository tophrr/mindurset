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
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

data class RegisterUiState(
    val email: String = "",
    val password: String = "",
    val confirm: String = "",
    val emailErrorKey: String? = null,
    val passwordErrorKey: String? = null,
    val confirmErrorKey: String? = null,
    val formErrorKey: String? = null,
    val formErrorDetail: String? = null,
    val isLoading: Boolean = false,
)

sealed interface RegisterEffect {
    data object Registered : RegisterEffect
}

@HiltViewModel
class RegisterViewModel
@Inject
constructor(
    private val authRepository: AuthRepository,
    private val sessionStore: SessionStore,
    private val preferencesStore: PreferencesStore? = null,
) : ViewModel() {
    private val _uiState = MutableStateFlow(RegisterUiState())
    val uiState: StateFlow<RegisterUiState> = _uiState.asStateFlow()

    private var state: RegisterUiState
        get() = _uiState.value
        set(value) {
            _uiState.value = value
        }

    private val effectChannel = Channel<RegisterEffect>(Channel.BUFFERED)
    val effects: Flow<RegisterEffect> = effectChannel.receiveAsFlow()

    fun onEmailChange(value: String) {
        state = state.copy(email = value, emailErrorKey = null, formErrorKey = null, formErrorDetail = null)
    }

    fun onPasswordChange(value: String) {
        state = state.copy(
            password = value,
            passwordErrorKey = null,
            confirmErrorKey = null,
            formErrorKey = null,
            formErrorDetail = null,
        )
    }

    fun onConfirmChange(value: String) {
        state = state.copy(confirm = value, confirmErrorKey = null, formErrorKey = null, formErrorDetail = null)
    }

    fun submit() {
        if (state.isLoading) return
        val validation = ValidateCredentials.forRegister(state.email, state.password, state.confirm)
        if (!validation.isValid) {
            state =
                state.copy(
                    emailErrorKey = validation.errors[ValidateCredentials.Field.EMAIL],
                    passwordErrorKey = validation.errors[ValidateCredentials.Field.PASSWORD],
                    confirmErrorKey = validation.errors[ValidateCredentials.Field.CONFIRM],
                    formErrorKey = null,
                    formErrorDetail = null,
                )
            return
        }

        state = state.copy(isLoading = true, formErrorKey = null, formErrorDetail = null)
        viewModelScope.launch {
            when (val result = authRepository.registerWithEmail(state.email.trim(), state.password)) {
                is AuthResult.Success -> {
                    sessionStore.signIn(FirebaseIdentityMapper.toSessionInfo(result.value))
                    preferencesStore?.setExplicitSignOut(false)
                    state = state.copy(isLoading = false)
                    effectChannel.send(RegisterEffect.Registered)
                }

                is AuthResult.Failure -> {
                    when (result.code) {
                        AuthErrorCode.EMAIL_ALREADY_IN_USE -> {
                            state = state.copy(isLoading = false, emailErrorKey = AuthErrors.EMAIL_TAKEN)
                        }

                        AuthErrorCode.CREDENTIAL_ALREADY_IN_USE -> {
                            state = state.copy(
                                isLoading = false,
                                formErrorKey = AuthErrors.CREDENTIAL_IN_USE,
                            )
                        }

                        AuthErrorCode.WEAK_PASSWORD -> {
                            state = state.copy(isLoading = false, passwordErrorKey = AuthErrors.WEAK_PASSWORD)
                        }

                        else -> {
                            state = state.copy(
                                isLoading = false,
                                formErrorKey = AuthErrors.fromCode(result.code),
                                formErrorDetail = if (result.code == AuthErrorCode.PROVIDER_DISABLED) {
                                    result.detailCode
                                } else {
                                    null
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}
