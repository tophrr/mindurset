package com.mindurset.app.ui.profile

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.mindurset.app.R
import com.mindurset.app.domain.model.CheckIn
import com.mindurset.app.domain.model.Emotion
import com.mindurset.app.domain.usecase.BuildMoodInsights
import com.mindurset.app.domain.usecase.MoodInsights
import com.mindurset.app.ui.theme.MindUrSetTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

@RunWith(AndroidJUnit4::class)
class MoodWeeklyTrendTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun emptySeriesShowsEmptyPanelInsteadOfChart() {
        composeRule.setContent {
            MindUrSetTheme {
                MoodWeeklyTrend(insights = MoodInsights.empty(BuildMoodInsights.WEEKLY_WINDOW_DAYS))
            }
        }

        composeRule.onNodeWithText(context.getString(R.string.profile_mood_week_empty)).assertIsDisplayed()
        composeRule.onNodeWithContentDescription(context.getString(R.string.profile_mood_week_cd)).assertDoesNotExist()
        composeRule.onNodeWithText(context.getString(R.string.profile_mood_week_latest_caption)).assertDoesNotExist()
    }

    @Test
    fun populatedSeriesShowsChartAndHidesEmptyPanel() {
        val now = Instant.parse("2026-11-28T10:00:00Z")
        val clock = Clock.fixed(now, ZoneOffset.UTC)
        val insights =
            BuildMoodInsights.build(
                checkIns =
                listOf(
                    CheckIn(
                        id = "c1",
                        userId = "u1",
                        emotion = Emotion.CALM,
                        intensity = 4,
                        note = null,
                        createdAt = now.toEpochMilli(),
                    ),
                ),
                windowDays = BuildMoodInsights.WEEKLY_WINDOW_DAYS,
                clock = clock,
            )

        composeRule.setContent {
            MindUrSetTheme {
                MoodWeeklyTrend(insights = insights)
            }
        }

        composeRule.onNodeWithText(context.getString(R.string.profile_mood_week_empty)).assertDoesNotExist()
        composeRule.onNodeWithContentDescription(context.getString(R.string.profile_mood_week_cd)).assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.profile_mood_week_latest_caption)).assertIsDisplayed()
    }
}
