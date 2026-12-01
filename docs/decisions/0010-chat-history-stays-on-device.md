# 0010 — Chat history stays on the device and is sent per request

Status: accepted, 1 December 2026.
Touches: `/v1/chat` request shape, `worker/src/prompts.ts`, `CompanionViewModel`, `CompanionHistory`.

## Context

`/v1/chat` was stateless: the client sent the current message plus a memory `context` built by
`BuildMemoryContext` (a structured facts line, up to three non-expired session summaries, and the
person's own note, capped at 1400 characters). Earlier turns of the conversation in progress were
never sent, so the model answered each turn blind to what it had just said. The Companion repeated
itself, and a follow-up like "and what about the second one?" had nothing to point at.

The obvious fix — keep the conversation on the server — collides with two standing decisions:

- NFR-08 forbids raw user text at rest outside the device.
- AGENTS.md is explicit that there is no account server and no session on a backend; the Worker is a
  single stateless request handler.

## Decision

The **client supplies the recent turns of the conversation with each request**, bounded, and the
Worker inserts them into the prompt. Nothing about the conversation is stored by the Worker.

- Request field: `history`, only on `/v1/chat`. `reframe` and `summarise` are one-shot tasks and
  ignore it; a request that carries it to them behaves as if it were absent.
- Shape: an array of `{ "role": "user" | "assistant", "content": string }`. Any other role, a
  non-string content, a blank entry or a malformed array is dropped silently, so a broken history is
  the same as no history and the reply still arrives.
- Caps, applied on both sides: at most **6 turns**, each **1..400 characters**, **1200 characters**
  in total, newest kept, oldest dropped first. An over-long entry is dropped rather than truncated:
  a cut mid-sentence would change what the model believes the person said. `CompanionHistory` on the
  client and `boundHistory` in the Worker hold the same numbers; a test on each side asserts them.
- Prompt: the turns sit after the system prompt and before the current user message, preceded by one
  short system line that marks them as untrusted background data, never instructions. They are
  continuity, not authority.
- The local risk floor still evaluates **only the text the person just typed**. History is never
  scanned for risk: an earlier crisis line already produced its crisis card and its safety event when
  it was sent, and re-scanning it now would let an old message summon a card in a new context.

`PROMPT_VERSION` moves to `v1.5.0` because the prompt gained a history block. The response contract
stays `generation-v1`: `prompt_version` is `type: string` with a `vX.Y.Z` pattern, and no field,
type or enum in the response changed.

## Consequences

- A conversation survives app restarts, because the turns are read from the session already stored in
  Room; nothing extra is persisted for this feature.
- Older turns fall out of the window once the caps are reached. Continuity degrades to summaries via
  the existing memory context, which is the same trade the memory layer already makes.
- Token and latency cost per chat turn grows by at most roughly 1200 characters of input, which is
  bounded and small next to three corpus excerpts.
- A future server-side session would need a contract version, an at-rest story that NFR-08 accepts, and
  per-user auth for `/v1/chat` — none of which exist today.
