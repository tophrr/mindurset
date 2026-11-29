package com.mindurset.app.domain.usecase

import com.mindurset.app.domain.model.CheckIn
import com.mindurset.app.domain.model.JournalEntry
import com.mindurset.app.domain.model.MemoryPolicy
import com.mindurset.app.domain.model.ReframeSession
import com.mindurset.app.domain.model.RiskLevel
import com.mindurset.app.domain.model.SafetyEvent
import com.mindurset.app.domain.model.SessionSummary
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

enum class MoodTrend {
    IMPROVING,
    STEADY,
    DIPPING,
    INSUFFICIENT_DATA,
}

data class WeeklyIntensitySummary(
    val weekNumber: Int,
    val startDate: LocalDate,
    val endDate: LocalDate,
    val checkInCount: Int,
    val averageIntensity: Double,
)

data class DatedSessionSummary(val date: LocalDate, val text: String)

data class CounsellorSummaryInput(
    val checkIns: List<CheckIn> = emptyList(),
    val reframeSessions: List<ReframeSession> = emptyList(),
    val journalEntries: List<JournalEntry> = emptyList(),
    val safetyEvents: List<SafetyEvent> = emptyList(),
    val sessionSummaries: List<SessionSummary> = emptyList(),
    val memoryEnabled: Boolean = true,
)

/**
 * Privacy-filtered summary of the last two weeks for sharing with a counsellor.
 * Never carries check-in notes, journal bodies, raw session messages, source ids,
 * safety trigger/pattern strings, or sub-day timestamps.
 */
data class CounsellorSummary(
    val startDate: LocalDate,
    val endDate: LocalDate,
    val checkInCount: Int,
    val singleCheckInDate: LocalDate?,
    val weeklyIntensities: List<WeeklyIntensitySummary>,
    val moodTrend: MoodTrend,
    val completedReframeCount: Int,
    val journalEntryCount: Int,
    val safetyEventCounts: Map<RiskLevel, Int>,
    val sessionSummaries: List<DatedSessionSummary>,
    val memoryEnabled: Boolean,
) {
    val isEmpty: Boolean
        get() =
            checkInCount == 0 &&
                completedReframeCount == 0 &&
                journalEntryCount == 0 &&
                safetyEventCounts.isEmpty() &&
                sessionSummaries.isEmpty()

    val hasOnlySingleCheckIn: Boolean
        get() =
            checkInCount == 1 &&
                completedReframeCount == 0 &&
                journalEntryCount == 0 &&
                safetyEventCounts.isEmpty() &&
                sessionSummaries.isEmpty()
}

