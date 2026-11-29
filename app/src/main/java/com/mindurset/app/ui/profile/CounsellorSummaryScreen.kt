package com.mindurset.app.ui.profile

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.mindurset.app.R
import com.mindurset.app.di.LocalAppContainer
import com.mindurset.app.domain.usecase.BuildCounsellorSummary
import com.mindurset.app.domain.usecase.CounsellorSummaryCopy
import com.mindurset.app.ui.common.AppCard
import com.mindurset.app.ui.common.LoadingState
import com.mindurset.app.ui.theme.DangerRed
import com.mindurset.app.ui.theme.MutedGray
import com.mindurset.app.ui.theme.NavyDeep
import com.mindurset.app.ui.theme.NavyInk
import com.mindurset.app.ui.theme.PaleBlue
import com.mindurset.app.ui.theme.SurfaceWhite

/**
 * UC-19 one-page counsellor summary: previews the last two weeks, requires explicit consent
 * before enabling sharing, and sends plain text only via Android's share sheet.
 */
@Composable
fun CounsellorSummaryRoute(onBack: () -> Unit) {
    val container = LocalAppContainer.current
    val context = LocalContext.current
    val vm: CounsellorSummaryViewModel = viewModel {
        CounsellorSummaryViewModel(
            sessionStore = container.sessionStore,
            checkInRepository = container.checkInRepository,
            sessionRepository = container.sessionRepository,
            journalRepository = container.journalRepository,
            safetyRepository = container.safetyRepository,
            sessionSummaryRepository = container.sessionSummaryRepository,
            preferencesStore = container.preferencesStore,
        )
    }
    val state by vm.uiState.collectAsStateWithLifecycle()
    val shareSubject = stringResource(R.string.counsellor_summary_share_subject)
    val shareChooser = stringResource(R.string.counsellor_summary_share_chooser)
    var shareUnavailable by remember { mutableStateOf(false) }

    CounsellorSummaryContent(
        state = state,
        shareUnavailable = shareUnavailable,
        onBack = onBack,
        onConsentChanged = {
            shareUnavailable = false
            vm.setConsentChecked(it)
        },
        onShare = { summaryText ->
            shareUnavailable = !shareSummaryText(
                context = context,
                subject = shareSubject,
                chooserTitle = shareChooser,
                text = summaryText,
            )
        },
    )
}

@Composable
fun CounsellorSummaryContent(
    state: CounsellorSummaryUiState,
    shareUnavailable: Boolean,
    onBack: () -> Unit,
    onConsentChanged: (Boolean) -> Unit,
    onShare: (String) -> Unit,
) {
    val copy = rememberCounsellorSummaryCopy()
    val locale = LocalConfiguration.current.locales[0]
    val previewText = remember(state.summary, copy, locale) {
        BuildCounsellorSummary.formatText(
            summary = state.summary,
            copy = copy,
            locale = locale,
        )
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets(0),
        topBar = {
            MindTopBar(
                title = stringResource(R.string.counsellor_summary_title),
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
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                AppCard {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            text = stringResource(R.string.counsellor_summary_intro_heading),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = NavyInk,
                        )
                        Text(
                            text = stringResource(R.string.counsellor_summary_intro_body),
                            style = MaterialTheme.typography.bodyMedium,
                            color = NavyInk,
                        )
                        Text(
                            text = stringResource(R.string.counsellor_summary_privacy_note),
                            style = MaterialTheme.typography.bodySmall,
                            color = NavyDeep,
                            fontWeight = FontWeight.Medium,
                        )
                        if (state.summary.isEmpty) {
                            Text(
                                text = stringResource(R.string.counsellor_summary_empty_notice),
                                style = MaterialTheme.typography.bodySmall,
                                color = MutedGray,
                            )
                        } else if (state.summary.sessionSummaries.isEmpty()) {
                            Text(
                                text = stringResource(R.string.counsellor_summary_no_summaries_notice),
                                style = MaterialTheme.typography.bodySmall,
                                color = MutedGray,
                            )
                        }
                    }
                }

                AppCard {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(
                            text = stringResource(R.string.counsellor_summary_preview_heading),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = NavyInk,
                        )
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(PaleBlue)
                                .padding(14.dp),
                        ) {
                            Text(
                                text = previewText,
                                style = MaterialTheme.typography.bodyMedium,
                                color = NavyInk,
                            )
                        }
                    }
                }

                AppCard {
                    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .toggleable(
                                    value = state.consentChecked,
                                    enabled = !state.summary.isEmpty,
                                    role = Role.Checkbox,
                                    onValueChange = onConsentChanged,
                                )
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Checkbox(
                                checked = state.consentChecked,
                                onCheckedChange = null,
                                enabled = !state.summary.isEmpty,
                                colors = CheckboxDefaults.colors(
                                    checkedColor = NavyDeep,
                                    checkmarkColor = SurfaceWhite,
                                ),
                            )
                            Text(
                                text = stringResource(R.string.counsellor_summary_consent_label),
                                style = MaterialTheme.typography.bodyMedium,
                                color = if (state.summary.isEmpty) MutedGray else NavyInk,
                            )
                        }

                        Button(
                            onClick = { onShare(previewText) },
                            enabled = state.canShare,
                            modifier = Modifier.fillMaxWidth().height(48.dp),
                            shape = RoundedCornerShape(24.dp),
                        ) {
                            Text(stringResource(R.string.counsellor_summary_share_button))
                        }

                        if (shareUnavailable) {
                            Text(
                                text = stringResource(R.string.counsellor_summary_share_unavailable),
                                style = MaterialTheme.typography.bodySmall,
                                color = DangerRed,
                            )
                        }
                    }
                }

                Spacer(Modifier.height(16.dp))
            }
        }
    }
}

