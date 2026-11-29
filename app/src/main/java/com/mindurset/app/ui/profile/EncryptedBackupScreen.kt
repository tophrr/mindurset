package com.mindurset.app.ui.profile

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.mindurset.app.R
import com.mindurset.app.di.LocalAppContainer
import com.mindurset.app.domain.backup.BackupErrorCode
import com.mindurset.app.domain.backup.BackupPreview
import com.mindurset.app.ui.common.AppCard
import com.mindurset.app.ui.common.SegmentedTabs
import com.mindurset.app.ui.theme.AppIcons
import com.mindurset.app.ui.theme.MutedGray
import com.mindurset.app.ui.theme.NavyDeep
import com.mindurset.app.ui.theme.NavyInk
import com.mindurset.app.ui.theme.PaleBlue
import com.mindurset.app.ui.theme.SuccessGreen
import com.mindurset.app.ui.theme.SurfaceWhite

@Composable
fun EncryptedBackupRoute(onBack: () -> Unit, onOpenJsonExport: () -> Unit = {}) {
    val container = LocalAppContainer.current
    val vm: EncryptedBackupViewModel = viewModel {
        EncryptedBackupViewModel(
            backupRepository = container.encryptedBackupRepository,
            sessionStore = container.sessionStore,
        )
    }
    val state by vm.uiState.collectAsStateWithLifecycle()

    EncryptedBackupScreen(
        state = state,
        onBack = onBack,
        onSelectTab = vm::selectTab,
        onBackupPassphraseChange = vm::onBackupPassphraseChange,
        onBackupConfirmChange = vm::onBackupConfirmChange,
        onIncludeJournalChange = vm::onIncludeJournalChange,
        onSubmitBackup = vm::submitBackup,
        onRestorePassphraseChange = vm::onRestorePassphraseChange,
        onFetchAndDecrypt = vm::fetchAndDecrypt,
        onConfirmRestore = vm::confirmRestore,
        onCancelRestorePreview = vm::cancelRestorePreview,
        onOpenJsonExport = onOpenJsonExport,
    )
}

@Composable
fun EncryptedBackupScreen(
    state: EncryptedBackupUiState,
    onBack: () -> Unit,
    onSelectTab: (Int) -> Unit,
    onBackupPassphraseChange: (String) -> Unit,
    onBackupConfirmChange: (String) -> Unit,
    onIncludeJournalChange: (Boolean) -> Unit,
    onSubmitBackup: () -> Unit,
    onRestorePassphraseChange: (String) -> Unit,
    onFetchAndDecrypt: () -> Unit,
    onConfirmRestore: () -> Unit,
    onCancelRestorePreview: () -> Unit,
    onOpenJsonExport: () -> Unit,
) {
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets(0),
        topBar = {
            MindTopBar(
                title = stringResource(R.string.backup_title),
                onBack = onBack,
                navDescription = stringResource(R.string.profile_back),
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            AppCard {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = stringResource(R.string.backup_intro_heading),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = NavyInk,
                    )
                    Text(
                        text = stringResource(R.string.backup_intro_body),
                        style = MaterialTheme.typography.bodyMedium,
                        color = NavyInk,
                    )
                    if (state.isAnonymous && !state.isLocalFallback) {
                        Text(
                            text = stringResource(R.string.backup_anonymous_notice),
                            style = MaterialTheme.typography.bodySmall,
                            color = NavyDeep,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
            }

            AppCard {
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    SegmentedTabs(
                        options = listOf(
                            stringResource(R.string.backup_tab_backup),
                            stringResource(R.string.backup_tab_restore),
                        ),
                        selectedIndex = state.selectedTab,
                        onSelect = onSelectTab,
                    )

                    if (state.selectedTab == 0) {
                        BackupTabContent(
                            state = state,
                            onPassphraseChange = onBackupPassphraseChange,
                            onConfirmChange = onBackupConfirmChange,
                            onIncludeJournalChange = onIncludeJournalChange,
                            onSubmit = onSubmitBackup,
                            onOpenJsonExport = onOpenJsonExport,
                        )
                    } else {
                        RestoreTabContent(
                            state = state,
                            onPassphraseChange = onRestorePassphraseChange,
                            onFetch = onFetchAndDecrypt,
                            onConfirmRestore = onConfirmRestore,
                            onCancelPreview = onCancelRestorePreview,
                        )
                    }
                }
            }

            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
private fun BackupTabContent(
    state: EncryptedBackupUiState,
    onPassphraseChange: (String) -> Unit,
    onConfirmChange: (String) -> Unit,
    onIncludeJournalChange: (Boolean) -> Unit,
    onSubmit: () -> Unit,
    onOpenJsonExport: () -> Unit,
) {
    PassphraseField(
        value = state.backupPassphrase,
        onValueChange = onPassphraseChange,
        label = stringResource(R.string.backup_passphrase_label),
        enabled = !state.isBusy,
        imeAction = ImeAction.Next,
    )
    PassphraseField(
        value = state.backupConfirmPassphrase,
        onValueChange = onConfirmChange,
        label = stringResource(R.string.backup_confirm_passphrase_label),
        enabled = !state.isBusy,
        imeAction = ImeAction.Done,
        onDone = onSubmit,
    )
    Text(
        text = stringResource(R.string.backup_passphrase_hint),
        style = MaterialTheme.typography.bodySmall,
        color = MutedGray,
    )

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .toggleable(
                value = state.includeJournal,
                enabled = !state.isBusy,
                role = Role.Checkbox,
                onValueChange = onIncludeJournalChange,
            )
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Checkbox(
            checked = state.includeJournal,
            onCheckedChange = null,
            enabled = !state.isBusy,
            colors = CheckboxDefaults.colors(
                checkedColor = NavyDeep,
                checkmarkColor = SurfaceWhite,
            ),
        )
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = stringResource(R.string.backup_include_journal_checkbox),
                style = MaterialTheme.typography.bodyMedium,
                color = NavyInk,
            )
            Text(
                text = stringResource(R.string.backup_include_journal_note),
                style = MaterialTheme.typography.bodySmall,
                color = MutedGray,
            )
        }
    }

    Button(
        onClick = onSubmit,
        enabled = !state.isBusy,
        modifier = Modifier.fillMaxWidth().height(48.dp),
        shape = RoundedCornerShape(24.dp),
    ) {
        Text(
            stringResource(
                if (state.backingUp) R.string.backup_action_uploading else R.string.backup_action_upload,
            ),
        )
    }

    state.backupError?.let { error ->
        BackupErrorBanner(stringResource(backupErrorRes(error)))
        if (error == BackupErrorCode.PAYLOAD_TOO_LARGE) {
            OutlinedButton(
                onClick = onOpenJsonExport,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(24.dp),
            ) {
                Text(stringResource(R.string.backup_open_json_export))
            }
        }
    }

    state.backupReceipt?.let { receipt ->
        val journalState = stringResource(
            if (receipt.includesJournal) {
                R.string.backup_journal_included
            } else {
                R.string.backup_journal_excluded
            },
        )
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = stringResource(R.string.backup_upload_success),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = SuccessGreen,
            )
            Text(
                text = stringResource(R.string.backup_upload_summary, receipt.createdAt, journalState),
                style = MaterialTheme.typography.bodySmall,
                color = MutedGray,
            )
        }
    }
}

