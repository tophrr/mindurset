package com.mindurset.app.ui.auth

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.mindurset.app.R
import com.mindurset.app.di.LocalAppContainer
import com.mindurset.app.domain.auth.ValidateCredentials
import kotlinx.coroutines.launch

@Composable
fun LoginScreen(
    onSignedIn: () -> Unit,
    onRegister: () -> Unit,
    onSkip: () -> Unit,
    initialErrorKey: String? = null,
    initialErrorDetail: String? = null,
) {
    val container = LocalAppContainer.current
    val loginViewModel: LoginViewModel = viewModel {
        LoginViewModel(
            authRepository = container.authRepository,
            sessionStore = container.sessionStore,
            preferencesStore = container.preferencesStore,
            initialErrorKey = initialErrorKey,
            initialErrorDetail = initialErrorDetail,
        )
    }
    val state = loginViewModel.uiState
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var showResetDialog by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(loginViewModel) {
        loginViewModel.effects.collect { effect ->
            when (effect) {
                LoginEffect.SignedIn -> onSignedIn()
                LoginEffect.Skipped -> onSkip()
            }
        }
    }

    AuthScreenFrame {
        AuthHeading(
            title = stringResource(R.string.auth_login_title),
            subtitle = stringResource(R.string.auth_login_subtitle),
        )

        AuthField(
            value = state.email,
            onValueChange = loginViewModel::onEmailChange,
            label = stringResource(R.string.auth_email_label),
            errorKey = state.emailErrorKey,
            enabled = !state.isLoading,
            keyboardType = KeyboardType.Email,
            imeAction = ImeAction.Next,
        )

        AuthField(
            value = state.password,
            onValueChange = loginViewModel::onPasswordChange,
            label = stringResource(R.string.auth_password_label),
            errorKey = state.passwordErrorKey,
            enabled = !state.isLoading,
            keyboardType = KeyboardType.Password,
            imeAction = ImeAction.Done,
            isPassword = true,
            onDone = loginViewModel::submit,
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
        ) {
            TextButton(
                onClick = {
                    loginViewModel.prepareResetDialog()
                    showResetDialog = true
                },
                enabled = !state.isLoading,
            ) {
                Text(text = stringResource(R.string.auth_forgot_password))
            }
        }

        state.formErrorKey?.let { key ->
            val base = stringResource(authErrorRes(key), ValidateCredentials.MIN_PASSWORD_LENGTH)
            val full = state.formErrorDetail?.let { "$base\n$it" } ?: base
            AuthErrorBanner(full)
        }

        AuthPrimaryButton(
            label = stringResource(R.string.auth_sign_in),
            loadingLabel = stringResource(R.string.auth_signing_in),
            loading = state.isLoading,
            onClick = loginViewModel::submit,
        )

        AuthSecondaryButton(
            label = stringResource(R.string.auth_sign_in_google),
            enabled = !state.isLoading,
            onClick = {
                scope.launch {
                    when (val tokenResult = GoogleCredentialHelper.requestGoogleIdToken(context)) {
                        is GoogleIdTokenResult.Success -> loginViewModel.signInWithGoogle(tokenResult.idToken)

                        is GoogleIdTokenResult.Failure ->
                            loginViewModel.reportGoogleError(tokenResult.code, tokenResult.detailCode)
                    }
                }
            },
        )

        AuthSecondaryButton(
            label = stringResource(R.string.auth_continue_without_account),
            enabled = !state.isLoading,
            onClick = loginViewModel::continueAsGuest,
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.auth_no_account_prompt),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TextButton(onClick = onRegister, enabled = !state.isLoading) {
                Text(
                    text = stringResource(R.string.auth_create_account),
                    modifier = Modifier.padding(start = 4.dp),
                )
            }
        }
    }

    if (showResetDialog) {
        PasswordResetDialog(
            email = state.resetEmail,
            emailErrorKey = state.resetEmailErrorKey,
            sending = state.resetSending,
            sent = state.resetSent,
            errorKey = state.resetErrorKey,
            errorDetail = state.resetErrorDetail,
            onEmailChange = loginViewModel::onResetEmailChange,
            onSend = loginViewModel::sendPasswordReset,
            onDismiss = { showResetDialog = false },
        )
    }
}

