package com.mindurset.app.ui.safety

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.mindurset.app.R
import com.mindurset.app.ui.theme.MutedGray
import com.mindurset.app.ui.theme.NavyDeep
import com.mindurset.app.ui.theme.NavyInk

enum class TrustedContactSheetMode {
    CRISIS,
    OUTREACH,
}

/**
 * Shared trusted-contact sheet:
 * - [TrustedContactSheetMode.CRISIS] (S-91): opened from the crisis card with direct call and SMS.
 * - [TrustedContactSheetMode.OUTREACH] (UC-14): opened from Home or the end of a Reframe session
 *   with an editable draft message, system share sheet (`ACTION_SEND`), and clipboard fallback.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TrustedContactSheet(
    state: TrustedContactState,
    onDismiss: () -> Unit,
    onStartEditing: () -> Unit,
    onCancelEditing: () -> Unit,
    onNameChange: (String) -> Unit,
    onPhoneChange: (String) -> Unit,
    onSave: () -> Unit,
    mode: TrustedContactSheetMode = TrustedContactSheetMode.CRISIS,
    onDraftMessageChange: (String) -> Unit = {},
    sharePayload: () -> String? = { state.draftMessage.takeIf { it.isNotBlank() } },
    copyPayload: () -> String? = { state.draftMessage.takeIf { it.isNotBlank() } },
    onCopied: () -> Unit = {},
    onShareFailed: () -> Unit = {},
) {
    val context = LocalContext.current
    val crisisMessageBody = stringResource(R.string.crisis_contact_message_body)
    val shareChooserTitle = stringResource(R.string.outreach_share_chooser)
    val copyLabel = stringResource(R.string.outreach_copy_label)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .imePadding()
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = stringResource(R.string.crisis_contact_title),
                style = MaterialTheme.typography.titleMedium,
                color = NavyInk,
            )
            val contact = state.contact
            if (contact == null || state.editing) {
                if (contact == null) {
                    Text(
                        text = stringResource(
                            if (mode == TrustedContactSheetMode.OUTREACH) {
                                R.string.outreach_contact_empty
                            } else {
                                R.string.crisis_contact_empty
                            },
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MutedGray,
                    )
                }
                OutlinedTextField(
                    value = state.name,
                    onValueChange = onNameChange,
                    label = { Text(stringResource(R.string.crisis_contact_name)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = state.phone,
                    onValueChange = onPhoneChange,
                    label = { Text(stringResource(R.string.crisis_contact_phone)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (state.invalid) {
                    Text(
                        text = stringResource(R.string.crisis_contact_invalid),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                Button(
                    onClick = onSave,
                    modifier = Modifier.fillMaxWidth().height(52.dp),
                    shape = RoundedCornerShape(26.dp),
                ) {
                    Text(stringResource(R.string.crisis_contact_save))
                }
                if (contact != null) {
                    TextButton(onClick = onCancelEditing, modifier = Modifier.height(48.dp)) {
                        Text(stringResource(R.string.crisis_contact_cancel))
                    }
                }
            } else {
                Text(
                    text = contact.name,
                    style = MaterialTheme.typography.titleLarge,
                    color = NavyInk,
                )
                Text(
                    text = contact.phone,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MutedGray,
                )
                if (mode == TrustedContactSheetMode.CRISIS) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                context.startActivity(
                                    Intent(Intent.ACTION_DIAL, Uri.parse("tel:${contact.phone}")),
                                )
                            },
                            modifier = Modifier.weight(1f).height(52.dp),
                            shape = RoundedCornerShape(26.dp),
                        ) {
                            Text(stringResource(R.string.crisis_contact_call))
                        }
                        Button(
                            onClick = {
                                context.startActivity(
                                    Intent(
                                        Intent.ACTION_SENDTO,
                                        Uri.parse("smsto:${contact.phone}"),
                                    ).putExtra("sms_body", crisisMessageBody),
                                )
                            },
                            modifier = Modifier.weight(1f).height(52.dp),
                            shape = RoundedCornerShape(26.dp),
                        ) {
                            Text(stringResource(R.string.crisis_contact_message))
                        }
                    }
                } else {
                    OutlinedTextField(
                        value = state.draftMessage,
                        onValueChange = onDraftMessageChange,
                        label = { Text(stringResource(R.string.outreach_draft_label)) },
                        placeholder = { Text(stringResource(R.string.outreach_draft_placeholder)) },
                        supportingText = { Text(stringResource(R.string.outreach_draft_hint)) },
                        minLines = 3,
                        maxLines = 6,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                val text = sharePayload() ?: return@Button
                                if (!shareOutreachText(context, shareChooserTitle, text)) {
                                    onShareFailed()
                                }
                            },
                            enabled = state.draftMessage.isNotBlank(),
                            modifier = Modifier.weight(1f).height(48.dp),
                            shape = RoundedCornerShape(24.dp),
                        ) {
                            Text(stringResource(R.string.outreach_share_button))
                        }
                        OutlinedButton(
                            onClick = {
                                val text = copyPayload() ?: return@OutlinedButton
                                if (copyOutreachText(context, copyLabel, text)) {
                                    onCopied()
                                }
                            },
                            enabled = state.draftMessage.isNotBlank(),
                            modifier = Modifier.weight(1f).height(48.dp),
                            shape = RoundedCornerShape(24.dp),
                        ) {
                            Text(stringResource(R.string.outreach_copy_button))
                        }
                    }
                    if (state.copied) {
                        Text(
                            text = stringResource(R.string.outreach_copied_confirmation),
                            style = MaterialTheme.typography.bodySmall,
                            color = NavyDeep,
                        )
                    }
                    if (state.shareUnavailable) {
                        Text(
                            text = stringResource(R.string.outreach_share_unavailable),
                            style = MaterialTheme.typography.bodySmall,
                            color = MutedGray,
                        )
                    }
                }
                TextButton(onClick = onStartEditing, modifier = Modifier.height(48.dp)) {
                    Text(stringResource(R.string.crisis_contact_change))
                }
            }
            Spacer(Modifier.height(12.dp))
        }
    }
}

private fun shareOutreachText(context: Context, chooserTitle: String, text: String): Boolean {
    val sendIntent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, text)
    }
    val chooser = Intent.createChooser(sendIntent, chooserTitle)
    if (context.findActivityOrNull() == null) {
        chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    return runCatching {
        context.startActivity(chooser)
        true
    }.getOrDefault(false)
}

private fun copyOutreachText(context: Context, label: String, text: String): Boolean = runCatching {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        ?: return false
    clipboard.setPrimaryClip(ClipData.newPlainText(label, text))
    true
}.getOrDefault(false)

private tailrec fun Context.findActivityOrNull(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivityOrNull()
    else -> null
}