@Composable
private fun RestoreTabContent(
    state: EncryptedBackupUiState,
    onPassphraseChange: (String) -> Unit,
    onFetch: () -> Unit,
    onConfirmRestore: () -> Unit,
    onCancelPreview: () -> Unit,
) {
    val preview = state.restorePreview
    if (preview == null) {
        PassphraseField(
            value = state.restorePassphrase,
            onValueChange = onPassphraseChange,
            label = stringResource(R.string.backup_passphrase_label),
            enabled = !state.isBusy,
            imeAction = ImeAction.Done,
            onDone = onFetch,
        )
        Text(
            text = stringResource(R.string.backup_restore_passphrase_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MutedGray,
        )
        Button(
            onClick = onFetch,
            enabled = !state.isBusy,
            modifier = Modifier.fillMaxWidth().height(48.dp),
            shape = RoundedCornerShape(24.dp),
        ) {
            Text(
                stringResource(
                    if (state.fetchingRestore) R.string.backup_action_fetching else R.string.backup_action_fetch,
                ),
            )
        }
    } else {
        RestorePreviewCard(
            preview = preview,
            applying = state.applyingRestore,
            onConfirm = onConfirmRestore,
            onCancel = onCancelPreview,
        )
    }

    state.restoreError?.let { error ->
        BackupErrorBanner(stringResource(backupErrorRes(error)))
    }

    state.restoredCounts?.let {
        Text(
            text = stringResource(R.string.backup_restore_success),
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            color = SuccessGreen,
        )
    }
}

@Composable
private fun RestorePreviewCard(
    preview: BackupPreview,
    applying: Boolean,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
) {
    val resources = LocalContext.current.resources
    val counts = preview.counts
    val checkInsText = resources.getQuantityString(R.plurals.backup_count_checkins, counts.checkIns, counts.checkIns)
    val sessionsText = resources.getQuantityString(
        R.plurals.backup_count_sessions,
        counts.reframeSessions,
        counts.reframeSessions,
    )
    val summariesText = resources.getQuantityString(
        R.plurals.backup_count_summaries,
        counts.sessionSummaries,
        counts.sessionSummaries,
    )
    val actionsText = resources.getQuantityString(
        R.plurals.backup_count_actions,
        counts.microActions,
        counts.microActions,
    )
    val contactsText = resources.getQuantityString(
        R.plurals.backup_count_contacts,
        counts.trustedContacts,
        counts.trustedContacts,
    )
    val consentsText = resources.getQuantityString(
        R.plurals.backup_count_consents,
        counts.consentRecords,
        counts.consentRecords,
    )
    val journalsText = resources.getQuantityString(
        R.plurals.backup_count_journals,
        counts.journalEntries,
        counts.journalEntries,
    )

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(PaleBlue)
            .padding(14.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = stringResource(R.string.backup_preview_heading),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = NavyInk,
            )
            Text(
                text = stringResource(R.string.backup_preview_created, preview.createdAt),
                style = MaterialTheme.typography.bodySmall,
                color = MutedGray,
            )
            Text(
                text = stringResource(
                    R.string.backup_preview_summary,
                    checkInsText,
                    sessionsText,
                    summariesText,
                ),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = NavyInk,
            )
            Text(
                text = stringResource(
                    R.string.backup_preview_details,
                    actionsText,
                    contactsText,
                    consentsText,
                ),
                style = MaterialTheme.typography.bodySmall,
                color = NavyInk,
            )
            Text(
                text = if (preview.includesJournal) {
                    stringResource(R.string.backup_preview_journal_included, journalsText)
                } else {
                    stringResource(R.string.backup_preview_journal_excluded)
                },
                style = MaterialTheme.typography.bodySmall,
                color = NavyDeep,
                fontWeight = FontWeight.Medium,
            )
            Text(
                text = stringResource(R.string.backup_preview_merge_rule),
                style = MaterialTheme.typography.bodySmall,
                color = MutedGray,
            )
        }
    }

    Button(
        onClick = onConfirm,
        enabled = !applying,
        modifier = Modifier.fillMaxWidth().height(48.dp),
        shape = RoundedCornerShape(24.dp),
    ) {
        Text(
            stringResource(
                if (applying) R.string.backup_action_restoring else R.string.backup_action_confirm_restore,
            ),
        )
    }
    TextButton(
        onClick = onCancel,
        enabled = !applying,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(stringResource(R.string.cancel))
    }
}

