package com.mindurset.app.data.repository

import com.mindurset.app.data.local.ReframeSessionEntity
import com.mindurset.app.data.local.SessionMessageEntity
import com.mindurset.app.domain.model.ReframeSession
import com.mindurset.app.domain.model.SessionMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SessionRepositoryMappingTest {
    @Test
    fun `sourceIds codec round-trips multiple ids and handles empty or malformed inputs`() {
        val ids = listOf("who-stress-01#p3", "cbt-thought-record#s2")
        val encoded = SessionSourceIds.encode(ids)
        assertEquals("""["who-stress-01#p3","cbt-thought-record#s2"]""", encoded)
        assertEquals(ids, SessionSourceIds.decode(encoded))

        assertNull(SessionSourceIds.encode(emptyList()))
        assertNull(SessionSourceIds.encode(listOf("   ", "")))
        assertEquals(emptyList<String>(), SessionSourceIds.decode(null))
        assertEquals(emptyList<String>(), SessionSourceIds.decode("   "))
        assertEquals(emptyList<String>(), SessionSourceIds.decode("not-json"))
    }

    @Test
    fun `sessionMessage maps to entity and back preserving sourceIds and versions`() {
        val message = SessionMessage(
            id = "msg-1",
            sessionId = "sess-1",
            role = "assistant",
            content = "Take one breath.",
            sequence = 1,
            createdAt = 1_700_000_005_000L,
            promptVersion = "v1.0.0",
            modelVersion = "workers-ai-llama",
            sourceIds = listOf("who-stress-01#p3", "cbt-thought-record#s2"),
        )

        val entity: SessionMessageEntity = message.toEntity()
        assertEquals("""["who-stress-01#p3","cbt-thought-record#s2"]""", entity.sourceIds)
        assertEquals(message, entity.toModel())
    }

    @Test
    fun `reframeSession maps to entity and back preserving companion kind`() {
        val session = ReframeSession(
            id = "sess-c",
            userId = "u1",
            checkInId = null,
            currentStep = 2,
            status = ReframeSession.STATUS_ACTIVE,
            promptVersion = "v1.0.0",
            modelVersion = "workers-ai-llama",
            startedAt = 1_700_000_000_000L,
            completedAt = null,
            kind = ReframeSession.KIND_COMPANION,
        )

        val entity: ReframeSessionEntity = session.toEntity(updatedAt = 1_700_000_005_000L)
        assertEquals(ReframeSession.KIND_COMPANION, entity.kind)
        assertEquals(session, entity.toModel())
    }
}
