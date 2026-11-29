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
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch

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

class RegisterViewModel(
    private val authRepository: AuthRepository,
    private val sessionStore: SessionStore,
    private val preferencesStore: PreferencesStore? = null,
) : ViewModel() {
    var uiState by mutableStateOf(RegisterUiState())
        private set

    private val effectChannel = Channel<RegisterEffect>(Channel.BUFFERED)
    val effects: Flow<RegisterEffect> = effectChannel.receiveAsFlow()

    fun onEmailChange(value: String) {
        uiState = uiState.copy(email = value, emailErrorKey = null, formErrorKey = null, formErrorDetail = null)
    }

    fun onPasswordChange(value: String) {
        uiState = uiState.copy(
            password = value,
            passwordErrorKey = null,
            confirmErrorKey = null,
            formErrorKey = null,
            formErrorDetail = null,
        )
    }

    fun onConfirmChange(value: String) {
        uiState = uiState.copy(confirm = value, confirmErrorKey = null, formErrorKey = null, formErrorDetail = null)
    }

    fun submit() {
        if (uiState.isLoading) return
        val validation = ValidateCredentials.forRegister(uiState.email, uiState.password, uiState.confirm)
        if (!validation.isValid) {
            uiState =
                uiState.copy(
                    emailErrorKey = validation.errors[ValidateCredentials.Field.EMAIL],
                    passwordErrorKey = validation.errors[ValidateCredentials.Field.PASSWORD],
                    confirmErrorKey = validation.errors[ValidateCredentials.Field.CONFIRM],
                    formErrorKey = null,
                    formErrorDetail = null,
                )
            return
        }

        uiState = uiState.copy(isLoading = true, formErrorKey = null, formErrorDetail = null)
        viewModelScope.launch {
            when (val result = authRepository.registerWithEmail(uiState.email.trim(), uiState.password)) {
                is AuthResult.Success -> {
                    sessionStore.signIn(FirebaseIdentityMapper.toSessionInfo(result.value))
                    preferencesStore?.setExplicitSignOut(false)
                    uiState = uiState.copy(isLoading = false)
                    effectChannel.send(RegisterEffect.Registered)
                }

                is AuthResult.Failure -> {
                    when (result.code) {
                        AuthErrorCode.EMAIL_ALREADY_IN_USE -> {
                            uiState = uiState.copy(isLoading = false, emailErrorKey = AuthErrors.EMAIL_TAKEN)
                        }

                        AuthErrorCode.CREDENTIAL_ALREADY_IN_USE -> {
                            uiState = uiState.copy(
                                isLoading = false,
                                formErrorKey = AuthErrors.CREDENTIAL_IN_USE,
                            )
                        }

                        AuthErrorCode.WEAK_PASSWORD -> {
                            uiState = uiState.copy(isLoading = false, passwordErrorKey = AuthErrors.WEAK_PASSWORD)
                        }

                        else -> {
                            uiState = uiState.copy(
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