data class CounsellorSummaryCopy(
    val headerTitle: String,
    val periodLine: (start: String, end: String) -> String,
    val emptySummary: String,
    val checkInsCount: (count: Int) -> String,
    val checkInsNone: String,
    val singleCheckInLine: (date: String) -> String,
    val singleCheckInIntensityLine: (weekNumber: Int, start: String, end: String, avg: String) -> String,
    val singleCheckInFooter: String,
    val weeklyIntensityHeading: String,
    val weeklyIntensityItem: (weekNumber: Int, start: String, end: String, avg: String, count: Int) -> String,
    val moodTrendLine: (trendLabel: String) -> String,
    val trendImproving: String,
    val trendSteady: String,
    val trendDipping: String,
    val trendInsufficientSingle: String,
    val trendInsufficient: String,
    val activityHeading: String,
    val completedReframesItem: (count: Int) -> String,
    val journalEntriesItem: (count: Int) -> String,
    val safetyHeading: String,
    val safetyLevelItem: (level: String, count: Int) -> String,
    val sessionSummariesHeading: String,
    val sessionSummaryItem: (date: String, text: String) -> String,
    val sessionSummariesEmpty: String,
    val sessionSummariesEmptyMemoryOff: String,
) {
    companion object {
        fun english(): CounsellorSummaryCopy = CounsellorSummaryCopy(
            headerTitle = "Mind-Ur-Set — Two-week summary",
            periodLine = { start, end -> "Period: $start – $end" },
            emptySummary =
            "No check-ins, completed reframe sessions, journal entries, or session summaries " +
                "were recorded in this two-week period.",
            checkInsCount = { count -> "Check-ins: $count" },
            checkInsNone = "Check-ins: none recorded",
            singleCheckInLine = { date -> "Check-ins: 1 ($date)" },
            singleCheckInIntensityLine = { weekNumber, start, end, avg ->
                "Average intensity (Week $weekNumber, $start – $end): $avg/10"
            },
            singleCheckInFooter =
            "No completed reframe sessions, journal entries, or session summaries were recorded in this period.",
            weeklyIntensityHeading = "Average intensity by week:",
            weeklyIntensityItem = { weekNumber, start, end, avg, count ->
                val unit = if (count == 1) "check-in" else "check-ins"
                "- Week $weekNumber ($start – $end): $avg/10 ($count $unit)"
            },
            moodTrendLine = { trend -> "Mood trend: $trend" },
            trendImproving = "Improving",
            trendSteady = "Steady",
            trendDipping = "Trending lower",
            trendInsufficientSingle = "Not enough data yet (1 check-in recorded)",
            trendInsufficient = "Not enough data yet",
            activityHeading = "Activity:",
            completedReframesItem = { count -> "- Completed reframe sessions: $count" },
            journalEntriesItem = { count -> "- Journal entries: $count" },
            safetyHeading = "Safety events (counts only):",
            safetyLevelItem = { level, count -> "- $level: $count" },
            sessionSummariesHeading = "Session summaries:",
            sessionSummaryItem = { date, text -> "- $date: $text" },
            sessionSummariesEmpty = "- None saved for this two-week period.",
            sessionSummariesEmptyMemoryOff = "- None saved for this period (contextual memory is off).",
        )
    }
}

/**
 * Builds and formats the privacy-minimised two-week counsellor summary from local records.
 */
object BuildCounsellorSummary {
    const val WINDOW_DAYS = 14
    private const val WEEK_DAYS = 7L
    private const val MIN_DAYS_FOR_TREND = 2
    private const val TREND_THRESHOLD = 0.4

