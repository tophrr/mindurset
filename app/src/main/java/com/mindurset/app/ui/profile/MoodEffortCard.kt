package com.mindurset.app.ui.profile

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.mindurset.app.R
import com.mindurset.app.ui.common.AppCard
import com.mindurset.app.ui.common.SectionTitle
import com.mindurset.app.ui.dashboard.EffortDay
import com.mindurset.app.ui.theme.MutedGray
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/**
 * Recent effort, shown with the mood charts rather than on Home.
 *
 * The grid fills the card: each cell takes an equal share of the row width and stays square, so the
 * left and right edges line up with the card padding instead of leaving dead space on the right.
 */
@Composable
fun MoodEffortCard(days: List<EffortDay>, modifier: Modifier = Modifier) {
    AppCard(modifier = modifier) {
        SectionTitle(text = stringResource(R.string.dashboard_effort_title))
        Text(
            text = stringResource(R.string.dashboard_effort_subtitle),
            style = MaterialTheme.typography.bodySmall,
            color = MutedGray,
        )
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            days.chunked(7).forEach { week ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    week.forEach { day ->
                        EffortCell(
                            day = day,
                            modifier = Modifier
                                .weight(1f)
                                .aspectRatio(1f),
                        )
                    }
                    // A final short week keeps the column widths identical to a full week.
                    repeat(7 - week.size) {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .aspectRatio(1f),
                        )
                    }
                }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                stringResource(R.string.dashboard_effort_none),
                style = MaterialTheme.typography.labelSmall,
                color = MutedGray,
            )
            Text(
                stringResource(R.string.dashboard_effort_some),
                style = MaterialTheme.typography.labelSmall,
                color = MutedGray,
            )
            Text(
                stringResource(R.string.dashboard_effort_more),
                style = MaterialTheme.typography.labelSmall,
                color = MutedGray,
            )
            Text(
                stringResource(R.string.dashboard_effort_full),
                style = MaterialTheme.typography.labelSmall,
                color = MutedGray,
            )
        }
    }
}

@Composable
private fun EffortCell(day: EffortDay, modifier: Modifier = Modifier) {
    val date = remember(day.date) {
        DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).format(day.date)
    }
    val description = pluralStringResource(R.plurals.dashboard_effort_day, day.count, date, day.count)
    val alpha = when (day.count) {
        0 -> 0.08f
        1 -> 0.28f
        2 -> 0.58f
        else -> 1f
    }
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(6.dp))
            .background(MaterialTheme.colorScheme.primary.copy(alpha = alpha))
            .semantics { contentDescription = description },
    )
}
