package com.mindurset.app.domain.recommend

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RecommendationsTest {
    private val gentleLead =
        listOf(
            RecommendationIds.TALK_TO_SOMEONE,
            RecommendationIds.MEDITATE_AND_GRATITUDE,
            RecommendationIds.READ_ONE_CHAPTER,
            RecommendationIds.COOK_A_RECIPE,
            RecommendationIds.LEARN_SOMETHING_NEW,
        )

    private val soloLead =
        listOf(
            RecommendationIds.MEDITATE_AND_GRATITUDE,
            RecommendationIds.TALK_TO_SOMEONE,
            RecommendationIds.READ_ONE_CHAPTER,
            RecommendationIds.COOK_A_RECIPE,
            RecommendationIds.LEARN_SOMETHING_NEW,
        )

    private val smallStepLead =
        listOf(
            RecommendationIds.READ_ONE_CHAPTER,
            RecommendationIds.LEARN_SOMETHING_NEW,
            RecommendationIds.MEDITATE_AND_GRATITUDE,
            RecommendationIds.COOK_A_RECIPE,
            RecommendationIds.TALK_TO_SOMEONE,
        )

    private val reflectiveLead =
        listOf(
            RecommendationIds.MEDITATE_AND_GRATITUDE,
            RecommendationIds.READ_ONE_CHAPTER,
            RecommendationIds.TALK_TO_SOMEONE,
            RecommendationIds.COOK_A_RECIPE,
            RecommendationIds.LEARN_SOMETHING_NEW,
        )

    private val quietLead =
        listOf(
            RecommendationIds.READ_ONE_CHAPTER,
            RecommendationIds.MEDITATE_AND_GRATITUDE,
            RecommendationIds.COOK_A_RECIPE,
            RecommendationIds.TALK_TO_SOMEONE,
            RecommendationIds.LEARN_SOMETHING_NEW,
        )

    @Test
    fun `no data keeps the neutral order the card shipped with`() {
        assertEquals(RecommendationIds.DEFAULT, Recommendations.suggest(RecommendationInput()))
        assertEquals(
            listOf(
                RecommendationIds.COOK_A_RECIPE,
                RecommendationIds.TALK_TO_SOMEONE,
                RecommendationIds.MEDITATE_AND_GRATITUDE,
                RecommendationIds.LEARN_SOMETHING_NEW,
                RecommendationIds.READ_ONE_CHAPTER,
            ),
            Recommendations.suggest(RecommendationInput()),
        )
    }

    @Test
    fun `a stressed day leads with connection, then self-compassion`() {
        assertEquals(gentleLead, Recommendations.suggest(RecommendationInput(moodScore = 1)))
    }

    @Test
    fun `an anxious day keeps the same gentle lead`() {
        assertEquals(gentleLead, Recommendations.suggest(RecommendationInput(moodScore = 2)))
    }

    @Test
    fun `a flat day leads with a solo practice before reaching out`() {
        assertEquals(soloLead, Recommendations.suggest(RecommendationInput(moodScore = 3)))
    }

    @Test
    fun `a finished action leads with one small bounded step`() {
        assertEquals(
            smallStepLead,
            Recommendations.suggest(RecommendationInput(moodScore = 4, completedActionToday = true)),
        )
        assertEquals(
            smallStepLead,
            Recommendations.suggest(RecommendationInput(completedActionToday = true)),
        )
    }

    @Test
    fun `low mood outranks a finished action`() {
        assertEquals(
            gentleLead,
            Recommendations.suggest(RecommendationInput(moodScore = 2, completedActionToday = true)),
        )
    }

    @Test
    fun `an active reframe leads with self-compassion`() {
        assertEquals(reflectiveLead, Recommendations.suggest(RecommendationInput(reframeActive = true)))
    }

    @Test
    fun `a reframe finished today leads with self-compassion`() {
        assertEquals(
            reflectiveLead,
            Recommendations.suggest(RecommendationInput(moodScore = 5, reframeCompletedToday = true)),
        )
    }

    @Test
    fun `a stress topic leans on the solo lead`() {
        assertEquals(soloLead, Recommendations.suggest(RecommendationInput(reframeTopic = "stress")))
        assertEquals(soloLead, Recommendations.suggest(RecommendationInput(reframeTopic = "rumination")))
    }

    @Test
    fun `a sleep topic does not open with conversation`() {
        assertEquals(quietLead, Recommendations.suggest(RecommendationInput(reframeTopic = "sleep")))
    }

    @Test
    fun `a finished action outranks a reframe topic`() {
        assertEquals(
            smallStepLead,
            Recommendations.suggest(RecommendationInput(completedActionToday = true, reframeTopic = "sleep")),
        )
    }

    @Test
    fun `unknown or missing topics fall back to the neutral order`() {
        assertEquals(RecommendationIds.DEFAULT, Recommendations.suggest(RecommendationInput(reframeTopic = "study")))
        assertEquals(RecommendationIds.DEFAULT, Recommendations.suggest(RecommendationInput(reframeTopic = "  ")))
        assertEquals(RecommendationIds.DEFAULT, Recommendations.suggest(RecommendationInput(reframeTopic = null)))
    }

    @Test
    fun `the topic match ignores case and padding`() {
        assertEquals(soloLead, Recommendations.suggest(RecommendationInput(reframeTopic = " Stress ")))
    }

    @Test
    fun `every list holds known ids once and never more than five`() {
        val inputs =
            listOf(1, 2, 3, 4, 5).flatMap { mood ->
                listOf(
                    RecommendationInput(moodScore = mood),
                    RecommendationInput(moodScore = mood, completedActionToday = true),
                    RecommendationInput(moodScore = mood, reframeActive = true),
                    RecommendationInput(moodScore = mood, reframeCompletedToday = true),
                    RecommendationInput(moodScore = mood, reframeTopic = "stress"),
                    RecommendationInput(moodScore = mood, reframeTopic = "sleep"),
                )
            } + listOf(RecommendationInput(), RecommendationInput(moodScore = 0), RecommendationInput(moodScore = 99))

        inputs.forEach { input ->
            val ids = Recommendations.suggest(input)
            assertEquals("safe ids for $input", ids, ids.distinct())
            assertTrue("at most five for $input", ids.size <= Recommendations.MAX_SUGGESTIONS)
            assertEquals("no blank card for $input", RecommendationIds.DEFAULT.size, ids.size)
            ids.forEach { id -> assertTrue("unknown id $id for $input", id in RecommendationIds.DEFAULT) }
        }
    }

    @Test
    fun `the stable ids are the five the preference store already knows`() {
        assertEquals(
            listOf("cook", "connect", "meditate", "learn", "read"),
            RecommendationIds.DEFAULT,
        )
    }

    @Test
    fun `yesterday's ticks read as unchecked today`() {
        val stored = RecommendationChecks(epochDay = 20_000L, checkedIds = setOf(RecommendationIds.COOK_A_RECIPE))

        assertEquals(setOf(RecommendationIds.COOK_A_RECIPE), stored.checkedOn(20_000L))
        assertEquals(emptySet<String>(), stored.checkedOn(20_001L))
    }

    @Test
    fun `ticking adds and un-ticking removes the same id`() {
        val first = RecommendationChecks.EMPTY.toggled(20_000L, RecommendationIds.READ_ONE_CHAPTER)
        assertEquals(setOf(RecommendationIds.READ_ONE_CHAPTER), first.checkedOn(20_000L))
        assertEquals(20_000L, first.epochDay)

        val second = first.toggled(20_000L, RecommendationIds.READ_ONE_CHAPTER)
        assertEquals(emptySet<String>(), second.checkedOn(20_000L))
    }

    @Test
    fun `the first tick of a new day starts from nothing`() {
        val yesterday =
            RecommendationChecks(
                epochDay = 20_000L,
                checkedIds = setOf(RecommendationIds.COOK_A_RECIPE, RecommendationIds.TALK_TO_SOMEONE),
            )

        val today = yesterday.toggled(20_001L, RecommendationIds.READ_ONE_CHAPTER)

        assertEquals(20_001L, today.epochDay)
        assertEquals(setOf(RecommendationIds.READ_ONE_CHAPTER), today.checkedOn(20_001L))
    }

    @Test
    fun `other ids for the same day survive a toggle`() {
        val start =
            RecommendationChecks(
                epochDay = 20_000L,
                checkedIds = setOf(RecommendationIds.COOK_A_RECIPE),
            )

        val next = start.toggled(20_000L, RecommendationIds.LEARN_SOMETHING_NEW)

        assertEquals(
            setOf(RecommendationIds.COOK_A_RECIPE, RecommendationIds.LEARN_SOMETHING_NEW),
            next.checkedOn(20_000L),
        )
    }
}
