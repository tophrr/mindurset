package com.mindurset.app.ui.profile

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.mindurset.app.R
import com.mindurset.app.data.prefs.AppLocale
import com.mindurset.app.data.reminder.ReminderNotifier
import com.mindurset.app.di.LocalAppContainer
import com.mindurset.app.domain.auth.ValidateCredentials
import com.mindurset.app.ui.auth.AuthErrorBanner
import com.mindurset.app.ui.auth.AuthField
import com.mindurset.app.ui.auth.GoogleCredentialHelper
import com.mindurset.app.ui.auth.GoogleIdTokenResult
import com.mindurset.app.ui.auth.authErrorRes
import com.mindurset.app.ui.common.AppCard
import com.mindurset.app.ui.common.FloatingNavSpace
import com.mindurset.app.ui.common.LoadingState
import com.mindurset.app.ui.common.LogoutConfirmDialog
import com.mindurset.app.ui.common.SegmentedTabs
import com.mindurset.app.ui.theme.AppIcons
import com.mindurset.app.ui.theme.DangerRed
import com.mindurset.app.ui.theme.MutedGray
import com.mindurset.app.ui.theme.NavyDeep
import com.mindurset.app.ui.theme.NavyInk
import com.mindurset.app.ui.theme.PaleBlue
import com.mindurset.app.ui.theme.SurfaceWhite
import kotlinx.coroutines.launch

// ---------------------------------------------------------------------------
// Profile
// ---------------------------------------------------------------------------

@Composable
fun ProfileScreen(
    onEditProfile: () -> Unit,
    onSettings: () -> Unit,
    onDataConsent: () -> Unit,
    onCounsellorSummary: () -> Unit = {},
    onEncryptedBackup: () -> Unit = {},
    onLogout: () -> Unit,
    onOpenDrawer: () -> Unit,
) {
    val container = LocalAppContainer.current
    val vm: ProfileViewModel = viewModel {
        ProfileViewModel(
            container.profileRepository,
            container.authRepository,
            container.sessionStore,
            container.preferencesStore,
            container.checkInRepository,
            container.dashboardEffortRepository,
        )
    }
    val state by vm.uiState.collectAsStateWithLifecycle()
    val loggedOut by vm.loggedOut.collectAsStateWithLifecycle()
    var showLogoutDialog by rememberSaveable { mutableStateOf(false) }
    var moodTab by rememberSaveable { mutableIntStateOf(0) }

    LaunchedEffect(loggedOut) {
        if (loggedOut) onLogout()
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            MindTopBar(
                title = stringResource(R.string.profile_title),
                onOpenDrawer = onOpenDrawer,
                navDescription = stringResource(R.string.profile_open_menu),
            )
        },
    ) { innerPadding ->
        if (state.loading) {
            LoadingState(Modifier.padding(innerPadding), label = stringResource(R.string.loading))
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp)
                    .padding(top = 8.dp, bottom = 8.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                ProfileIdentityCard(
                    displayName = state.displayName.ifBlank { stringResource(R.string.profile_name_fallback) },
                    subtitle = when {
                        state.isLocalFallback -> stringResource(R.string.profile_account_local_badge)
                        state.isAnonymous -> stringResource(R.string.profile_account_anonymous_badge)
                        else -> state.email
                    },
                    memberSince = state.joinedAt?.let { formatMonthYear(it) },
                )

                ProfileAccountCard(
                    state = state,
                    onOpenLinkEmail = vm::openLinkEmailDialog,
                    onUpgradeGoogle = vm::upgradeWithGoogle,
                    onGoogleError = vm::reportGoogleError,
                    onResendVerification = vm::resendVerificationEmail,
                    onRefreshVerification = vm::refreshVerificationStatus,
                    onSendPasswordReset = vm::sendPasswordResetForCurrentUser,
                )

                AppCard(contentPadding = PaddingValues(vertical = 6.dp)) {
                    ProfileMenuRow(
                        icon = AppIcons.Edit,
                        label = stringResource(R.string.profile_edit_label),
                        onClick = onEditProfile,
                    )
                    ProfileMenuRow(
                        icon = AppIcons.Settings,
                        label = stringResource(R.string.profile_settings_label),
                        onClick = onSettings,
                    )
                    ProfileMenuRow(
                        icon = AppIcons.Share,
                        label = stringResource(R.string.counsellor_summary_menu_label),
                        onClick = onCounsellorSummary,
                    )
                    ProfileMenuRow(
                        icon = AppIcons.Shield,
                        label = stringResource(R.string.backup_menu_label),
                        onClick = onEncryptedBackup,
                    )
                }

                AppCard {
                    Column(verticalArrangement = Arrangement.spacedBy(18.dp)) {
                        SegmentedTabs(
                            options = listOf(
                                stringResource(R.string.profile_mood_weekly),
                                stringResource(R.string.profile_mood_monthly),
                            ),
                            selectedIndex = moodTab,
                            onSelect = { moodTab = it },
                        )
                        if (moodTab == 0) {
                            MoodWeeklyTrend(insights = state.weeklyTrend)
                        } else {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                MoodMonthlyCalendar(
                                    year = state.year,
                                    monthValue = state.monthValue,
                                    dayEmotions = state.dayEmotions,
                                    dayEffort = state.dayEffort,
                                )
                                Text(
                                    text = stringResource(R.string.profile_calendar_effort_hint),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MutedGray,
                                )
                            }
                        }
                    }
                }

                AppCard {
                    MoodBreakdownContent(
                        insights = state.breakdown,
                        windowDays = state.breakdownWindowDays,
                        onSelectWindow = vm::selectBreakdownWindow,
                    )
                }

                AppCard(contentPadding = PaddingValues(0.dp)) {
                    ProfileMenuRow(
                        icon = AppIcons.Logout,
                        label = stringResource(R.string.profile_logout),
                        onClick = { showLogoutDialog = true },
                        labelColor = DangerRed,
                        iconTint = DangerRed,
                        showChevron = false,
                    )
                }

                AppCard(contentPadding = PaddingValues(0.dp)) {
                    ProfileMenuRow(
                        icon = AppIcons.Settings,
                        label = stringResource(R.string.consent_title),
                        onClick = onDataConsent,
                    )
                }

                Spacer(Modifier.height(FloatingNavSpace))
            }
        }
    }

    if (showLogoutDialog) {
        LogoutDialog(
            onCancel = { showLogoutDialog = false },
            onKeepData = {
                showLogoutDialog = false
                vm.logout(deleteLocalData = false)
            },
            onDeleteData = {
                showLogoutDialog = false
                vm.logout(deleteLocalData = true)
            },
        )
    }

    if (state.account.showLinkEmailDialog) {
        LinkEmailDialog(
            account = state.account,
            onEmailChange = vm::onLinkEmailChange,
            onPasswordChange = vm::onLinkPasswordChange,
            onConfirmChange = vm::onLinkConfirmChange,
            onSubmit = vm::submitEmailUpgrade,
            onDismiss = vm::dismissLinkEmailDialog,
        )
    }
}