@Composable
private fun PassphraseField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    enabled: Boolean,
    imeAction: ImeAction,
    onDone: (() -> Unit)? = null,
) {
    // Passphrase visibility toggle is strictly ephemeral (never saved in Bundle via rememberSaveable).
    var visible by remember { mutableStateOf(false) }
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = Modifier.fillMaxWidth(),
        enabled = enabled,
        singleLine = true,
        shape = RoundedCornerShape(16.dp),
        label = { Text(label) },
        visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(
            keyboardType = KeyboardType.Password,
            imeAction = imeAction,
        ),
        keyboardActions = KeyboardActions(
            onDone = if (onDone != null) {
                { onDone() }
            } else {
                null
            },
        ),
        trailingIcon = {
            IconButton(
                onClick = { visible = !visible },
                modifier = Modifier.size(40.dp),
            ) {
                Icon(
                    imageVector = if (visible) AppIcons.EyeOff else AppIcons.Eye,
                    contentDescription = stringResource(
                        if (visible) R.string.auth_hide_password else R.string.auth_show_password,
                    ),
                    modifier = Modifier.size(20.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
    )
}

@Composable
private fun BackupErrorBanner(message: String) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
    ) {
        Text(
            text = message,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

@StringRes
private fun backupErrorRes(code: BackupErrorCode): Int = when (code) {
    BackupErrorCode.PASSPHRASE_REQUIRED -> R.string.backup_error_passphrase_required
    BackupErrorCode.PASSPHRASE_MISMATCH -> R.string.backup_error_passphrase_mismatch
    BackupErrorCode.WRONG_PASSPHRASE -> R.string.backup_error_wrong_passphrase
    BackupErrorCode.NOT_SIGNED_IN -> R.string.backup_error_not_signed_in
    BackupErrorCode.FIREBASE_UNAVAILABLE -> R.string.backup_error_firebase_unavailable
    BackupErrorCode.NETWORK_UNAVAILABLE -> R.string.backup_error_network
    BackupErrorCode.NO_BACKUP_FOUND -> R.string.backup_error_no_backup
    BackupErrorCode.UNSUPPORTED_VERSION -> R.string.backup_error_unsupported_version
    BackupErrorCode.CORRUPT_BACKUP -> R.string.backup_error_corrupt
    BackupErrorCode.PAYLOAD_TOO_LARGE -> R.string.backup_error_too_large
    BackupErrorCode.PERMISSION_DENIED -> R.string.backup_error_permission_denied
    BackupErrorCode.UNKNOWN -> R.string.backup_error_unknown
}