@Composable
private fun rememberCounsellorSummaryCopy(): CounsellorSummaryCopy {
    val resources = LocalContext.current.resources
    val configuration = LocalConfiguration.current
    return remember(resources, configuration) {
        CounsellorSummaryCopy(
            headerTitle = resources.getString(R.string.counsellor_summary_doc_title),
            periodLine = { start, end ->
                resources.getString(R.string.counsellor_summary_period, start, end)
            },
            emptySummary = resources.getString(R.string.counsellor_summary_empty_body),
            checkInsCount = { count ->
                resources.getString(R.string.counsellor_summary_checkins_count, count)
            },
            checkInsNone = resources.getString(R.string.counsellor_summary_checkins_none),
            singleCheckInLine = { date ->
                resources.getString(R.string.counsellor_summary_single_checkin, date)
            },
            singleCheckInIntensityLine = { weekNumber, start, end, avg ->
                resources.getString(
                    R.string.counsellor_summary_single_intensity,
                    weekNumber,
                    start,
                    end,
                    avg,
                )
            },
            singleCheckInFooter = resources.getString(R.string.counsellor_summary_single_footer),
            weeklyIntensityHeading = resources.getString(R.string.counsellor_summary_weekly_heading),
            weeklyIntensityItem = { weekNumber, start, end, avg, count ->
                resources.getQuantityString(
                    R.plurals.counsellor_summary_weekly_intensity_item,
                    count,
                    weekNumber,
                    start,
                    end,
                    avg,
                    count,
                )
            },
            moodTrendLine = { trend ->
                resources.getString(R.string.counsellor_summary_trend_line, trend)
            },
            trendImproving = resources.getString(R.string.counsellor_summary_trend_improving),
            trendSteady = resources.getString(R.string.counsellor_summary_trend_steady),
            trendDipping = resources.getString(R.string.counsellor_summary_trend_dipping),
            trendInsufficientSingle = resources.getString(R.string.counsellor_summary_trend_insufficient_single),
            trendInsufficient = resources.getString(R.string.counsellor_summary_trend_insufficient),
            activityHeading = resources.getString(R.string.counsellor_summary_activity_heading),
            completedReframesItem = { count ->
                resources.getString(R.string.counsellor_summary_reframes_item, count)
            },
            journalEntriesItem = { count ->
                resources.getString(R.string.counsellor_summary_journals_item, count)
            },
            safetyHeading = resources.getString(R.string.counsellor_summary_safety_heading),
            safetyLevelItem = { level, count ->
                resources.getString(R.string.counsellor_summary_safety_item, level, count)
            },
            sessionSummariesHeading = resources.getString(R.string.counsellor_summary_sessions_heading),
            sessionSummaryItem = { date, text ->
                resources.getString(R.string.counsellor_summary_session_item, date, text)
            },
            sessionSummariesEmpty = resources.getString(R.string.counsellor_summary_sessions_empty),
            sessionSummariesEmptyMemoryOff = resources.getString(
                R.string.counsellor_summary_sessions_empty_memory_off,
            ),
        )
    }
}

private fun shareSummaryText(context: Context, subject: String, chooserTitle: String, text: String): Boolean {
    val sendIntent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_SUBJECT, subject)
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

private tailrec fun Context.findActivityOrNull(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivityOrNull()
    else -> null
}
