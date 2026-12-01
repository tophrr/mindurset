package com.mindurset.app.domain.companion

import com.mindurset.app.domain.model.SessionMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CompanionHistoryTest {
    @Test
    fun `an empty session yields no history`() {
        assertEquals(emptyList<CompanionTurn>(), CompanionHistory.from(emptyList()))
    }

    @Test
    fun `keeps conversation rows in sequence order and maps both roles`() {
        val stored = listOf(
            message(sequence = 2, role = CompanionHistory.ROLE_ASSISTANT, content = "What feels heaviest?"),
            message(sequence = 0, role = CompanionHistory.ROLE_USER, content = "I am worried about my exam."),
            message(sequence = 1, role = CompanionHistory.ROLE_USER, content = "The deadline is Friday."),
        )

        assertEquals(
            listOf(
                CompanionTurn(role = "user", content = "I am worried about my exam."),
                CompanionTurn(role = "user", content = "The deadline is Friday."),
                CompanionTurn(role = "assistant", content = "What feels heaviest?"),
            ),
            CompanionHistory.from(stored),
        )
    }

    @Test
    fun `excludes rows that are not conversation turns`() {
        val stored = listOf(
            message(sequence = 0, role = "thought", content = "A thought from the reframe flow"),
            message(sequence = 1, role = "generation", content = "A raw generation row"),
            message(sequence = 2, role = "alternative", content = "A chosen perspective"),
            message(sequence = 3, role = "summary", content = "A session summary"),
            message(sequence = 4, role = CompanionHistory.ROLE_USER, content = "A real turn"),
        )

        assertEquals(
            listOf(CompanionTurn(role = "user", content = "A real turn")),
            CompanionHistory.from(stored),
        )
    }

    @Test
    fun `keeps only the newest six turns`() {
        val stored = (0 until 10).map { index ->
            message(
                sequence = index,
                role = if (index % 2 == 0) CompanionHistory.ROLE_USER else CompanionHistory.ROLE_ASSISTANT,
                content = "turn $index",
            )
        }

        val history = CompanionHistory.from(stored)

        assertEquals(CompanionHistory.MAX_TURNS, history.size)
        assertEquals(listOf("turn 4", "turn 5", "turn 6", "turn 7", "turn 8", "turn 9"), history.map { it.content })
    }

    @Test
    fun `drops an entry longer than the per-entry cap instead of truncating it`() {
        val tooLong = message(0, CompanionHistory.ROLE_USER, "x".repeat(CompanionHistory.MAX_ENTRY_LENGTH + 1))
        val atCap = message(1, CompanionHistory.ROLE_ASSISTANT, "y".repeat(CompanionHistory.MAX_ENTRY_LENGTH))

        assertEquals(
            listOf(CompanionTurn(role = "assistant", content = atCap.content)),
            CompanionHistory.from(listOf(tooLong, atCap)),
        )
    }

    @Test
    fun `drops the oldest turns first when the total exceeds the budget`() {
        // Four 397-character turns (1588) overflow 1200; the newest three (1191) fit.
        val stored = (0 until 4).map { index ->
            message(index, CompanionHistory.ROLE_USER, "$index:" + "a".repeat(395))
        }

        val history = CompanionHistory.from(stored)

        assertEquals(3, history.size)
        assertTrue(history[0].content.startsWith("1:"))
        assertTrue(history[2].content.startsWith("3:"))
        assertTrue(
            history.sumOf { it.content.length } <= CompanionHistory.MAX_TOTAL_LENGTH,
        )
    }

    @Test
    fun `trims whitespace and drops blank rows`() {
        val stored = listOf(
            message(0, CompanionHistory.ROLE_USER, "   "),
            message(1, CompanionHistory.ROLE_USER, "  The deadline is Friday.  "),
        )

        assertEquals(
            listOf(CompanionTurn(role = "user", content = "The deadline is Friday.")),
            CompanionHistory.from(stored),
        )
    }

    private fun message(sequence: Int, role: String, content: String) = SessionMessage(
        id = "m$sequence",
        sessionId = "session-1",
        role = role,
        content = content,
        sequence = sequence,
        createdAt = 1_700_000_000_000L + sequence,
    )
}
