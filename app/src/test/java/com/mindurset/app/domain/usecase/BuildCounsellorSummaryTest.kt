package com.mindurset.app.domain.usecase

import com.mindurset.app.domain.model.CheckIn
import com.mindurset.app.domain.model.Emotion
import com.mindurset.app.domain.model.JournalEntry
import com.mindurset.app.domain.model.MemoryPolicy
import com.mindurset.app.domain.model.ReframeSession
import com.mindurset.app.domain.model.RiskLevel
import com.mindurset.app.domain.model.SafetyEvent
import com.mindurset.app.domain.model.SessionSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory

class BuildCounsellorSummaryTest {
    private val zone = ZoneId.of("Asia/Bangkok")
    private val today = LocalDate.of(2026, 11, 29)
    private val fixedClock = Clock.fixed(today.atTime(15, 0).atZone(zone).toInstant(), zone)
    private val copy = CounsellorSummaryCopy.english()

    @Test
    fun `fixed rows produce expected counts, weekly averages, trend, summaries, and dates while excluding raw text`() {
        val secretNote1 = "SECRET_CHECKIN_NOTE_PANIC_AT_OFFICE"
        val secretNote2 = "SECRET_CHECKIN_NOTE_SLEPT_POORLY"
        val secretChallenge = "SECRET_JOURNAL_CHALLENGE_I_FEEL_BROKEN"
        val secretReframe = "SECRET_JOURNAL_REFRAME_MAYBE_NOT"
        val secretGratitude = "SECRET_JOURNAL_GRATITUDE_HOT_TEA"
        val secretTrigger = "SECRET_SAFETY_TRIGGER_SENTENCE"
        val secretPattern = "SECRET_PATTERN_HOPELESS_01"
        val expiredSummaryText = "EXPIRED_SUMMARY_SHOULD_NOT_APPEAR"
        val oldSummaryText = "OUT_OF_WINDOW_SUMMARY_SHOULD_NOT_APPEAR"
        val activeSummary1 = "Practised grounding after a busy week."
        val activeSummary2 = "Noticed all-or-nothing thinking before Monday review."

        val input = CounsellorSummaryInput(
            checkIns = listOf(
                checkIn("c1", Emotion.STRESSED, 8, secretNote1, daysAgo = 11, hour = 9, minute = 42),
                checkIn("c2", Emotion.LOW, 6, null, daysAgo = 9, hour = 14, minute = 37),
                checkIn("c3", Emotion.CALM, 4, secretNote2, daysAgo = 3, hour = 10, minute = 15),
                checkIn("c4", Emotion.HAPPY, 5, "ANOTHER_RAW_NOTE", daysAgo = 1, hour = 20, minute = 55),
                checkIn("c-old", Emotion.STRESSED, 9, "OLD_NOTE", daysAgo = 14, hour = 12, minute = 0),
            ),
            reframeSessions = listOf(
                ReframeSession(
                    id = "r1",
                    userId = "u1",
                    checkInId = "c1",
                    currentStep = 3,
                    status = ReframeSession.STATUS_COMPLETED,
                    promptVersion = "v1",
                    modelVersion = "m1",
                    startedAt = millis(daysAgo = 10, hour = 11, minute = 5),
                    completedAt = millis(daysAgo = 10, hour = 11, minute = 20),
                    kind = ReframeSession.KIND_REFRAME,
                ),
                ReframeSession(
                    id = "r2",
                    userId = "u1",
                    checkInId = "c3",
                    currentStep = 3,
                    status = ReframeSession.STATUS_COMPLETED,
                    promptVersion = "v1",
                    modelVersion = "m1",
                    startedAt = millis(daysAgo = 2, hour = 18, minute = 0),
                    completedAt = millis(daysAgo = 2, hour = 18, minute = 10),
                    kind = ReframeSession.KIND_REFRAME,
                ),
                ReframeSession(
                    id = "r-active",
                    userId = "u1",
                    checkInId = null,
                    currentStep = 1,
                    status = ReframeSession.STATUS_ACTIVE,
                    promptVersion = null,
                    modelVersion = null,
                    startedAt = millis(daysAgo = 1, hour = 9, minute = 0),
                    completedAt = null,
                    kind = ReframeSession.KIND_REFRAME,
                ),
                ReframeSession(
                    id = "comp-1",
                    userId = "u1",
                    checkInId = null,
                    currentStep = 0,
                    status = ReframeSession.STATUS_COMPLETED,
                    promptVersion = "v1",
                    modelVersion = "m1",
                    startedAt = millis(daysAgo = 1, hour = 13, minute = 0),
                    completedAt = millis(daysAgo = 1, hour = 13, minute = 15),
                    kind = ReframeSession.KIND_COMPANION,
                ),
            ),
            journalEntries = listOf(
                JournalEntry(
                    id = "j1",
                    userId = "u1",
                    challenge = secretChallenge,
                    reframe = secretReframe,
                    gratitude = secretGratitude,
                    createdAt = millis(daysAgo = 4, hour = 21, minute = 12),
                    updatedAt = millis(daysAgo = 4, hour = 21, minute = 15),
                ),
                JournalEntry(
                    id = "j-old",
                    userId = "u1",
                    challenge = "OLD_CHALLENGE",
                    reframe = "OLD_REFRAME",
                    gratitude = "OLD_GRATITUDE",
                    createdAt = millis(daysAgo = 20, hour = 10, minute = 0),
                    updatedAt = millis(daysAgo = 20, hour = 10, minute = 0),
                ),
            ),
            safetyEvents = listOf(
                safetyEvent("s1", RiskLevel.L2, secretTrigger, secretPattern, daysAgo = 8),
                safetyEvent("s2", RiskLevel.L3, "asq_positive_secret", null, daysAgo = 2),
            ),
            sessionSummaries = listOf(
                sessionSummary("sum1", activeSummary1, daysAgo = 1, valid = true),
                sessionSummary("sum2", activeSummary2, daysAgo = 6, valid = true),
                sessionSummary("sum-exp", expiredSummaryText, daysAgo = 3, valid = false),
                sessionSummary("sum-old", oldSummaryText, daysAgo = 18, valid = true),
            ),
        )

        val summary = BuildCounsellorSummary.build(input, fixedClock)
        val text = BuildCounsellorSummary.formatText(summary, copy, Locale.ENGLISH)

        assertEquals(4, summary.checkInCount)
        assertEquals(2, summary.completedReframeCount)
        assertEquals(1, summary.journalEntryCount)
        assertEquals(MoodTrend.IMPROVING, summary.moodTrend)
        assertEquals(mapOf(RiskLevel.L2 to 1, RiskLevel.L3 to 1), summary.safetyEventCounts)
        assertEquals(2, summary.sessionSummaries.size)

        assertTrue(text.contains("Period: 16 Nov 2026 – 29 Nov 2026"))
        assertTrue(text.contains("Check-ins: 4"))
        assertTrue(text.contains("Week 1 (16 Nov – 22 Nov 2026): 7.0/10 (2 check-ins)"))
        assertTrue(text.contains("Week 2 (23 Nov – 29 Nov 2026): 4.5/10 (2 check-ins)"))
        assertTrue(text.contains("Mood trend: Improving"))
        assertTrue(text.contains("Completed reframe sessions: 2"))
        assertTrue(text.contains("Journal entries: 1"))
        assertTrue(text.contains("- L2: 1"))
        assertTrue(text.contains("- L3: 1"))
        assertTrue(text.contains("- 28 Nov 2026: $activeSummary1"))
        assertTrue(text.contains("- 23 Nov 2026: $activeSummary2"))

        listOf(
            secretNote1,
            secretNote2,
            "ANOTHER_RAW_NOTE",
            secretChallenge,
            secretReframe,
            secretGratitude,
            secretTrigger,
            secretPattern,
            "asq_positive_secret",
            expiredSummaryText,
            oldSummaryText,
            "09:42",
            "14:37",
            "21:12",
        ).forEach { forbidden ->
            assertFalse("summary leaked forbidden text: $forbidden", text.contains(forbidden))
        }
    }