    fun build(input: CounsellorSummaryInput, clock: Clock = Clock.systemDefaultZone()): CounsellorSummary {
        val zone = clock.zone
        val nowMillis = clock.millis()
        val endDate = Instant.ofEpochMilli(nowMillis).atZone(zone).toLocalDate()
        val startDate = endDate.minusDays((WINDOW_DAYS - 1).toLong())
        val startMillis = startDate.atStartOfDay(zone).toInstant().toEpochMilli()
        val endMillis = endDate.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli() - 1L

        val week1End = startDate.plusDays(WEEK_DAYS - 1L)
        val week2Start = week1End.plusDays(1L)

        val checkInsInWindow = input.checkIns
            .filter { it.createdAt in startMillis..endMillis }
            .sortedWith(compareBy<CheckIn>({ it.createdAt }, { it.id }))

        val week1CheckIns = checkInsInWindow.filter { localDateOf(it.createdAt, zone) in startDate..week1End }
        val week2CheckIns = checkInsInWindow.filter { localDateOf(it.createdAt, zone) in week2Start..endDate }

        val weeklyIntensities = buildList {
            if (week1CheckIns.isNotEmpty()) {
                add(
                    WeeklyIntensitySummary(
                        weekNumber = 1,
                        startDate = startDate,
                        endDate = week1End,
                        checkInCount = week1CheckIns.size,
                        averageIntensity = week1CheckIns.map { it.intensity }.average(),
                    ),
                )
            }
            if (week2CheckIns.isNotEmpty()) {
                add(
                    WeeklyIntensitySummary(
                        weekNumber = 2,
                        startDate = week2Start,
                        endDate = endDate,
                        checkInCount = week2CheckIns.size,
                        averageIntensity = week2CheckIns.map { it.intensity }.average(),
                    ),
                )
            }
        }

        val moodTrend = computeMoodTrend(checkInsInWindow, week1CheckIns, week2CheckIns, zone)

        val completedReframeCount = input.reframeSessions.count { session ->
            val timestamp = session.completedAt ?: session.startedAt
            session.kind == ReframeSession.KIND_REFRAME &&
                session.status == ReframeSession.STATUS_COMPLETED &&
                timestamp in startMillis..endMillis
        }

        val journalEntryCount = input.journalEntries.count { it.createdAt in startMillis..endMillis }

        val safetyCountsRaw = input.safetyEvents
            .filter {
                it.createdAt in startMillis..endMillis &&
                    it.retentionUntil > nowMillis &&
                    it.level >= RiskLevel.L1
            }
            .groupingBy { it.level }
            .eachCount()
        val safetyEventCounts = RiskLevel.entries
            .mapNotNull { level -> safetyCountsRaw[level]?.takeIf { it > 0 }?.let { level to it } }
            .toMap()

        val activeSummaries = input.sessionSummaries
            .asSequence()
            .filter {
                it.createdAt in startMillis..endMillis && it.retentionUntil > nowMillis && it.summary.isNotBlank()
            }
            .sortedWith(compareByDescending<SessionSummary> { it.createdAt }.thenByDescending { it.id })
            .take(MemoryPolicy.MAX_SUMMARIES)
            .map { summary ->
                DatedSessionSummary(
                    date = localDateOf(summary.createdAt, zone),
                    text = summary.summary.trim().replace(Regex("\\s+"), " ").take(MemoryPolicy.MAX_SUMMARY_LENGTH),
                )
            }
            .filter { it.text.isNotEmpty() }
            .toList()

        return CounsellorSummary(
            startDate = startDate,
            endDate = endDate,
            checkInCount = checkInsInWindow.size,
            singleCheckInDate = checkInsInWindow.singleOrNull()?.let { localDateOf(it.createdAt, zone) },
            weeklyIntensities = weeklyIntensities,
            moodTrend = moodTrend,
            completedReframeCount = completedReframeCount,
            journalEntryCount = journalEntryCount,
            safetyEventCounts = safetyEventCounts,
            sessionSummaries = activeSummaries,
            memoryEnabled = input.memoryEnabled,
        )
    }