@Composable
private fun PasswordResetDialog(
    email: String,
    emailErrorKey: String?,
    sending: Boolean,
    sent: Boolean,
    errorKey: String?,
    errorDetail: String?,
    onEmailChange: (String) -> Unit,
    onSend: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.auth_reset_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = stringResource(R.string.auth_reset_subtitle),
                    style = MaterialTheme.typography.bodyMedium,
                )
                AuthField(
                    value = email,
                    onValueChange = onEmailChange,
                    label = stringResource(R.string.auth_email_label),
                    errorKey = emailErrorKey,
                    enabled = !sending,
                    keyboardType = KeyboardType.Email,
                    imeAction = ImeAction.Done,
                    onDone = onSend,
                )
                if (sent) {
                    Text(
                        text = stringResource(R.string.auth_reset_sent),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                errorKey?.let { key ->
                    val base = stringResource(authErrorRes(key), ValidateCredentials.MIN_PASSWORD_LENGTH)
                    AuthErrorBanner(errorDetail?.let { "$base\n$it" } ?: base)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onSend, enabled = !sending) {
                Text(stringResource(R.string.auth_reset_send))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}

@Composable
fun RegisterScreen(onRegistered: () -> Unit, onBack: () -> Unit) {
    val container = LocalAppContainer.current
    val registerViewModel: RegisterViewModel = viewModel {
        RegisterViewModel(
            authRepository = container.authRepository,
            sessionStore = container.sessionStore,
            preferencesStore = container.preferencesStore,
        )
    }
    val state = registerViewModel.uiState

    LaunchedEffect(registerViewModel) {
        registerViewModel.effects.collect { effect ->
            when (effect) {
                RegisterEffect.Registered -> onRegistered()
            }
        }
    }

    AuthScreenFrame {
        AuthHeading(
            title = stringResource(R.string.auth_register_title),
            subtitle = stringResource(R.string.auth_register_subtitle),
        )

        AuthField(
            value = state.email,
            onValueChange = registerViewModel::onEmailChange,
            label = stringResource(R.string.auth_email_label),
            errorKey = state.emailErrorKey,
            enabled = !state.isLoading,
            keyboardType = KeyboardType.Email,
            imeAction = ImeAction.Next,
        )

        AuthField(
            value = state.password,
            onValueChange = registerViewModel::onPasswordChange,
            label = stringResource(R.string.auth_password_label),
            errorKey = state.passwordErrorKey,
            enabled = !state.isLoading,
            keyboardType = KeyboardType.Password,
            imeAction = ImeAction.Next,
            isPassword = true,
        )

        AuthField(
            value = state.confirm,
            onValueChange = registerViewModel::onConfirmChange,
            label = stringResource(R.string.auth_confirm_password_label),
            errorKey = state.confirmErrorKey,
            enabled = !state.isLoading,
            keyboardType = KeyboardType.Password,
            imeAction = ImeAction.Done,
            isPassword = true,
            onDone = registerViewModel::submit,
        )

        state.formErrorKey?.let { key ->
            val base = stringResource(authErrorRes(key), ValidateCredentials.MIN_PASSWORD_LENGTH)
            AuthErrorBanner(state.formErrorDetail?.let { "$base\n$it" } ?: base)
        }

        AuthPrimaryButton(
            label = stringResource(R.string.auth_create_account_action),
            loadingLabel = stringResource(R.string.auth_creating_account),
            loading = state.isLoading,
            onClick = registerViewModel::submit,
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.auth_have_account_prompt),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TextButton(onClick = onBack, enabled = !state.isLoading) {
                Text(
                    text = stringResource(R.string.auth_back_to_login),
                    modifier = Modifier.padding(start = 4.dp),
                )
            }
        }
    }
}
