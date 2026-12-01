package com.mindurset.app.data.remote

import com.mindurset.app.domain.companion.CompanionTurn
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GenerationClientHistoryTest {
    private val fixture =
        requireNotNull(javaClass.getResource("/fixtures/generation-ok.json"))
            .readText()

    @Test
    fun `chat request carries the history array in order`() = runTest {
        val transport = CapturingTransport(fixture)
        val client = GenerationClient("http://localhost:8787", transport)
        val history = listOf(
            CompanionTurn(role = "user", content = "I am worried about my exam."),
            CompanionTurn(role = "assistant", content = "That sounds heavy. What part feels heaviest?"),
            CompanionTurn(role = "user", content = "The deadline on Friday."),
        )

        client.reply("I still feel stuck.", "listen", null, history)

        assertEquals("/v1/chat", transport.lastPath)
        val body = JSONObject(requireNotNull(transport.lastBody))
        assertEquals("I still feel stuck.", body.getString("message"))
        val sent = body.getJSONArray("history")
        assertEquals(history.size, sent.length())
        history.forEachIndexed { index, turn ->
            val entry = sent.getJSONObject(index)
            assertEquals(turn.role, entry.getString("role"))
            assertEquals(turn.content, entry.getString("content"))
        }
    }

    @Test
    fun `chat request without history omits the field entirely`() = runTest {
        val transport = CapturingTransport(fixture)
        val client = GenerationClient("http://localhost:8787", transport)

        client.reply("First message.", "listen")

        val body = JSONObject(requireNotNull(transport.lastBody))
        assertFalse(body.has("history"))
        assertEquals("listen", body.getString("mode"))
    }

    @Test
    fun `reframe and summarise requests never carry a history field`() = runTest {
        val transport = CapturingTransport(fixture)
        val client = GenerationClient("http://localhost:8787", transport)

        client.reframe("I will fail everything.")
        val reframeBody = JSONObject(requireNotNull(transport.lastBody))
        assertEquals("/v1/reframe", transport.lastPath)
        assertFalse(reframeBody.has("history"))
        assertTrue(reframeBody.has("thought"))

        client.summarise(listOf("I will fail everything."))
        val summariseBody = JSONObject(requireNotNull(transport.lastBody))
        assertEquals("/v1/summarise", transport.lastPath)
        assertFalse(summariseBody.has("history"))
    }
}

private class CapturingTransport(private val response: String) : GenerationTransport {
    var lastPath: String? = null
        private set
    var lastBody: String? = null
        private set

    override suspend fun post(path: String, body: String, headers: Map<String, String>): String {
        lastPath = path
        lastBody = body
        return response
    }
}