    @Test
    fun `single check-in produces an honest short summary without zero-filling or fake trend`() {
        val rawNote = "RAW_SINGLE_CHECKIN_NOTE"
        val input = CounsellorSummaryInput(
            checkIns = listOf(
                checkIn("c1", Emotion.ANXIOUS, 7, rawNote, daysAgo = 0, hour = 10, minute = 30),
            ),
        )

        val summary = BuildCounsellorSummary.build(input, fixedClock)
        val text = BuildCounsellorSummary.formatText(summary, copy, Locale.ENGLISH)

        assertTrue(summary.hasOnlySingleCheckIn)
        assertEquals(MoodTrend.INSUFFICIENT_DATA, summary.moodTrend)
        assertEquals(1, summary.weeklyIntensities.size)
        assertEquals(2, summary.weeklyIntensities.first().weekNumber)

        assertTrue(text.contains("Check-ins: 1 (29 Nov 2026)"))
        assertTrue(text.contains("Average intensity (Week 2, 23 Nov – 29 Nov 2026): 7.0/10"))
        assertTrue(text.contains("Not enough data yet (1 check-in recorded)"))

        assertFalse(text.contains("0.0"))
        assertFalse(text.contains("Week 1"))
        assertFalse(text.contains("Improving"))
        assertFalse(text.contains("Steady"))
        assertFalse(text.contains("Trending lower"))
        assertFalse(text.contains("L1"))
        assertFalse(text.contains("L2"))
        assertFalse(text.contains("L3"))
        assertFalse(text.contains(rawNote))
        assertFalse(text.contains("10:30"))
    }