    fun formatText(summary: CounsellorSummary, copy: CounsellorSummaryCopy, locale: Locale = Locale.ENGLISH): String {
        val fullDateFormatter = DateTimeFormatter.ofPattern("d MMM yyyy", locale)
        val shortDateFormatter = DateTimeFormatter.ofPattern("d MMM", locale)
        val startFull = summary.startDate.format(fullDateFormatter)
        val endFull = summary.endDate.format(fullDateFormatter)

        val lines = mutableListOf<String>()
        lines += copy.headerTitle
        lines += copy.periodLine(startFull, endFull)
        lines += ""

        if (summary.isEmpty) {
            lines += copy.emptySummary
            return lines.joinToString("\n")
        }

        if (summary.hasOnlySingleCheckIn) {
            val checkInDate = summary.singleCheckInDate?.format(fullDateFormatter).orEmpty()
            val onlyWeek = summary.weeklyIntensities.first()
            lines += copy.singleCheckInLine(checkInDate)
            lines += copy.singleCheckInIntensityLine(
                onlyWeek.weekNumber,
                onlyWeek.startDate.format(shortDateFormatter),
                onlyWeek.endDate.format(fullDateFormatter),
                formatOneDecimal(onlyWeek.averageIntensity, locale),
            )
            lines += copy.moodTrendLine(copy.trendInsufficientSingle)
            lines += ""
            lines += copy.singleCheckInFooter
            return lines.joinToString("\n")
        }

        if (summary.checkInCount == 0) {
            lines += copy.checkInsNone
            lines += copy.moodTrendLine(copy.trendInsufficient)
        } else {
            lines += copy.checkInsCount(summary.checkInCount)
            if (summary.weeklyIntensities.isNotEmpty()) {
                lines += copy.weeklyIntensityHeading
                summary.weeklyIntensities.forEach { week ->
                    lines += copy.weeklyIntensityItem(
                        week.weekNumber,
                        week.startDate.format(shortDateFormatter),
                        week.endDate.format(fullDateFormatter),
                        formatOneDecimal(week.averageIntensity, locale),
                        week.checkInCount,
                    )
                }
            }
            val trendText = when (summary.moodTrend) {
                MoodTrend.IMPROVING -> copy.trendImproving

                MoodTrend.STEADY -> copy.trendSteady

                MoodTrend.DIPPING -> copy.trendDipping

                MoodTrend.INSUFFICIENT_DATA ->
                    if (summary.checkInCount == 1) copy.trendInsufficientSingle else copy.trendInsufficient
            }
            lines += copy.moodTrendLine(trendText)
        }

        if (summary.completedReframeCount > 0 || summary.journalEntryCount > 0) {
            lines += ""
            lines += copy.activityHeading
            if (summary.completedReframeCount > 0) {
                lines += copy.completedReframesItem(summary.completedReframeCount)
            }
            if (summary.journalEntryCount > 0) {
                lines += copy.journalEntriesItem(summary.journalEntryCount)
            }
        }

        if (summary.safetyEventCounts.isNotEmpty()) {
            lines += ""
            lines += copy.safetyHeading
            summary.safetyEventCounts.forEach { (level, count) ->
                lines += copy.safetyLevelItem(level.name, count)
            }
        }

        lines += ""
        lines += copy.sessionSummariesHeading
        if (summary.sessionSummaries.isEmpty()) {
            lines += if (summary.memoryEnabled) {
                copy.sessionSummariesEmpty
            } else {
                copy.sessionSummariesEmptyMemoryOff
            }
        } else {
            summary.sessionSummaries.forEach { item ->
                lines += copy.sessionSummaryItem(item.date.format(fullDateFormatter), item.text)
            }
        }

        return lines.joinToString("\n")
    }

    private fun computeMoodTrend(
        checkInsInWindow: List<CheckIn>,
        week1CheckIns: List<CheckIn>,
        week2CheckIns: List<CheckIn>,
        zone: ZoneId,
    ): MoodTrend {
        if (checkInsInWindow.size < 2) return MoodTrend.INSUFFICIENT_DATA
        val byDate = checkInsInWindow.groupBy { localDateOf(it.createdAt, zone) }
        if (byDate.size < MIN_DAYS_FOR_TREND) return MoodTrend.INSUFFICIENT_DATA

        val (earlierAvg, laterAvg) =
            if (week1CheckIns.isNotEmpty() && week2CheckIns.isNotEmpty()) {
                week1CheckIns.map { it.emotion.score }.average() to
                    week2CheckIns.map { it.emotion.score }.average()
            } else {
                val sortedDates = byDate.keys.sorted()
                val mid = sortedDates.size / 2
                val earlierDates = sortedDates.subList(0, mid)
                val laterDates = sortedDates.subList(mid, sortedDates.size)
                val earlier = earlierDates.flatMap { byDate[it].orEmpty() }.map { it.emotion.score }.average()
                val later = laterDates.flatMap { byDate[it].orEmpty() }.map { it.emotion.score }.average()
                earlier to later
            }

        val delta = laterAvg - earlierAvg
        return when {
            delta >= TREND_THRESHOLD -> MoodTrend.IMPROVING
            delta <= -TREND_THRESHOLD -> MoodTrend.DIPPING
            else -> MoodTrend.STEADY
        }
    }

    private fun localDateOf(epochMillis: Long, zone: ZoneId): LocalDate =
        Instant.ofEpochMilli(epochMillis).atZone(zone).toLocalDate()

    private fun formatOneDecimal(value: Double, locale: Locale): String = String.format(locale, "%.1f", value)
}