@Composable
private fun ProfileIdentityCard(displayName: String, subtitle: String, memberSince: String?) {
    val avatarDescription = stringResource(R.string.profile_avatar_description)
    AppCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(64.dp)
                    .clip(CircleShape)
                    .background(PaleBlue)
                    .clearAndSetSemantics { contentDescription = avatarDescription },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = initialOf(displayName),
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold,
                    color = NavyDeep,
                )
            }
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(start = 16.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Text(
                    text = displayName,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = NavyInk,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (subtitle.isNotBlank()) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MutedGray,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (memberSince != null) {
                    Text(
                        text = stringResource(R.string.profile_member_since, memberSince),
                        style = MaterialTheme.typography.bodySmall,
                        color = MutedGray,
                    )
                }
            }
        }
    }
}

@Composable
private fun ProfileAccountCard(
    state: ProfileUiState,
    onOpenLinkEmail: () -> Unit,
    onUpgradeGoogle: (String) -> Unit,
    onGoogleError: (com.mindurset.app.domain.auth.AuthErrorCode, String?) -> Unit,
    onResendVerification: () -> Unit,
    onRefreshVerification: () -> Unit,
    onSendPasswordReset: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val account = state.account

    AppCard {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            when {
                state.isAnonymous -> {
                    Text(
                        text = stringResource(R.string.profile_account_upgrade_title),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = NavyInk,
                    )
                    Text(
                        text = stringResource(R.string.profile_account_upgrade_body),
                        style = MaterialTheme.typography.bodySmall,
                        color = MutedGray,
                    )
                    Button(
                        onClick = onOpenLinkEmail,
                        enabled = !account.busy,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            stringResource(
                                if (account.busy) {
                                    R.string.profile_account_linking
                                } else {
                                    R.string.profile_account_link_email
                                },
                            ),
                        )
                    }
                    OutlinedButton(
                        onClick = {
                            scope.launch {
                                when (val tokenResult = GoogleCredentialHelper.requestGoogleIdToken(context)) {
                                    is GoogleIdTokenResult.Success -> onUpgradeGoogle(tokenResult.idToken)

                                    is GoogleIdTokenResult.Failure ->
                                        onGoogleError(tokenResult.code, tokenResult.detailCode)
                                }
                            }
                        },
                        enabled = !account.busy,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(stringResource(R.string.profile_account_link_google))
                    }
                }

                !state.emailVerified && state.email.isNotBlank() -> {
                    Text(
                        text = stringResource(R.string.profile_account_unverified_title),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = NavyInk,
                    )
                    Text(
                        text = stringResource(R.string.profile_account_unverified_body),
                        style = MaterialTheme.typography.bodySmall,
                        color = MutedGray,
                    )
                    Button(
                        onClick = onResendVerification,
                        enabled = !account.busy,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(stringResource(R.string.profile_account_resend_verification))
                    }
                    OutlinedButton(
                        onClick = onRefreshVerification,
                        enabled = !account.busy,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(stringResource(R.string.profile_account_check_verification))
                    }
                    TextButton(
                        onClick = onSendPasswordReset,
                        enabled = !account.busy,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(stringResource(R.string.profile_account_send_reset))
                    }
                }

                else -> {
                    Text(
                        text = stringResource(R.string.profile_section_account),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = NavyInk,
                    )
                    Surface(
                        color = PaleBlue,
                        shape = CircleShape,
                    ) {
                        Text(
                            text = stringResource(R.string.profile_account_verified_badge),
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            style = MaterialTheme.typography.labelMedium,
                            color = NavyDeep,
                        )
                    }
                    if (state.email.isNotBlank()) {
                        OutlinedButton(
                            onClick = onSendPasswordReset,
                            enabled = !account.busy,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(stringResource(R.string.profile_account_send_reset))
                        }
                    }
                }
            }

            account.notice?.let { notice ->
                val messageRes = when (notice) {
                    ProfileAccountNotice.UPGRADED -> R.string.profile_account_upgraded
                    ProfileAccountNotice.VERIFICATION_SENT -> R.string.profile_account_verification_sent
                    ProfileAccountNotice.STILL_UNVERIFIED -> R.string.profile_account_still_unverified
                    ProfileAccountNotice.RESET_SENT -> R.string.auth_reset_sent
                }
                Text(
                    text = stringResource(messageRes),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }

            account.errorKey?.let { key ->
                val base = stringResource(authErrorRes(key), ValidateCredentials.MIN_PASSWORD_LENGTH)
                AuthErrorBanner(account.errorDetail?.let { "$base\n$it" } ?: base)
            }
        }
    }
}

