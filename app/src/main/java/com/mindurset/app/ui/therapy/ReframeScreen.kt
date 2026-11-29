package com.mindurset.app.ui.therapy

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.mindurset.app.R
import com.mindurset.app.di.LocalAppContainer
import com.mindurset.app.domain.model.OutreachEntryPoint
import com.mindurset.app.domain.model.RiskLevel
import com.mindurset.app.ui.common.AppCard
import com.mindurset.app.ui.profile.MindTopBar
import com.mindurset.app.ui.safety.AsqPanel
import com.mindurset.app.ui.safety.CrisisContactViewModel
import com.mindurset.app.ui.safety.TrustedContactSheet
import com.mindurset.app.ui.safety.TrustedContactSheetMode
import com.mindurset.app.ui.theme.MutedGray
import com.mindurset.app.ui.theme.NavyInk
import com.mindurset.app.ui.theme.PaleBlue

/**
 * Three steps, each one stored as it is typed, then one small action. Back leaves the session open,
 * which is why reopening Therapy later resumes at the same step.
 */
@Composable
fun ReframeScreen(onBack: () -> Unit, onFinished: () -> Unit, onCrisis: (RiskLevel, Boolean) -> Unit = { _, _ -> }) {
    val container = LocalAppContainer.current
    val vm: ReframeViewModel = viewModel {
        ReframeViewModel(
            sessions = container.sessionRepository,
            actions = container.microActionRepository,
            sessionStore = container.sessionStore,
            generation = container.generationClient,
            summaryScheduler = container.summaryWorker,
            safetyRepository = container.safetyRepository,
        )
    }
    val state by vm.state.collectAsStateWithLifecycle()
    val crisis by vm.crisisLevel.collectAsStateWithLifecycle()
    val crisisThirdParty by vm.crisisThirdParty.collectAsStateWithLifecycle()
    val asq by vm.asq.collectAsStateWithLifecycle()
    val keyboardController = LocalSoftwareKeyboardController.current
    val contactViewModel: CrisisContactViewModel = viewModel {
        CrisisContactViewModel(
            repository = container.trustedContactRepository,
            sessionStore = container.sessionStore,
            safetyRepository = container.safetyRepository,
        )
    }
    val contactState by contactViewModel.state.collectAsStateWithLifecycle()
    var outreachSheetOpen by rememberSaveable { mutableStateOf(false) }
    val defaultOutreachDraft = stringResource(R.string.outreach_draft_default_reframe)

    // Clear the flag before navigating: coming back must not push the crisis card a second time.
    LaunchedEffect(crisis) {
        val level = crisis ?: return@LaunchedEffect
        vm.crisisAcknowledged()
        onCrisis(level, crisisThirdParty)
    }

    LaunchedEffect(asq != null) {
        if (asq != null) keyboardController?.hide()
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets(0),
        topBar = {
            MindTopBar(
                title = stringResource(R.string.reframe_title),
                onBack = onBack,
                navDescription = stringResource(R.string.reframe_back_cd),
            )
        },
    ) { innerPadding ->
        val asqState = asq
        if (asqState != null) {
            AsqPanel(
                state = asqState,
                onAnswer = vm::answerAsq,
                modifier = Modifier.padding(innerPadding).imePadding(),
            )
            return@Scaffold
        }
        Column(
            modifier =
            Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (state.finished) {
                FinishedCard(
                    onReachOut = {
                        contactViewModel.openOutreach(OutreachEntryPoint.REFRAME, defaultOutreachDraft)
                        outreachSheetOpen = true
                    },
                    onFinished = onFinished,
                )
                return@Column
            }

            Text(
                text =
                stringResource(
                    R.string.reframe_progress,
                    minOf(state.step + 1, ReframeViewModel.LAST_INPUT_STEP + 1),
                    ReframeViewModel.LAST_INPUT_STEP + 1,
                ),
                style = MaterialTheme.typography.labelLarge,
                color = MutedGray,
            )

            when {
                state.generating -> {
                    Text(
                        text = stringResource(R.string.reframe_generating),
                        style = MaterialTheme.typography.labelSmall,
                        color = NavyInk,
                        modifier =
                        Modifier
                            .background(PaleBlue, RoundedCornerShape(8.dp))
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }

                state.generated -> {
                    Text(
                        text = stringResource(R.string.reframe_grounded_label),
                        style = MaterialTheme.typography.labelSmall,
                        color = NavyInk,
                        modifier =
                        Modifier
                            .background(PaleBlue, RoundedCornerShape(8.dp))
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                    state.sources.firstOrNull()?.let { source ->
                        Text(
                            text = stringResource(R.string.reframe_based_on, moduleTitle(source)),
                            style = MaterialTheme.typography.bodySmall,
                            color = MutedGray,
                        )
                    }
                }

                else -> {
                    Text(
                        text = stringResource(R.string.reframe_offline_label),
                        style = MaterialTheme.typography.labelSmall,
                        color = NavyInk,
                        modifier =
                        Modifier
                            .background(PaleBlue, RoundedCornerShape(8.dp))
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                    Text(
                        text = stringResource(R.string.reframe_offline_note),
                        style = MaterialTheme.typography.bodySmall,
                        color = MutedGray,
                    )
                }
            }

            if (state.distortion.isNotBlank()) {
                Text(
                    text = stringResource(R.string.reframe_distortion, state.distortion),
                    style = MaterialTheme.typography.bodyMedium,
                    color = NavyInk,
                )
            }

            when (state.step) {
                0 ->
                    StepField(
                        title = stringResource(R.string.reframe_step1_title),
                        hint = stringResource(R.string.reframe_step1_hint),
                        value = state.thought,
                        onValueChange = vm::setThought,
                    )

                1 ->
                    StepField(
                        title = stringResource(R.string.reframe_step2_title),
                        hint = stringResource(R.string.reframe_step2_hint),
                        value = state.evidence,
                        onValueChange = vm::setEvidence,
                    )

                2 -> {
                    if (state.perspectives.isNotEmpty()) {
                        Text(
                            text = stringResource(R.string.reframe_perspectives_title),
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = NavyInk,
                        )
                        Text(
                            text = stringResource(R.string.reframe_step3_hint),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MutedGray,
                        )
                        state.perspectives.forEachIndexed { index, perspective ->
                            val chosen = state.alternative == perspective
                            OutlinedButton(
                                onClick = { vm.choosePerspective(index) },
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    text = perspective,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = if (chosen) NavyInk else MutedGray,
                                )
                            }
                        }
                    } else {
                        StepField(
                            title = stringResource(R.string.reframe_step3_title),
                            hint = stringResource(R.string.reframe_step3_hint),
                            value = state.alternative,
                            onValueChange = vm::setAlternative,
                        )
                    }
                }

                else -> {
                    Text(
                        text = stringResource(R.string.reframe_done_title),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = NavyInk,
                    )
                    AppCard {
                        Text(
                            text = state.alternative.ifBlank { state.thought },
                            style = MaterialTheme.typography.bodyLarge,
                            color = NavyInk,
                        )
                    }
                    Text(
                        text = stringResource(R.string.reframe_action_prompt),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MutedGray,
                    )
                    OutlinedTextField(
                        value = state.actionTitle,
                        onValueChange = vm::setAction,
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        label = { Text(stringResource(R.string.reframe_action_label)) },
                        placeholder = { Text(stringResource(R.string.reframe_action_placeholder)) },
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(2, 5, 10).forEach { minutes ->
                            FilterChip(
                                selected = state.minutes == minutes,
                                onClick = { vm.setMinutes(minutes) },
                                label = { Text(stringResource(R.string.reframe_minutes, minutes)) },
                            )
                        }
                    }
                }
            }

            state.error?.let { error ->
                Text(
                    text =
                    stringResource(
                        when (error) {
                            ReframeViewModel.Error.ThoughtRequired -> R.string.reframe_error_thought
                            ReframeViewModel.Error.EvidenceRequired -> R.string.reframe_error_evidence
                            ReframeViewModel.Error.AlternativeRequired -> R.string.reframe_error_alternative
                            ReframeViewModel.Error.ActionRequired -> R.string.reframe_error_action
                        },
                    ),
                    color = MaterialTheme.colorScheme.error,
                )
            }

            Spacer(Modifier.height(4.dp))
            Button(
                onClick = { if (state.step > ReframeViewModel.LAST_INPUT_STEP) vm.finish() else vm.next() },
                modifier = Modifier.fillMaxWidth().height(52.dp),
                shape = RoundedCornerShape(26.dp),
            ) {
                Text(
                    stringResource(
                        if (state.step > ReframeViewModel.LAST_INPUT_STEP) {
                            R.string.reframe_finish
                        } else {
                            R.string.reframe_continue
                        },
                    ),
                )
            }
            Spacer(Modifier.height(24.dp))
        }
    }

    if (outreachSheetOpen) {
        TrustedContactSheet(
            state = contactState,
            mode = TrustedContactSheetMode.OUTREACH,
            onDismiss = {
                outreachSheetOpen = false
                contactViewModel.dismissOutreach()
            },
            onStartEditing = contactViewModel::startEditing,
            onCancelEditing = contactViewModel::cancelEditing,
            onNameChange = contactViewModel::onNameChange,
            onPhoneChange = contactViewModel::onPhoneChange,
            onSave = contactViewModel::save,
            onDraftMessageChange = contactViewModel::onDraftMessageChange,
            sharePayload = contactViewModel::sharePayload,
            copyPayload = contactViewModel::copyPayload,
            onCopied = contactViewModel::onCopied,
            onShareFailed = contactViewModel::onShareFailed,
        )
    }
}

@Composable
private fun StepField(title: String, hint: String, value: String, onValueChange: (String) -> Unit) {
    Text(
        text = title,
        style = MaterialTheme.typography.titleLarge,
        fontWeight = FontWeight.SemiBold,
        color = NavyInk,
    )
    Text(text = hint, style = MaterialTheme.typography.bodyMedium, color = MutedGray)
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = Modifier.fillMaxWidth(),
        minLines = 3,
        placeholder = { Text(hint) },
    )
}

@Composable
private fun FinishedCard(onReachOut: () -> Unit, onFinished: () -> Unit) {
    Text(
        text = stringResource(R.string.reframe_saved_title),
        style = MaterialTheme.typography.titleLarge,
        fontWeight = FontWeight.SemiBold,
        color = NavyInk,
    )
    AppCard {
        Text(
            text = stringResource(R.string.reframe_saved_body),
            style = MaterialTheme.typography.bodyLarge,
            color = MutedGray,
        )
    }
    OutlinedButton(
        onClick = onReachOut,
        modifier = Modifier.fillMaxWidth().height(48.dp),
        shape = RoundedCornerShape(24.dp),
    ) {
        Text(stringResource(R.string.reframe_saved_outreach))
    }
    Button(
        onClick = onFinished,
        modifier = Modifier.fillMaxWidth().height(52.dp),
        shape = RoundedCornerShape(26.dp),
    ) {
        Text(stringResource(R.string.reframe_saved_done))
    }
}

/**
 * A corpus identifier such as `stress#what-stress-does-to-a-body` turned into the module name a
 * reader can recognise. The Worker cites sections, not titles, so the part before the hash is the
 * most honest label available without changing the frozen contract.
 */
internal fun moduleTitle(sourceId: String): String {
    val module = sourceId.substringBefore('#').replace('-', ' ')
    return module.replaceFirstChar { it.uppercase() }
}
