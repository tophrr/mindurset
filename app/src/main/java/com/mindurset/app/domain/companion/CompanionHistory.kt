package com.mindurset.app.domain.companion

import com.mindurset.app.domain.model.SessionMessage

/** One earlier turn of the conversation, in the shape `/v1/chat` accepts. */
data class CompanionTurn(val role: String, val content: String)

/**
 * The bounded, recent part of the current conversation that the client attaches to a chat request.
 *
 * The Worker is stateless and, by NFR-08, may not keep raw user text at rest, so the only place a
 * conversation can live is the device that produced it. This helper turns the rows already stored
 * for the active session into the handful of turns the prompt can afford: at most six turns, each
 * 1..400 characters, 1200 characters in total, newest first when anything has to be dropped.
 *
 * The caps mirror `boundHistory` in `worker/src/prompts.ts`. Both sides apply them so neither can
 * flood the other: an entry over the per-entry cap is dropped rather than truncated, because a cut
 * in the middle of a sentence would change what the model believes the person said.
 */
object CompanionHistory {
    const val MAX_TURNS = 6
    const val MAX_ENTRY_LENGTH = 400
    const val MAX_TOTAL_LENGTH = 1200

    const val ROLE_USER = "user"
    const val ROLE_ASSISTANT = "assistant"

    /**
     * The newest usable turns, oldest first, or an empty list when nothing qualifies.
     *
     * Only `user` and `assistant` rows are conversation. Everything else a session stores — the
     * reframe's `thought`, `evidence`, `alternative` and `generation` rows, or a summary row — is
     * either the app's own copy or another feature's transcript and would be read as something the
     * person said.
     *
     * The message being sent right now is not in [messages]: it is only persisted after a grounded
     * reply arrives, so it cannot appear twice here. Passing it in would be the bug, not the fix.
     */
    fun from(messages: List<SessionMessage>): List<CompanionTurn> {
        if (messages.isEmpty()) return emptyList()

        val usable = messages
            .sortedWith(compareBy<SessionMessage>({ it.sequence }, { it.createdAt }, { it.id }))
            .mapNotNull { message ->
                val role = when (message.role) {
                    ROLE_USER -> ROLE_USER
                    ROLE_ASSISTANT -> ROLE_ASSISTANT
                    else -> return@mapNotNull null
                }
                val content = message.content.trim()
                if (content.isEmpty() || content.length > MAX_ENTRY_LENGTH) {
                    null
                } else {
                    CompanionTurn(role = role, content = content)
                }
            }
            .takeLast(MAX_TURNS)

        val kept = mutableListOf<CompanionTurn>()
        var total = 0
        for (index in usable.indices.reversed()) {
            val turn = usable[index]
            if (total + turn.content.length > MAX_TOTAL_LENGTH) break
            kept.add(0, turn)
            total += turn.content.length
        }
        return kept
    }
}