@Composable
private fun LinkEmailDialog(
    account: AccountSectionState,
    onEmailChange: (String) -> Unit,
    onPasswordChange: (String) -> Unit,
    onConfirmChange: (String) -> Unit,
    onSubmit: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.profile_account_link_email)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                AuthField(
                    value = account.linkEmail,
                    onValueChange = onEmailChange,
                    label = stringResource(R.string.auth_email_label),
                    errorKey = account.linkEmailErrorKey,
                    enabled = !account.busy,
                    keyboardType = KeyboardType.Email,
                    imeAction = ImeAction.Next,
                )
                AuthField(
                    value = account.linkPassword,
                    onValueChange = onPasswordChange,
                    label = stringResource(R.string.auth_password_label),
                    errorKey = account.linkPasswordErrorKey,
                    enabled = !account.busy,
                    keyboardType = KeyboardType.Password,
                    imeAction = ImeAction.Next,
                    isPassword = true,
                )
                AuthField(
                    value = account.linkConfirm,
                    onValueChange = onConfirmChange,
                    label = stringResource(R.string.auth_confirm_password_label),
                    errorKey = account.linkConfirmErrorKey,
                    enabled = !account.busy,
                    keyboardType = KeyboardType.Password,
                    imeAction = ImeAction.Done,
                    isPassword = true,
                    onDone = onSubmit,
                )
                account.linkFormErrorKey?.let { key ->
                    val base = stringResource(authErrorRes(key), ValidateCredentials.MIN_PASSWORD_LENGTH)
                    AuthErrorBanner(account.linkFormErrorDetail?.let { "$base\n$it" } ?: base)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onSubmit, enabled = !account.busy) {
                Text(stringResource(R.string.auth_create_account_action))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !account.busy) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}

