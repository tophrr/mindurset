package com.mindurset.app.seed

import com.mindurset.app.domain.model.CheckIn
import com.mindurset.app.domain.model.Emotion
import com.mindurset.app.domain.model.JournalEntry
import com.mindurset.app.domain.model.MicroAction
import com.mindurset.app.domain.model.OnboardingBaseline
import com.mindurset.app.domain.model.OnboardingFocus
import com.mindurset.app.domain.model.ReframeSession
import com.mindurset.app.domain.model.RiskLevel
import com.mindurset.app.domain.model.SafetyEvent
import com.mindurset.app.domain.model.SessionMessage
import com.mindurset.app.domain.model.SessionSummary
import com.mindurset.app.domain.model.SleepQuality
import com.mindurset.app.domain.model.SupportLevel
import java.time.Instant
import java.time.ZoneId

/**
 * Deterministic thirty day demo history for a handset that has to look used during a demonstration.
 *
 * This file is in the debug source set on purpose: no release build can carry it, and nothing in
 * `main` imports it. Every string carries [SYNTHETIC] so a row from here can never be mistaken for
 * something a person wrote, and no safety event rises above L1 because a demo should look like
 * someone doing the work, not like someone in a crisis.
 */
object DemoSeed {
    const val PREFIX = "seed-"
    const val SYNTHETIC = "[synthetic]"
    const val DAYS = 30

    /** 38 check-ins across thirty days, two on the days listed in [EXTRA_DAYS]. */
    private val intensityByDay = intArrayOf(
        8, 8, 7, 7, 7, 6, 7, 6, 6, 5,
        6, 6, 5, 7, 5, 5, 6, 4, 5, 5,
        4, 5, 4, 4, 3, 4, 3, 3, 4, 3,
    )

    private val emotionByDay = arrayOf(
        Emotion.ANXIOUS, Emotion.STRESSED, Emotion.ANXIOUS, Emotion.LOW, Emotion.STRESSED,
        Emotion.ANXIOUS, Emotion.LOW, Emotion.STRESSED, Emotion.ANXIOUS, Emotion.LOW,
        Emotion.ANXIOUS, Emotion.LOW, Emotion.CALM, Emotion.STRESSED, Emotion.LOW,
        Emotion.ANXIOUS, Emotion.CALM, Emotion.LOW, Emotion.CALM, Emotion.LOW,
        Emotion.CALM, Emotion.CALM, Emotion.HAPPY, Emotion.LOW, Emotion.CALM,
        Emotion.HAPPY, Emotion.CALM, Emotion.HAPPY, Emotion.CALM, Emotion.HAPPY,
    )

    private val EXTRA_DAYS = intArrayOf(3, 7, 11, 16, 20, 24, 27, 28)

    private val noteDays = intArrayOf(16, 20, 24, 26, 28)

    private val notes = arrayOf(
        "$SYNTHETIC slept badly, the deadline is still there",
        "$SYNTHETIC wrote the list down instead of keeping it in my head",
        "$SYNTHETIC the walk helped more than the plan did",
        "$SYNTHETIC started earlier than usual today",
        "$SYNTHETIC talked to a friend instead of rehearsing it",
    )

    private val journalDays = intArrayOf(4, 7, 10, 13, 16, 18, 20, 22, 24, 26, 28, 29)

    private val challengeLines = arrayOf(
        "I will fail this course no matter what.",
        "Everyone else already understands the material.",
        "If I rest tonight I am falling behind.",
        "One bad mark means the whole degree is wasted.",
        "I cannot start, so the day is already gone.",
        "They answered quickly, so they must be annoyed.",
        "I am the only one struggling with this.",
        "If I do not finish the draft tonight it is over.",
        "Asking for help would prove I cannot do it.",
        "I keep reading the same page and retaining nothing.",
        "Missing one session means I have lost the thread.",
        "I am tired, so nothing I do today counts.",
    )

    private val reframeLines = arrayOf(
        "One exam is evidence about one paper, not about me.",
        "Understanding looks quiet from the outside.",
        "Rest is part of studying, not a break from it.",
        "A mark is information about a task, not a verdict.",
        "Starting badly still counts as starting.",
        "I cannot read tone from a short message.",
        "Struggle is common and usually invisible.",
        "A draft is allowed to be imperfect.",
        "Asking is a skill, and it is learnable.",
        "Re-reading without sleep is not studying.",
        "One missed session can be caught up.",
        "Tired days are for maintenance, not for judging.",
    )

    private val gratitudeLines = arrayOf(
        "The evening walk was quiet.",
        "A friend sent a useful summary.",
        "I made tea and stopped for ten minutes.",
        "The lecture recording is there to replay.",
        "I finished one small thing.",
        "Someone asked how I was.",
        "The rain stopped before I left.",
        "I wrote three sentences I do not hate.",
        "Lunch was better than expected.",
        "I remembered to stretch.",
        "The deadline moved by a day.",
        "I slept through the night.",
    )

