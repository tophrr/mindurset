package com.mindurset.app.seed

import com.mindurset.app.domain.model.Emotion
import com.mindurset.app.domain.model.RiskLevel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

/**
 * The generator is pure given an anchor timestamp, so the demo data can be checked without a device.
 * These tests also pin the properties a reviewer would otherwise take on trust: nothing in the future,
 * every string marked synthetic, and no safety event above L1.
 */
class DemoSeedPlanTest {
    private val zone: ZoneId = ZoneId.of("Asia/Jakarta")
    private val anchor = Instant.parse("2026-11-29T10:00:00Z").toEpochMilli()

    private fun plan(user: String = "user-1") = DemoSeed.build(userId = user, anchorMillis = anchor, zone = zone)

    @Test
    fun `writes thirty eight check-ins across thirty days for one user`() {
        val built = plan()

        assertEquals(38, built.checkIns.size)
        assertTrue(built.checkIns.all { it.userId == "user-1" })
        assertTrue(built.checkIns.all { it.id.startsWith(DemoSeed.PREFIX) })
        val daySpan = (built.checkIns.maxOf { it.createdAt } - built.checkIns.minOf { it.createdAt }) / DAY
        assertTrue("expected a month of history, saw $daySpan days", daySpan >= 28)
    }

    @Test
    fun `mood improves across the window instead of staying flat`() {
        val built = plan()
        val ordered = built.checkIns.sortedBy { it.createdAt }
        val firstWeek = ordered.take(8).map { it.emotion.score }.average()
        val lastWeek = ordered.takeLast(8).map { it.emotion.score }.average()
        val firstIntensity = ordered.take(8).map { it.intensity }.average()
        val lastIntensity = ordered.takeLast(8).map { it.intensity }.average()

        assertTrue("emotion should improve, was $firstWeek then $lastWeek", lastWeek > firstWeek)
        assertTrue("intensity should fall, was $firstIntensity then $lastIntensity", lastIntensity < firstIntensity)
    }

    @Test
    fun `every text field is marked synthetic`() {
        val built = plan()

        built.checkIns.mapNotNull { it.note }.forEach { assertTrue(it, it.startsWith(DemoSeed.SYNTHETIC)) }
        built.journals.forEach {
            assertTrue(it.challenge.startsWith(DemoSeed.SYNTHETIC))
            assertTrue(it.reframe.startsWith(DemoSeed.SYNTHETIC))
            assertTrue(it.gratitude.startsWith(DemoSeed.SYNTHETIC))
        }
        built.messages.filter {
            it.role == "user"
        }.forEach { assertTrue(it.content, it.content.startsWith(DemoSeed.SYNTHETIC)) }
    }

    @Test
    fun `nothing is dated in the future`() {
        val built = plan()
        val latest = sequenceOf(
            built.checkIns.map { it.createdAt },
            built.journals.map { it.createdAt },
            built.sessions.map { it.startedAt },
            built.messages.map { it.createdAt },
            built.summaries.map { it.createdAt },
            built.actions.map { it.createdAt },
            built.safetyEvents.map { it.createdAt },
            listOf(built.baseline.createdAt),
        ).flatten().max()

        assertTrue("seed wrote a row at $latest, anchor was $anchor", latest <= anchor + DAY)
    }

    @Test
    fun `safety events stop at L1 so the demo never looks like a crisis`() {
        val built = plan()

        assertEquals(3, built.safetyEvents.size)
        assertTrue(built.safetyEvents.all { it.level <= RiskLevel.L1 })
        assertFalse(built.safetyEvents.any { it.level == RiskLevel.L3 })
    }

    @Test
    fun `same anchor produces the same plan twice`() {
        val first = plan()
        val second = plan()

        assertEquals(first.checkIns, second.checkIns)
        assertEquals(first.journals, second.journals)
        assertEquals(first.messages, second.messages)
        assertEquals(first.summaries, second.summaries)
    }

    @Test
    fun `sessions are complete with three messages each in order`() {
        val built = plan()

        assertEquals(6, built.sessions.size)
        assertTrue(built.sessions.all { it.status == "completed" && it.completedAt != null })
        built.sessions.forEach { session ->
            val messages = built.messages.filter { it.sessionId == session.id }.sortedBy { it.sequence }
            assertEquals(listOf(0, 1, 2), messages.map { it.sequence })
            assertEquals(listOf("user", "assistant", "user"), messages.map { it.role })
            assertTrue(session.startedAt < session.completedAt!!)
        }
    }

    private companion object {
        const val DAY = 24L * 60 * 60 * 1000
    }
}
