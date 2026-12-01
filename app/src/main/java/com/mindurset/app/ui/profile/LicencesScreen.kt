package com.mindurset.app.ui.profile

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.mindurset.app.R
import com.mindurset.app.ui.common.AppCard
import com.mindurset.app.ui.common.SectionTitle
import com.mindurset.app.ui.theme.MutedGray
import com.mindurset.app.ui.theme.NavyInk

/**
 * Credits for every source the Companion's retrieval corpus carries. The WHO material is under
 * CC BY-NC-SA 3.0 IGO, which requires visible attribution and share-alike before a release build
 * ships it, so each source is named with its licence here; `CORPUS-NOTICE.md` holds the full text.
 */
@Composable
fun LicencesScreen(onBack: () -> Unit) {
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets(0),
        topBar = {
            MindTopBar(
                title = stringResource(R.string.licences_title),
                onBack = onBack,
                navDescription = stringResource(R.string.profile_back),
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            SectionTitle(stringResource(R.string.licences_section_sources))

            LicenceSourceCard(
                title = stringResource(R.string.licences_card_library_title),
                body = stringResource(R.string.licences_card_library_body),
            )
            LicenceSourceCard(
                title = stringResource(R.string.licences_dwm_title),
                body = stringResource(R.string.licences_dwm_body),
            )
            LicenceSourceCard(
                title = stringResource(R.string.licences_pmplus_title),
                body = stringResource(R.string.licences_pmplus_body),
                note = stringResource(R.string.licences_pmplus_translation_note),
            )
            LicenceSourceCard(
                title = stringResource(R.string.licences_thought_record_title),
                body = stringResource(R.string.licences_thought_record_body),
            )

            SectionTitle(stringResource(R.string.licences_section_notice))

            AppCard {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = stringResource(R.string.licences_notice_body),
                        style = MaterialTheme.typography.bodyMedium,
                        color = NavyInk,
                    )
                    Text(
                        text = stringResource(R.string.licences_notice_file),
                        style = MaterialTheme.typography.bodySmall,
                        color = MutedGray,
                    )
                }
            }
        }
    }
}

/** One source: what it is, who wrote it, and the licence it travels under. */
@Composable
private fun LicenceSourceCard(title: String, body: String, note: String? = null) {
    AppCard {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = NavyInk,
            )
            Text(
                text = body,
                style = MaterialTheme.typography.bodyMedium,
                color = NavyInk,
            )
            if (note != null) {
                Text(
                    text = note,
                    style = MaterialTheme.typography.bodySmall,
                    color = MutedGray,
                )
            }
        }
    }
}