    @Test
    fun `safety events produce level counts without any trigger text or triggering user sentence`() {
        val triggeringUserSentence = "I feel like giving up and cannot handle tonight"
        val input = CounsellorSummaryInput(
            checkIns = listOf(
                checkIn("c1", Emotion.LOW, 8, triggeringUserSentence, daysAgo = 5, hour = 8, minute = 0),
                checkIn("c2", Emotion.LOW, 7, "ordinary note", daysAgo = 1, hour = 9, minute = 0),
            ),
            journalEntries = listOf(
                JournalEntry(
                    id = "j1",
                    userId = "u1",
                    challenge = triggeringUserSentence,
                    reframe = "Talking helps",
                    gratitude = "Friend checked in",
                    createdAt = millis(daysAgo = 5, hour = 8, minute = 15),
                    updatedAt = millis(daysAgo = 5, hour = 8, minute = 15),
                ),
            ),
            safetyEvents = listOf(
                safetyEvent("s1", RiskLevel.L1, "checkin_note", "en-distress-01", daysAgo = 5),
                safetyEvent("s2", RiskLevel.L2, "journal_challenge", "en-hopeless-02", daysAgo = 5),
                safetyEvent("s3", RiskLevel.L2, "companion_message", "en-hopeless-03", daysAgo = 2),
                safetyEvent("s4", RiskLevel.L3, "asq_positive", null, daysAgo = 1),
                safetyEvent("s-outreach", RiskLevel.L0, SafetyEvent.TRIGGER_OUTREACH_HOME, null, daysAgo = 1),
                safetyEvent(
                    id = "s-expired",
                    level = RiskLevel.L3,
                    trigger = "expired_trigger",
                    patternId = "expired_pattern",
                    daysAgo = 3,
                    expired = true,
                ),
            ),
        )

        val summary = BuildCounsellorSummary.build(input, fixedClock)
        val text = BuildCounsellorSummary.formatText(summary, copy, Locale.ENGLISH)

        assertEquals(
            mapOf(RiskLevel.L1 to 1, RiskLevel.L2 to 2, RiskLevel.L3 to 1),
            summary.safetyEventCounts,
        )
        assertFalse(text.contains("L0"))
        assertFalse(text.contains(SafetyEvent.TRIGGER_OUTREACH_HOME))
        assertTrue(text.contains("- L1: 1"))
        assertTrue(text.contains("- L2: 2"))
        assertTrue(text.contains("- L3: 1"))

        listOf(
            triggeringUserSentence,
            "giving up",
            "cannot handle",
            "checkin_note",
            "journal_challenge",
            "companion_message",
            "asq_positive",
            "en-distress-01",
            "en-hopeless-02",
            "en-hopeless-03",
            "expired_trigger",
            "expired_pattern",
            "ordinary note",
            "Talking helps",
            "Friend checked in",
        ).forEach { forbidden ->
            assertFalse("safety summary leaked: $forbidden", text.contains(forbidden))
        }
    }

    @Test
    fun `empty user and expired summaries produce an honest empty state with no fake trend`() {
        val expiredText = "EXPIRED_SHOULD_NOT_SHOW"
        val input = CounsellorSummaryInput(
            sessionSummaries = listOf(sessionSummary("sum-exp", expiredText, daysAgo = 4, valid = false)),
        )

        val summary = BuildCounsellorSummary.build(input, fixedClock)
        val text = BuildCounsellorSummary.formatText(summary, copy, Locale.ENGLISH)

        assertTrue(summary.isEmpty)
        assertEquals(MoodTrend.INSUFFICIENT_DATA, summary.moodTrend)
        assertTrue(text.contains("No check-ins, completed reframe sessions, journal entries, or session summaries"))
        assertFalse(text.contains("0.0"))
        assertFalse(text.contains("Improving"))
        assertFalse(text.contains("Steady"))
        assertFalse(text.contains("Trending lower"))
        assertFalse(text.contains(expiredText))
    }

    @Test
    fun `multiple check-ins on a single calendar day report insufficient data for a trend`() {
        val input = CounsellorSummaryInput(
            checkIns = listOf(
                checkIn("c1", Emotion.STRESSED, 8, null, daysAgo = 0, hour = 8, minute = 0),
                checkIn("c2", Emotion.HAPPY, 3, null, daysAgo = 0, hour = 20, minute = 0),
            ),
        )

        val summary = BuildCounsellorSummary.build(input, fixedClock)
        val text = BuildCounsellorSummary.formatText(summary, copy, Locale.ENGLISH)

        assertEquals(2, summary.checkInCount)
        assertEquals(MoodTrend.INSUFFICIENT_DATA, summary.moodTrend)
        assertTrue(text.contains("Mood trend: Not enough data yet"))
    }