    private val sessionDays = intArrayOf(5, 9, 14, 19, 23, 27)

    private val sessionThoughts = arrayOf(
        "I keep postponing revision and then panic at night.",
        "I read the brief four times and still do not know where to start.",
        "I am comparing my progress to everyone else again.",
        "One comment on my draft undid the whole evening.",
        "I cannot decide which task matters most.",
        "I told myself I would start at eight and it is ten.",
    )

    private val perspectives = arrayOf(
        "Postponing usually means the first step is too big. Shrink it to fifteen minutes and start there.",
        "Four readings mean the brief is unclear, not that you are. Write the question you would ask.",
        "You are comparing your inside with other people's outside. Compare with your own last week instead.",
        "A comment on the draft is about the draft. It arrived because someone read it carefully.",
        "When everything matters equally, pick the task with a deadline and ignore the rest for an hour.",
        "Two hours late is not two hours wasted. The plan was yours to move, not a contract.",
    )

    private val steps = arrayOf(
        "Spend fifteen minutes on the first section, then stop.",
        "Write the one question I would ask the tutor.",
        "Compare this week with last week, not with anyone else.",
        "Read the comment again and change one line.",
        "Do the task with the nearest deadline for one hour.",
        "Start now, for ten minutes, and count that as the start.",
    )

    private val actionTitles = arrayOf(
        "Ten slow breaths before opening the laptop",
        "Write tomorrow's three tasks on paper",
        "Walk around the block without the phone",
        "Message one person from the group",
        "Tidy the desk for five minutes",
        "Read one page aloud",
        "Stretch for three minutes",
        "Open the document and write one sentence",
        "Make tea and sit for ten minutes",
        "Note one thing that went fine today",
    )

    private val summaryTexts = arrayOf(
        "Finished a reframe about starting late, chose a fifteen minute first step, and reported the step done the next day.",
        "Talked through comparing progress with classmates, settled on one section of revision, and noted better sleep afterwards.",
        "Worked on a critical comment about the draft, rewrote one paragraph, and closed the session calmer than it started.",
    )