/**
 * Confirmation for logging out. The data-preserving option is the primary action
 * and the destructive one is an explicit, separate tap, so nothing is deleted by
 * default or by a stray confirmation.
 */
@Composable
private fun LogoutDialog(onCancel: () -> Unit, onKeepData: () -> Unit, onDeleteData: () -> Unit) {
    LogoutConfirmDialog(
        title = stringResource(R.string.profile_logout_title),
        message = stringResource(R.string.profile_logout_message),
        keepLabel = stringResource(R.string.profile_logout_keep),
        cancelLabel = stringResource(R.string.profile_logout_cancel),
        deleteLabel = stringResource(R.string.profile_logout_delete),
        onKeepData = onKeepData,
        onCancel = onCancel,
        onDeleteData = onDeleteData,
    )
}

// ---------------------------------------------------------------------------
// Profile edit — display name only
// ---------------------------------------------------------------------------

@Composable
fun ProfileEditScreen(onSaved: () -> Unit, onBack: () -> Unit) {
    val container = LocalAppContainer.current
    val vm: ProfileEditViewModel = viewModel {
        ProfileEditViewModel(container.profileRepository, container.sessionStore)
    }
    val state by vm.uiState.collectAsStateWithLifecycle()

    LaunchedEffect(state.saved) {
        if (state.saved) onSaved()
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            MindTopBar(
                title = stringResource(R.string.profile_edit_title),
                onBack = onBack,
                navDescription = stringResource(R.string.profile_back),
            )
        },
    ) { innerPadding ->
        if (state.loading) {
            LoadingState(Modifier.padding(innerPadding), label = stringResource(R.string.loading))
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp)
                    .padding(top = 8.dp, bottom = 8.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                AppCard {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedTextField(
                            value = state.displayName,
                            onValueChange = vm::onDisplayNameChange,
                            label = { Text(stringResource(R.string.profile_field_display_name)) },
                            isError = state.nameError != null,
                            singleLine = true,
                            supportingText = {
                                Text(
                                    text = when (state.nameError) {
                                        NameError.REQUIRED -> stringResource(R.string.profile_error_name_required)

                                        NameError.LENGTH -> stringResource(R.string.profile_error_name_length)

                                        null -> stringResource(
                                            R.string.profile_name_counter,
                                            state.displayName.length,
                                        )
                                    },
                                    color = if (state.nameError != null) {
                                        MaterialTheme.colorScheme.error
                                    } else {
                                        MutedGray
                                    },
                                )
                            },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Text(
                            text = stringResource(R.string.profile_avatar_initial_note),
                            style = MaterialTheme.typography.bodySmall,
                            color = MutedGray,
                        )
                    }
                }

                Button(
                    onClick = vm::save,
                    enabled = !state.saving,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        stringResource(
                            if (state.saving) R.string.profile_saving else R.string.profile_save_button,
                        ),
                    )
                }

                Spacer(Modifier.height(FloatingNavSpace))
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Settings — the only home for reminder, reminder time, language and theme
// ---------------------------------------------------------------------------

@Composable
fun SettingsScreen(onBack: () -> Unit, onDataConsent: () -> Unit = onBack, onOpenMemory: () -> Unit = {}) {
    val container = LocalAppContainer.current
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val vm: SettingsViewModel = viewModel {
        SettingsViewModel(
            preferencesStore = container.preferencesStore,
            reminderScheduler = container.reminderScheduler,
        )
    }
    val state by vm.uiState.collectAsStateWithLifecycle()
    var showReminderTimePicker by rememberSaveable { mutableStateOf(false) }
    var showQuietStartPicker by rememberSaveable { mutableStateOf(false) }
    var showQuietEndPicker by rememberSaveable { mutableStateOf(false) }

    val notificationPermissionLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            vm.onNotificationPermissionResult(granted)
        }

    LaunchedEffect(context) {
        vm.syncPermissionStatus(ReminderNotifier.hasNotificationPermission(context))
    }

    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                vm.syncPermissionStatus(ReminderNotifier.hasNotificationPermission(context))
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            MindTopBar(
                title = stringResource(R.string.profile_settings_title),
                onBack = onBack,
                navDescription = stringResource(R.string.profile_back),
            )
        },
    ) { innerPadding ->
        if (state.loading) {
            LoadingState(Modifier.padding(innerPadding), label = stringResource(R.string.loading))
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp)
                    .padding(top = 8.dp, bottom = 8.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                SettingsSection(title = stringResource(R.string.profile_section_reminder)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = stringResource(R.string.profile_reminder_enabled),
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.bodyLarge,
                            color = NavyInk,
                        )
                        Switch(
                            checked = state.reminderEnabled,
                            onCheckedChange = { checked ->
                                if (!checked) {
                                    vm.onReminderToggleRequested(enabled = false, hasPermission = true)
                                } else if (ReminderNotifier.hasNotificationPermission(context)) {
                                    vm.onReminderToggleRequested(enabled = true, hasPermission = true)
                                } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                    notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                } else {
                                    vm.onNotificationPermissionResult(false)
                                }
                            },
                            colors = appSwitchColors(),
                        )
                    }
                    Text(
                        text = stringResource(R.string.profile_reminder_note),
                        style = MaterialTheme.typography.bodySmall,
                        color = MutedGray,
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = stringResource(R.string.profile_reminder_permission_label),
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.bodyMedium,
                            color = NavyInk,
                        )
                        val permissionLabelRes =
                            when (state.permissionStatus) {
                                NotificationPermissionStatus.GRANTED ->
                                    R.string.profile_reminder_permission_granted

                                NotificationPermissionStatus.NOT_GRANTED ->
                                    R.string.profile_reminder_permission_needed

                                NotificationPermissionStatus.DENIED ->
                                    R.string.profile_reminder_permission_denied_status
                            }
                        Text(
                            text = stringResource(permissionLabelRes),
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (state.permissionStatus == NotificationPermissionStatus.DENIED) {
                                DangerRed
                            } else {
                                MutedGray
                            },
                            fontWeight = FontWeight.Medium,
                        )
                    }
                    if (state.showPermissionDeniedExplanation) {
                        Text(
                            text = stringResource(R.string.profile_reminder_permission_denied_reason),
                            style = MaterialTheme.typography.bodySmall,
                            color = DangerRed,
                        )
                        OutlinedButton(
                            onClick = { openAppNotificationSettings(context) },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(stringResource(R.string.profile_reminder_open_settings))
                        }
                    }
                    SettingsTimeRow(
                        label = stringResource(R.string.profile_reminder_time),
                        value = stringResource(
                            R.string.profile_time_hm_value,
                            state.reminderHour,
                            state.reminderMinute,
                        ),
                        onClick = { showReminderTimePicker = true },
                    )
                    SettingsTimeRow(
                        label = stringResource(R.string.profile_quiet_start_label),
                        value = stringResource(R.string.profile_time_value, state.quietStartHour),
                        onClick = { showQuietStartPicker = true },
                    )
                    SettingsTimeRow(
                        label = stringResource(R.string.profile_quiet_end_label),
                        value = stringResource(R.string.profile_time_value, state.quietEndHour),
                        onClick = { showQuietEndPicker = true },
                    )
                    Text(
                        text = stringResource(R.string.profile_reminder_quiet_note),
                        style = MaterialTheme.typography.bodySmall,
                        color = MutedGray,
                    )
                    if (state.reminderEnabled && state.isReminderInQuietHours) {
                        Text(
                            text = stringResource(R.string.profile_reminder_in_quiet_warning),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }

                SettingsSection(title = stringResource(R.string.settings_memory_section)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = stringResource(R.string.settings_memory_enabled),
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.bodyLarge,
                            color = NavyInk,
                        )
                        Switch(
                            checked = state.memoryEnabled,
                            onCheckedChange = vm::setMemoryEnabled,
                            colors = appSwitchColors(),
                        )
                    }
                    Text(
                        text = stringResource(R.string.settings_memory_note),
                        style = MaterialTheme.typography.bodySmall,
                        color = MutedGray,
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onOpenMemory() }
                            .padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = stringResource(R.string.settings_memory_manage),
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.bodyLarge,
                            color = NavyDeep,
                            fontWeight = FontWeight.Medium,
                        )
                        Icon(
                            imageVector = AppIcons.ChevronRight,
                            contentDescription = null,
                            tint = MutedGray,
                        )
                    }
                }

                SettingsSection(title = stringResource(R.string.profile_language_label)) {
                    val context = LocalContext.current
                    val selectLanguage: (String) -> Unit = { code ->
                        if (code != state.language) {
                            vm.setLanguage(code) {
                                context.findActivity()?.let { activity ->
                                    AppLocale.applyLanguage(activity, code)
                                }
                            }
                        }
                    }
                    LanguageRow(
                        code = AppLocale.SYSTEM,
                        labelRes = R.string.profile_language_system,
                        selected = state.language,
                        onSelect = selectLanguage,
                    )
                    LanguageRow(
                        code = AppLocale.ENGLISH,
                        labelRes = R.string.profile_language_en,
                        selected = state.language,
                        onSelect = selectLanguage,
                    )
                    LanguageRow(
                        code = AppLocale.INDONESIAN,
                        labelRes = R.string.profile_language_id,
                        selected = state.language,
                        onSelect = selectLanguage,
                    )
                }

                SettingsSection(title = stringResource(R.string.profile_theme_label)) {
                    Text(
                        text = themeLabel(state.theme),
                        style = MaterialTheme.typography.bodyLarge,
                        color = NavyInk,
                    )
                    Text(
                        text = stringResource(R.string.profile_theme_coming_soon),
                        style = MaterialTheme.typography.bodySmall,
                        color = MutedGray,
                    )
                }

                Spacer(Modifier.height(FloatingNavSpace))
            }
        }
    }

    if (showReminderTimePicker) {
        ReminderTimePickerDialog(
            initialHour = state.reminderHour,
            initialMinute = state.reminderMinute,
            onConfirm = { hour, minute ->
                showReminderTimePicker = false
                vm.setReminderTime(hour, minute)
            },
            onDismiss = { showReminderTimePicker = false },
        )
    }

    if (showQuietStartPicker) {
        HourPickerDialog(
            initialHour = state.quietStartHour,
            titleRes = R.string.profile_quiet_start_picker_title,
            onConfirm = {
                showQuietStartPicker = false
                vm.setQuietStartHour(it)
            },
            onDismiss = { showQuietStartPicker = false },
        )
    }

    if (showQuietEndPicker) {
        HourPickerDialog(
            initialHour = state.quietEndHour,
            titleRes = R.string.profile_quiet_end_picker_title,
            onConfirm = {
                showQuietEndPicker = false
                vm.setQuietEndHour(it)
            },
            onDismiss = { showQuietEndPicker = false },
        )
    }
}

