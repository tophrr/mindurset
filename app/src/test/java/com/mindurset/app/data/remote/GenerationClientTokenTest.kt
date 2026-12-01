package com.mindurset.app.data.remote

import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GenerationClientTokenTest {
    private val fixture =
        requireNotNull(javaClass.getResource("/fixtures/generation-ok.json"))
            .readText()

    @Test
    fun `chat request carries the client token header when the build has one`() = runTest {
        val transport = HeaderCapturingTransport(fixture)
        val client = GenerationClient(BASE_URL, transport, clientToken = TOKEN)

        client.reply("First message.", "listen")

        assertEquals("/v1/chat", transport.lastPath)
        assertEquals(TOKEN, transport.lastHeaders[CLIENT_TOKEN_HEADER])
        // Nothing else about the request changed: same body, no extra fields.
        val body = JSONObject(requireNotNull(transport.lastBody))
        assertEquals("First message.", body.getString("message"))
        assertEquals("listen", body.getString("mode"))
        assertFalse(body.has("history"))
    }

    @Test
    fun `reframe and summarise carry the same header`() = runTest {
        val transport = HeaderCapturingTransport(fixture)
        val client = GenerationClient(BASE_URL, transport, clientToken = TOKEN)

        client.reframe("I will fail everything.")
        assertEquals("/v1/reframe", transport.lastPath)
        assertEquals(TOKEN, transport.lastHeaders[CLIENT_TOKEN_HEADER])
        assertTrue(JSONObject(requireNotNull(transport.lastBody)).has("thought"))

        client.summarise(listOf("I will fail everything."))
        assertEquals("/v1/summarise", transport.lastPath)
        assertEquals(TOKEN, transport.lastHeaders[CLIENT_TOKEN_HEADER])
        assertTrue(JSONObject(requireNotNull(transport.lastBody)).has("transcript"))
    }

    @Test
    fun `a blank token sends no header on any generation route`() = runTest {
        for (token in listOf("", "   ")) {
            val transport = HeaderCapturingTransport(fixture)
            val client = GenerationClient(BASE_URL, transport, clientToken = token)

            client.reply("First message.", "listen")
            assertFalse(transport.lastHeaders.containsKey(CLIENT_TOKEN_HEADER))

            client.reframe("I will fail everything.")
            assertFalse(transport.lastHeaders.containsKey(CLIENT_TOKEN_HEADER))

            client.summarise(listOf("I will fail everything."))
            assertFalse(transport.lastHeaders.containsKey(CLIENT_TOKEN_HEADER))
            assertTrue(transport.lastHeaders.isEmpty())
        }
    }

    private companion object {
        const val BASE_URL = "http://localhost:8787"
        const val TOKEN = "test-client-token"
    }
}

private class HeaderCapturingTransport(private val response: String) : GenerationTransport {
    var lastPath: String? = null
        private set
    var lastBody: String? = null
        private set
    var lastHeaders: Map<String, String> = emptyMap()
        private set

    override suspend fun post(path: String, body: String, headers: Map<String, String>): String {
        lastPath = path
        lastBody = body
        lastHeaders = headers
        return response
    }
}