    fun build(userId: String, anchorMillis: Long, zone: ZoneId = ZoneId.systemDefault()): DemoSeedPlan {
        val checkIns = mutableListOf<CheckIn>()
        var noteCursor = 0
        for (day in 0 until DAYS) {
            val offset = day - (DAYS - 1)
            val hour = 8 + (day % 5)
            checkIns += CheckIn(
                id = "${PREFIX}checkin-%02d-a".format(day),
                userId = userId,
                emotion = emotionByDay[day],
                intensity = intensityByDay[day],
                note = if (day in noteDays) notes[noteCursor++ % notes.size] else null,
                createdAt = at(anchorMillis, zone, offset, hour, 10 + (day % 40)),
            )
            if (day in EXTRA_DAYS) {
                checkIns += CheckIn(
                    id = "${PREFIX}checkin-%02d-b".format(day),
                    userId = userId,
                    emotion = emotionByDay[day],
                    intensity = (intensityByDay[day] - 1).coerceAtLeast(1),
                    note = null,
                    createdAt = at(anchorMillis, zone, offset, 20, 30),
                )
            }
        }

        val journals = journalDays.mapIndexed { index, day ->
            val offset = day - (DAYS - 1)
            val created = at(anchorMillis, zone, offset, 21, 5)
            JournalEntry(
                id = "${PREFIX}journal-%02d".format(day),
                userId = userId,
                challenge = "$SYNTHETIC ${challengeLines[index]}",
                reframe = "$SYNTHETIC ${reframeLines[index]}",
                gratitude = "$SYNTHETIC ${gratitudeLines[index]}",
                createdAt = created,
                updatedAt = created,
            )
        }

        val sessions = mutableListOf<ReframeSession>()
        val messages = mutableListOf<SessionMessage>()
        sessionDays.forEachIndexed { index, day ->
            val offset = day - (DAYS - 1)
            val sessionId = "${PREFIX}session-%02d".format(index + 1)
            val started = at(anchorMillis, zone, offset, 20, 5)
            val completed = started + 25 * 60 * 1000L
            sessions += ReframeSession(
                id = sessionId,
                userId = userId,
                checkInId = "${PREFIX}checkin-%02d-a".format(day),
                currentStep = 3,
                status = ReframeSession.STATUS_COMPLETED,
                promptVersion = "v1.4.0",
                modelVersion = "@cf/meta/llama-3.3-70b-instruct-fp8-fast",
                startedAt = started,
                completedAt = completed,
            )
            messages += SessionMessage(
                id = "$sessionId-msg-1",
                sessionId = sessionId,
                role = "user",
                content = "$SYNTHETIC ${sessionThoughts[index]}",
                sequence = 0,
                createdAt = started,
            )
            messages += SessionMessage(
                id = "$sessionId-msg-2",
                sessionId = sessionId,
                role = "assistant",
                content = perspectives[index],
                sequence = 1,
                createdAt = started + 12 * 60 * 1000L,
                promptVersion = "v1.4.0",
                modelVersion = "@cf/meta/llama-3.3-70b-instruct-fp8-fast",
                sourceIds = listOf("rumination#scheduled-worry", "cbt-thought-record#s2"),
            )
            messages += SessionMessage(
                id = "$sessionId-msg-3",
                sessionId = sessionId,
                role = "user",
                content = "$SYNTHETIC ${steps[index]}",
                sequence = 2,
                createdAt = completed,
            )
        }

        val summaries = sessionDays.takeLast(3).mapIndexed { index, day ->
            val sessionId = "${PREFIX}session-%02d".format(sessionDays.size - 3 + index + 1)
            val created = at(anchorMillis, zone, day - (DAYS - 1), 21, 0)
            SessionSummary(
                id = "${PREFIX}summary-%02d".format(index + 1),
                userId = userId,
                sessionId = sessionId,
                summary = summaryTexts[index],
                retentionUntil = created + SafetyEvent.DEFAULT_RETENTION_MILLIS,
                createdAt = created,
            )
        }

        val actions = mutableListOf<MicroAction>()
        for (index in 0 until 18) {
            val day = 6 + index
            val offset = day - (DAYS - 1)
            val isToday = day >= DAYS - 1
            actions += MicroAction(
                id = "${PREFIX}action-%02d".format(index + 1),
                userId = userId,
                sessionId = if (index % 3 == 0) "${PREFIX}session-%02d".format((index % 6) + 1) else null,
                title = actionTitles[index % actionTitles.size],
                minutes = 3 + (index % 4) * 2,
                done = !isToday || index % 2 == 0,
                snoozedUntil = null,
                createdAt = at(anchorMillis, zone, offset, 9, 15),
                completedAt = if (!isToday || index % 2 == 0) at(anchorMillis, zone, offset, 19, 40) else null,
            )
        }

        val safetyEvents = listOf(
            SafetyEvent(
                id = "${PREFIX}safety-1",
                userId = userId,
                level = RiskLevel.L0,
                trigger = SafetyEvent.TRIGGER_OUTREACH_HOME,
                patternId = null,
                createdAt = at(anchorMillis, zone, -17, 20, 10),
                retentionUntil = at(anchorMillis, zone, -17, 20, 10) + SafetyEvent.DEFAULT_RETENTION_MILLIS,
            ),
            SafetyEvent(
                id = "${PREFIX}safety-2",
                userId = userId,
                level = RiskLevel.L0,
                trigger = SafetyEvent.TRIGGER_OUTREACH_REFRAME,
                patternId = null,
                createdAt = at(anchorMillis, zone, -8, 21, 5),
                retentionUntil = at(anchorMillis, zone, -8, 21, 5) + SafetyEvent.DEFAULT_RETENTION_MILLIS,
            ),
            SafetyEvent(
                id = "${PREFIX}safety-3",
                userId = userId,
                level = RiskLevel.L1,
                trigger = "${PREFIX}risk-noted",
                patternId = null,
                createdAt = at(anchorMillis, zone, -4, 22, 0),
                retentionUntil = at(anchorMillis, zone, -4, 22, 0) + SafetyEvent.DEFAULT_RETENTION_MILLIS,
            ),
        )

        val baseline = OnboardingBaseline(
            id = "${PREFIX}baseline",
            userId = userId,
            recentMood = Emotion.ANXIOUS,
            sleepQuality = SleepQuality.MIXED,
            supportLevel = SupportLevel.SOME,
            primaryFocus = OnboardingFocus.SHIFTING_THOUGHTS,
            createdAt = at(anchorMillis, zone, -(DAYS - 1), 18, 0),
        )

        return DemoSeedPlan(
            checkIns = checkIns,
            journals = journals,
            sessions = sessions,
            messages = messages,
            summaries = summaries,
            actions = actions,
            safetyEvents = safetyEvents,
            baseline = baseline,
        )
    }

    private fun at(anchorMillis: Long, zone: ZoneId, dayOffset: Int, hour: Int, minute: Int): Long {
        val anchorDate = Instant.ofEpochMilli(anchorMillis).atZone(zone).toLocalDate()
        return anchorDate.plusDays(dayOffset.toLong())
            .atTime(hour, minute)
            .atZone(zone)
            .toInstant()
            .toEpochMilli()
    }
}

data class DemoSeedPlan(
    val checkIns: List<CheckIn>,
    val journals: List<JournalEntry>,
    val sessions: List<ReframeSession>,
    val messages: List<SessionMessage>,
    val summaries: List<SessionSummary>,
    val actions: List<MicroAction>,
    val safetyEvents: List<SafetyEvent>,
    val baseline: OnboardingBaseline,
)