@Composable
private fun SettingsTimeRow(label: String, value: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodyLarge,
            color = NavyInk,
        )
        Text(
            text = value,
            color = MaterialTheme.colorScheme.primary,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

private fun openAppNotificationSettings(context: Context) {
    val intent =
        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
            putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    context.startActivity(intent)
}

@Composable
private fun appSwitchColors() = SwitchDefaults.colors(
    checkedThumbColor = SurfaceWhite,
    checkedTrackColor = NavyDeep,
    checkedBorderColor = NavyDeep,
    uncheckedThumbColor = SurfaceWhite,
    uncheckedTrackColor = MutedGray.copy(alpha = 0.55f),
    uncheckedBorderColor = MutedGray,
)

@Composable
private fun SettingsSection(title: String, content: @Composable () -> Unit) {
    AppCard {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = NavyInk,
            )
            content()
        }
    }
}

@Composable
private fun LanguageRow(code: String, labelRes: Int, selected: String, onSelect: (String) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onSelect(code) }
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected == code, onClick = { onSelect(code) })
        Text(
            text = stringResource(labelRes),
            modifier = Modifier.padding(start = 8.dp),
            style = MaterialTheme.typography.bodyLarge,
            color = NavyInk,
        )
    }
}

@Composable
private fun themeLabel(theme: String): String = when (theme) {
    "light" -> stringResource(R.string.profile_theme_value_light)
    "dark" -> stringResource(R.string.profile_theme_value_dark)
    else -> stringResource(R.string.profile_theme_value_system)
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
