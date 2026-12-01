package com.mindurset.app.data.remote

import com.mindurset.app.domain.companion.CompanionTurn
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL

interface GenerationTransport {
    /**
     * [headers] carries the client token when this build has one. It is a map rather than a fixed
     * field so a fake transport can assert exactly what left the client, and so the header stays
     * absent — not empty — when the build carries no token.
     */
    suspend fun post(path: String, body: String, headers: Map<String, String> = emptyMap()): String
}

/**
 * The header the Worker checks against its `CLIENT_TOKEN` secret. It is a speed bump, not
 * authentication: anyone can read it out of the APK (see `docs/decisions/0011-...`).
 */
const val CLIENT_TOKEN_HEADER = "x-mindurset-client"

/** The Worker's own label for a response it produced without reaching the model. */
const val OFFLINE_MODEL_VERSION = "offline-fallback"

class GenerationClient(
    private val baseUrl: String,
    private val transport: GenerationTransport = HttpGenerationTransport(baseUrl),
    /**
     * The client token from `BuildConfig.CLIENT_TOKEN`, empty in a contributor build. It is sent
     * only when non-blank, so an ungated deployment and a build without the value behave as before.
     */
    private val clientToken: String = "",
) {
    /**
     * One chat turn.
     *
     * [history] carries the recent turns of the conversation the person is already having, because
     * the Worker keeps no state and may not store user text (NFR-08). It is bounded by
     * [com.mindurset.app.domain.companion.CompanionHistory] before it gets here and is omitted
     * entirely when there is nothing usable, so a first message sends exactly what it sent before.
     */
    suspend fun reply(
        message: String,
        mode: String,
        context: String? = null,
        history: List<CompanionTurn> = emptyList(),
    ): GenerationResponse {
        require(message.isNotBlank()) { "message must not be blank" }
        require(mode in MODES) { "mode is outside the chat contract" }
        val request = JSONObject()
            .put("message", message)
            .put("mode", mode)
            .apply {
                if (!context.isNullOrBlank()) put("context", context.trim())
                if (history.isNotEmpty()) {
                    put(
                        "history",
                        JSONArray().apply {
                            history.forEach { turn ->
                                put(JSONObject().put("role", turn.role).put("content", turn.content))
                            }
                        },
                    )
                }
            }
            .toString()
        return grounded("/v1/chat", request)
    }

    /**
     * Step one of the reframe: the Worker names the thinking pattern and offers readings to choose
     * between. The request field is `thought`, which is what `readUserText` reads for this route.
     */
    suspend fun reframe(thought: String, context: String? = null): GenerationResponse {
        require(thought.isNotBlank()) { "thought must not be blank" }
        val request = JSONObject()
            .put("thought", thought)
            .apply {
                if (!context.isNullOrBlank()) put("context", context.trim())
            }
            .toString()
        return grounded("/v1/reframe", request)
    }

    /**
     * Summarises a finished reframe or companion transcript via `/v1/summarise`. Offline or
     * ungrounded responses throw so the client never stores canned copy as session memory.
     */
    suspend fun summarise(transcript: List<String>, notes: String? = null): GenerationResponse {
        val lines = transcript.map { it.trim() }.filter { it.isNotEmpty() }
        val cleanNotes = notes?.trim()?.takeIf { it.isNotEmpty() }
        require(lines.isNotEmpty() || cleanNotes != null) { "transcript or notes must not be empty" }
        val request = JSONObject()
            .apply {
                if (lines.isNotEmpty()) put("transcript", JSONArray(lines))
                if (cleanNotes != null) put("notes", cleanNotes)
            }
            .toString()
        return grounded("/v1/summarise", request)
    }

    private suspend fun grounded(path: String, request: String): GenerationResponse {
        // A build without an endpoint never sends the line: the screen shows the offline exercise
        // instead. This is what keeps a debug-only address out of a shipped APK.
        if (baseUrl.isBlank()) throw IOException("no generation endpoint is configured in this build")
        val response = GenerationResponseParser.parse(transport.post(path, request, clientHeaders()))
        // An answer that cites nothing, or that the Worker says it produced offline, is not grounded.
        if (response.sourceIds.isEmpty() || response.modelVersion == OFFLINE_MODEL_VERSION) {
            throw UngroundedGenerationException()
        }
        return response
    }

    /**
     * The client token, when this build carries one. One place for all three routes, so a new
     * generation call cannot forget it and an empty token cannot send an empty header.
     */
    private fun clientHeaders(): Map<String, String> {
        val token = clientToken.trim()
        return if (token.isEmpty()) emptyMap() else mapOf(CLIENT_TOKEN_HEADER to token)
    }

    private companion object {
        /**
         * The Worker's `/v1/chat` mode allowlist, kept identical to `worker/src/prompts.ts`.
         * A name the Worker would coerce to `listen` is rejected here instead, because a mode the
         * server silently replaces is worse than a request that never leaves the device.
         */
        val MODES = setOf("listen", "solve", "distract")
    }
}

class UngroundedGenerationException : IOException("generation response has no sources")

private class HttpGenerationTransport(private val baseUrl: String) : GenerationTransport {
    override suspend fun post(path: String, body: String, headers: Map<String, String>): String =
        withContext(Dispatchers.IO) {
            val connection = URL(baseUrl.trimEnd('/') + path).openConnection() as HttpURLConnection
            try {
                connection.requestMethod = "POST"
                connection.connectTimeout = CONNECT_TIMEOUT_MILLIS
                connection.readTimeout = READ_TIMEOUT_MILLIS
                connection.doOutput = true
                headers.forEach { (name, value) -> connection.setRequestProperty(name, value) }
                connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                connection.setRequestProperty("Accept", "application/json")
                connection.outputStream.bufferedWriter(Charsets.UTF_8).use { it.write(body) }
                val status = connection.responseCode
                val stream = if (status in 200..299) {
                    connection.inputStream
                } else {
                    connection.errorStream
                        ?: throw IOException("Worker returned HTTP $status")
                }
                val bytes = stream.use { it.readBounded(MAX_RESPONSE_BYTES) }
                if (status !in 200..299) throw IOException("Worker returned HTTP $status")
                bytes.toString(Charsets.UTF_8)
            } finally {
                connection.disconnect()
            }
        }

    private companion object {
        /** A dead endpoint must fail fast; only the response wait is allowed to be slow. */
        const val CONNECT_TIMEOUT_MILLIS = 5_000

        /**
         * The Worker is measured, not guessed: p50 4147 ms and p95 6742 ms across the 29 Nov bake-off
         * (`docs/testing/runs/20261129-model-bakeoff.md`). A 5 s read timeout turned every answer slower
         * than p50 into the offline fallback, so the wait sits at roughly 1.8x the measured p95.
         */
        const val READ_TIMEOUT_MILLIS = 12_000
        const val MAX_RESPONSE_BYTES = 32 * 1024
    }
}

private fun InputStream.readBounded(limit: Int): ByteArray {
    val output = ByteArrayOutputStream()
    val buffer = ByteArray(1024)
    var total = 0
    while (true) {
        val count = read(buffer)
        if (count < 0) return output.toByteArray()
        total += count
        if (total > limit) throw IOException("Worker response is too large")
        output.write(buffer, 0, count)
    }
}