    @Test
    fun `mood trend reports dipping when later check-ins have lower emotion scores`() {
        val input = CounsellorSummaryInput(
            checkIns = listOf(
                checkIn("c1", Emotion.HAPPY, 3, null, daysAgo = 12, hour = 10, minute = 0),
                checkIn("c2", Emotion.CALM, 4, null, daysAgo = 10, hour = 10, minute = 0),
                checkIn("c3", Emotion.ANXIOUS, 7, null, daysAgo = 3, hour = 10, minute = 0),
                checkIn("c4", Emotion.STRESSED, 8, null, daysAgo = 1, hour = 10, minute = 0),
            ),
        )

        val summary = BuildCounsellorSummary.build(input, fixedClock)
        val text = BuildCounsellorSummary.formatText(summary, copy, Locale.ENGLISH)

        assertEquals(MoodTrend.DIPPING, summary.moodTrend)
        assertTrue(text.contains("Mood trend: Trending lower"))
    }

    @Test
    fun `window boundary is inclusive of fourteen days and excludes earlier or later records`() {
        val startMillis = today.minusDays(13).atStartOfDay(zone).toInstant().toEpochMilli()
        val endMillis = today.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli() - 1L
        val input = CounsellorSummaryInput(
            checkIns = listOf(
                CheckIn("before", "u1", Emotion.LOW, 5, null, startMillis - 1L),
                CheckIn("start", "u1", Emotion.CALM, 4, null, startMillis),
                CheckIn("end", "u1", Emotion.CALM, 6, null, endMillis),
                CheckIn("after", "u1", Emotion.HAPPY, 2, null, endMillis + 1L),
            ),
        )

        val summary = BuildCounsellorSummary.build(input, fixedClock)

        assertEquals(2, summary.checkInCount)
        assertEquals(MoodTrend.STEADY, summary.moodTrend)
    }

    @Test
    fun `counsellor summary strings exist, are non-empty, and are translated in both locales`() {
        val resDir = listOf(File("src/main/res"), File("app/src/main/res")).first { it.isDirectory }
        val en = parseTranslatableStrings(File(resDir, "values/strings_counsellor.xml"))
        val id = parseTranslatableStrings(File(resDir, "values-in/strings_counsellor.xml"))

        assertTrue("expected counsellor strings in values/", en.isNotEmpty())
        assertEquals("string key mismatch between en and id", en.keys, id.keys)

        en.forEach { (key, enValue) ->
            val idValue = id[key].orEmpty()
            assertTrue("blank English string for $key", enValue.isNotBlank())
            assertTrue("blank Indonesian string for $key", idValue.isNotBlank())
            assertFalse("Indonesian string for $key must differ from English", enValue == idValue)
        }
    }

    private fun checkIn(
        id: String,
        emotion: Emotion,
        intensity: Int,
        note: String?,
        daysAgo: Long,
        hour: Int,
        minute: Int,
    ) = CheckIn(
        id = id,
        userId = "u1",
        emotion = emotion,
        intensity = intensity,
        note = note,
        createdAt = millis(daysAgo, hour, minute),
    )

    private fun safetyEvent(
        id: String,
        level: RiskLevel,
        trigger: String,
        patternId: String?,
        daysAgo: Long,
        expired: Boolean = false,
    ): SafetyEvent {
        val at = millis(daysAgo, 12, 0)
        val retentionUntil = if (expired) fixedClock.millis() - 1L else fixedClock.millis() + 86_400_000L
        return SafetyEvent(
            id = id,
            userId = "u1",
            level = level,
            trigger = trigger,
            patternId = patternId,
            createdAt = at,
            retentionUntil = retentionUntil,
        )
    }

    private fun sessionSummary(id: String, text: String, daysAgo: Long, valid: Boolean): SessionSummary {
        val at = millis(daysAgo, 16, 0)
        val retentionUntil = if (valid) at + MemoryPolicy.RETENTION_MILLIS else fixedClock.millis() - 1L
        return SessionSummary(
            id = id,
            userId = "u1",
            sessionId = "s-$id",
            summary = text,
            retentionUntil = retentionUntil,
            createdAt = at,
        )
    }

    private fun millis(daysAgo: Long, hour: Int, minute: Int): Long =
        today.minusDays(daysAgo).atTime(hour, minute).atZone(zone).toInstant().toEpochMilli()

    private fun parseTranslatableStrings(file: File): Map<String, String> {
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
        val nodes = doc.getElementsByTagName("string")
        return buildMap {
            for (i in 0 until nodes.length) {
                val element = nodes.item(i) as Element
                if (element.getAttribute("translatable") != "false") {
                    put(element.getAttribute("name"), element.textContent)
                }
            }
        }
    }
}
