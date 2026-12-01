package com.mindurset.app.domain.recommend

/**
 * Stable ids for the dashboard recommendation checklist. This is the vocabulary the UI maps to
 * copy and the preference store persists, so an id must never change once it has shipped.
 */
object RecommendationIds {
    const val COOK_A_RECIPE = "cook"
    const val TALK_TO_SOMEONE = "connect"
    const val MEDITATE_AND_GRATITUDE = "meditate"
    const val LEARN_SOMETHING_NEW = "learn"
    const val READ_ONE_CHAPTER = "read"

    /** The neutral order the card shipped with; also what a first-run or empty day sees. */
    val DEFAULT =
        listOf(
            COOK_A_RECIPE,
            TALK_TO_SOMEONE,
            MEDITATE_AND_GRATITUDE,
            LEARN_SOMETHING_NEW,
            READ_ONE_CHAPTER,
        )
}

/**
 * Everything the dashboard knows locally about today.
 *
 * [moodScore] is [com.mindurset.app.domain.model.Emotion.score] of the newest check-in today
 * (1 = stressed, 2 = anxious, 3 = flat, 4 = calm, 5 = happy), or null when there is no check-in
 * yet. The rest are plain flags and a label, so the mapping below stays a pure function of local
 * data and never reads a clock, a database or the network itself.
 */
data class RecommendationInput(
    val moodScore: Int? = null,
    val completedActionToday: Boolean = false,
    val reframeActive: Boolean = false,
    val reframeCompletedToday: Boolean = false,
    /** Topic half of the most recent reframe source id: `stress#exam-pressure` becomes `stress`. */
    val reframeTopic: String? = null,
)

/**
 * Turns today's local signals into the order of the "Recommend for you" checklist.
 *
 * The rules, first match wins:
 * 1. Mood 1-2 (stressed or anxious): connection and self-compassion lead. At the low end of the
 *    scale the gentlest lift is another person, not another task, so talking to someone comes
 *    before meditation.
 * 2. Mood 3 (flat or tired): meditation and gratitude lead. A solo practice asks less of someone
 *    who is worn out than reaching out does, so those two swap places.
 * 3. A completed micro action today: one small, bounded step leads (a chapter), then a short
 *    lesson. Keeping momentum means staying small, never escalating the ask.
 * 4. A reframe active or completed today: self-compassion leads, because the person is already
 *    reflecting and the card must not open a second front.
 * 5. The topic of the last reframe source: `stress` and `rumination` lean on the same solo lead,
 *    `sleep` opens with a quiet, low-stimulation item instead of more input.
 * 6. Nothing known: the neutral order the card shipped with.
 *
 * Only the five ids in [RecommendationIds] are ever returned, each at most once, so the card can
 * neither grow nor repeat a row.
 */
object Recommendations {
    const val MAX_SUGGESTIONS = 5

    /** Emotion.STRESSED and Emotion.ANXIOUS. */
    const val DISTRESSED_MOOD_MAX = 2

    /** Emotion.LOW. */
    const val FLAT_MOOD_MAX = 3

    private const val TOPIC_STRESS = "stress"
    private const val TOPIC_RUMINATION = "rumination"
    private const val TOPIC_SLEEP = "sleep"

    /** Another person first, then self-compassion, then something quiet and small. */
    private val GENTLE_LEAD =
        listOf(
            RecommendationIds.TALK_TO_SOMEONE,
            RecommendationIds.MEDITATE_AND_GRATITUDE,
            RecommendationIds.READ_ONE_CHAPTER,
            RecommendationIds.COOK_A_RECIPE,
            RecommendationIds.LEARN_SOMETHING_NEW,
        )

    /** The same gentle pair the other way round: solo first when energy is merely low. */
    private val SOLO_LEAD =
        listOf(
            RecommendationIds.MEDITATE_AND_GRATITUDE,
            RecommendationIds.TALK_TO_SOMEONE,
            RecommendationIds.READ_ONE_CHAPTER,
            RecommendationIds.COOK_A_RECIPE,
            RecommendationIds.LEARN_SOMETHING_NEW,
        )

    /** After a finished action: one bounded step, one small lesson, nothing that grows the ask. */
    private val SMALL_STEP_LEAD =
        listOf(
            RecommendationIds.READ_ONE_CHAPTER,
            RecommendationIds.LEARN_SOMETHING_NEW,
            RecommendationIds.MEDITATE_AND_GRATITUDE,
            RecommendationIds.COOK_A_RECIPE,
            RecommendationIds.TALK_TO_SOMEONE,
        )

    /** Mid or just after a reframe: close the loop quietly instead of starting something new. */
    private val REFLECTIVE_LEAD =
        listOf(
            RecommendationIds.MEDITATE_AND_GRATITUDE,
            RecommendationIds.READ_ONE_CHAPTER,
            RecommendationIds.TALK_TO_SOMEONE,
            RecommendationIds.COOK_A_RECIPE,
            RecommendationIds.LEARN_SOMETHING_NEW,
        )

    /** A sleep topic is not helped by more input: low stimulation first, conversation last. */
    private val QUIET_LEAD =
        listOf(
            RecommendationIds.READ_ONE_CHAPTER,
            RecommendationIds.MEDITATE_AND_GRATITUDE,
            RecommendationIds.COOK_A_RECIPE,
            RecommendationIds.TALK_TO_SOMEONE,
            RecommendationIds.LEARN_SOMETHING_NEW,
        )

    fun suggest(input: RecommendationInput): List<String> {
        val mood = input.moodScore?.coerceIn(1, 5)
        val topic = input.reframeTopic?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        val order =
            when {
                mood != null && mood <= DISTRESSED_MOOD_MAX -> GENTLE_LEAD
                mood != null && mood <= FLAT_MOOD_MAX -> SOLO_LEAD
                input.completedActionToday -> SMALL_STEP_LEAD
                input.reframeActive || input.reframeCompletedToday -> REFLECTIVE_LEAD
                topic == TOPIC_STRESS || topic == TOPIC_RUMINATION -> SOLO_LEAD
                topic == TOPIC_SLEEP -> QUIET_LEAD
                else -> RecommendationIds.DEFAULT
            }
        return order.distinct().take(MAX_SUGGESTIONS)
    }
}

/**
 * Which suggestions were ticked, and the local day they belong to. [epochDay] is
 * [java.time.LocalDate.toEpochDay], stored next to the ids so a tick from yesterday can never be
 * read as today's.
 */
data class RecommendationChecks(val epochDay: Long? = null, val checkedIds: Set<String> = emptySet()) {
    /** The ticks that belong to [today]; anything stored for another day reads as unchecked. */
    fun checkedOn(today: Long): Set<String> = if (epochDay == today) checkedIds else emptySet()

    /**
     * Adds or removes [id] for [today]. Toggling on a new day starts from an empty set rather than
     * carrying yesterday's ticks over, which is the point of storing the day beside them.
     */
    fun toggled(today: Long, id: String): RecommendationChecks {
        val current = checkedOn(today)
        val next = if (id in current) current - id else current + id
        return RecommendationChecks(epochDay = today, checkedIds = next)
    }

    companion object {
        val EMPTY = RecommendationChecks()
    }
}
