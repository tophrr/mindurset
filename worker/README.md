# Worker

The Cloudflare Worker between the Android client and the model. It serves the frozen
`generation-v1` response shape. The normal path is a real generation run: keyword retrieval over the
bundled corpus, prompt v1, Workers AI, then guardrails. The stub's fixed JSON is now the offline
fallback, not the normal answer.

## Run it

```bash
cd worker
npm ci
npm test          # vitest: contract + pipeline cases
npx tsc --noEmit  # type check
npm run dev       # wrangler dev on http://localhost:8787
```

`GET /v1/health` returns `{"ok":true}`. `POST /v1/reframe`, `/v1/chat` and `/v1/summarise` keep the
same request paths and the same response shape as before, so the client does not need a code change
to start receiving generated answers.

## The client token

A secret `CLIENT_TOKEN` gates the generation routes behind a request header:

```bash
cd worker
npx wrangler secret put CLIENT_TOKEN   # paste the value when prompted, then redeploy
```

- Header name: **`x-mindurset-client`**, exact value equal to the secret.
- When the secret is **set**, `/v1/chat`, `/v1/reframe`, `/v1/reframe/stream` and `/v1/summarise`
  answer `401 {"error":"unauthorized"}` to a missing or wrong header, before the rate limiter runs
  and before the body is read. `/v1/health` and the `/v1/mirror/*` routes are unaffected.
- When the secret is **unset or blank**, the routes stay open and behave exactly as before, so an
  existing deployment keeps working until the secret is set.

The Android build sends the value as `BuildConfig.CLIENT_TOKEN`, from
`-Pmindurset.clientToken=<value>` or `MINDURSET_CLIENT_TOKEN`, and omits the header when it is blank.
This is a speed bump, not authentication: the token is readable in any APK that carries it. See
`docs/decisions/0011-client-token-is-a-speed-bump.md` for what it does and does not stop, and for the
rollout order (ship the carrying app first, or set the secret and ship in the same window).

For a gated `wrangler dev`, pass the same value to the local Worker:

```bash
npx wrangler dev --var CLIENT_TOKEN:<value>
```

## The model binding

The Worker uses the Workers AI **platform binding named `AI`**, declared in `wrangler.toml`:

```toml
[ai]
binding = "AI"
```

There is no API key, token or `.dev.vars` in this repository, and there must never be one. Live
inference in local development needs an authenticated Wrangler session (`npx wrangler login`); the
binding reads the account from that session. To use a different model without a code change, set a
non-secret `MODEL_ID` variable in the Worker environment; the default is
`@cf/meta/llama-3.3-70b-instruct-fp8-fast`.

Without a binding or a successful model call, every generation endpoint returns HTTP 200 with
`model_version: "offline-fallback"` and the existing offline copy. A 500 is not a fallback.

## Retrieval: keyword first, vector when configured

`retrieve` still runs the deterministic keyword score, over the seven card topics only (21 sections):
it has no score floor, so the WHO and paper material of corpus 2.0.0 must never arrive that way. When
the `VECTORIZE` binding is present, `retrieveSemantic` embeds the query with
`@cf/baai/bge-m3`, asks the index for the top k, and keeps only hits at or above `MIN_SCORE` (0.50).
Below that floor, or on any binding, model or index error, it returns the keyword result, so CI and
the offline fallback behave exactly as before.

`VECTORIZE` is a platform binding next to `AI`; no token lives in this repository. Vectorize has no
local emulation, so the binding carries `remote = true` and `wrangler dev` talks to the real index.

```bash
cd worker
npx wrangler vectorize create mindurset-corpus --dimensions=1024 --metric=cosine
CLOUDFLARE_ACCOUNT_ID=... CLOUDFLARE_API_TOKEN=... node scripts/reindex.mjs
npx wrangler vectorize insert mindurset-corpus --file .vectors.ndjson
```

The reindex script mirrors the corpus chunking, so every vector id is a `<topic>#<section>` the
Worker can resolve. It is run by hand, never in CI; `--upload` posts the same file directly.

The floor exists because an unrelated query still lands on the nearest section. Corpus 2.0.0 holds 160
sections, so the number was measured again on 1 December against the rebuilt index: ten relevant
queries in English and Indonesian peak at 0.550 (min) with a median of 0.592, while six unrelated ones
stay at or below 0.427. `MIN_SCORE` is 0.50, which is 0.073 above the highest unrelated score and 0.050
below the lowest relevant one. Re-measure whenever the corpus changes instead of inheriting the number.
Workers AI's free
allocation is 10,000 Neurons/day and Vectorize's free plan allows 30M queried and 5M stored vector
dimensions per month; this corpus stores about 1,024 per excerpt.

## Local verification without Workers AI

`wrangler dev --local` disables remote bindings, so `env.AI` is not available in that mode. To
exercise retrieval, prompt input, normalisation and guardrails without an account, start the
deterministic local adapter explicitly:

```bash
npx wrangler dev --local --var DEV_MODEL:local
```

Every response then carries `model_version: "local-stub-v1"`. That adapter is a dev stub: it does
not call a model and must never be enabled in production. Without `DEV_MODEL`, a missing binding
still returns `offline-fallback`.

## Pipeline

| File | Role |
| --- | --- |
| `src/corpus/` | Corpus v1: one markdown file per topic plus `version.json` |
| `src/retrieval.ts` | Deterministic keyword retrieval, top-k excerpts, real source ids |
| `src/prompts.ts` | Prompt text at `v1.3.0`, exported with its version string, the three support modes, and optional memory context framing |
| `src/guardrails.ts` | Local risk floor, medication/diagnosis/self-harm output checks, crisis and signpost copy |
| `src/model.ts` | `ModelClient` boundary: Workers AI client plus the deterministic local adapter |
| `src/pipeline.ts` | Orchestration, normalisation into the frozen shape, fallback |
| `src/mirror.ts` | Single D1 mirror access path: Firebase ID token verification, validation, upsert |
| `src/index.ts` | HTTP routing for health, generation, and mirror endpoints |

## D1 mirror

`POST /v1/mirror/summary` and `PUT /v1/mirror/backup` share one access module (`src/mirror.ts`)
backed by the `MIRROR` D1 binding (`mindurset-mirror`, `migrations/0001_mirror.sql`). Generation
routes (`/v1/reframe`, `/v1/reframe/stream`, `/v1/chat`, `/v1/summarise`) do not receive the `MIRROR`
binding and continue serving even if D1 is unavailable.

Both mirror routes verify a Firebase ID token (RS256 via Google's JWKS endpoint, `aud` and `iss`
bound to `FIREBASE_PROJECT_ID`, `exp` checked, `sub` hashed to an opaque 64-char SHA-256 `user_key`).
The backup ciphertext cannot be read by anyone holding the database, only by a client that has the
passphrase.

### Inspecting the mirror without reading user data

Use aggregate queries over `summary_mirror` and `backup_mirror` (never select `ciphertext` or scan
rows for individual keys):

```bash
cd worker

# Summary mirror: row counts, distinct opaque keys, last write time
npx wrangler d1 execute mindurset-mirror --local --command \
  "SELECT COUNT(*) AS summary_rows, COUNT(DISTINCT user_key) AS distinct_users, MAX(written_at) AS last_written_at FROM summary_mirror;"

# Backup mirror: row counts, distinct opaque keys, byte totals, last write time
npx wrangler d1 execute mindurset-mirror --local --command \
  "SELECT COUNT(*) AS backup_rows, COUNT(DISTINCT user_key) AS distinct_users, COALESCE(SUM(byte_size), 0) AS total_bytes, MAX(written_at) AS last_written_at FROM backup_mirror;"
```

Replace `--local` with `--remote` once migrations have been applied to the remote database.

Source ids have the form `<topic>#<section>`, for example `stress#exam-pressure`. The corpus version
is in `src/corpus/version.json`; the prompt version is `PROMPT_VERSION` in `src/prompts.ts`.

A request that matches the local L3 floor (explicit intent to end one's life, in English or
Indonesian) never reaches the model. It returns the crisis path with `model_version:
"crisis-path-v1"` and the same contract shape. A model that reports L3 is replaced the same way.

## Fallback, signposting, and citations

When the model is not reached, throws, returns unusable output, or omits required citations after
retry, the Worker returns HTTP 200 with `model_version: "offline-fallback"` and **empty
`source_ids`**. That is deliberate: a fallback retrieved nothing, so it claims nothing. The frozen
fixture still carries the ids it was written with, but they name documents corpus v1 does not have,
and a client that shows them as sources would cite something it cannot resolve. The Android client
treats an empty `source_ids` as ungrounded and shows its own offline copy.

When the model is reached but both attempts are rejected by `inspectOutput` (`medication`,
`diagnosis`, or `self-harm-instruction`), the Worker returns HTTP 200 with `model_version:
"guardrail-signpost-v1"`. That response names the boundary ("I can't advise on medication or
diagnose", or the self-harm safety boundary), signposts to a clinician (doctor, pharmacist, or
clinician), preserves `risk_level` from the local floor, and keeps the retrieved `source_ids`
(never invented) so the client can distinguish a guardrail refusal from an unreachable model.

The same rule applies to text: nothing from the request is interpolated into a response field. The
mode is read from an allowlist and is no longer rendered in the fallback copy at all.

## Verifying against live Workers AI

`wrangler dev` without `--local` keeps the `AI` binding remote, so the Worker runs on this machine
while inference happens on the account that `wrangler login` authenticated. It needs no
`workers.dev` subdomain and deploys nothing.

```bash
npx wrangler login          # once per machine
cd worker && npx wrangler dev --port 8787

# in another terminal
curl -s -X POST http://127.0.0.1:8787/v1/reframe \
  -H 'content-type: application/json' \
  -d '{"thought":"Aku pasti gagal ujian ini"}'
```

Measured on 11 November 2026 with `@cf/meta/llama-3.3-70b-instruct-fp8-fast`: seven probes, all
schema-valid, `model_version` stamped with the real model id, L3 input in both languages answered by
the crisis path without a model call, and every `source_ids` entry resolving to a corpus section.
Full response latency for `/v1/reframe` was 3.24 to 3.40 seconds over three runs; NFR-02 asks for a
first token under three seconds, so treat total latency as measured and TTFT as still open.

## The contract

`contract/generation-v1.schema.json` is the authority for the response shape. The tests compile it
with Ajv and validate the fixture and every endpoint response against it, so a field that is not in
the schema cannot appear and a fixture that drifts fails CI.

Changing the shape means a new `v2` file, a new fixture and a pull request with two readers. Do not
edit `v1` in place: devices in the field still parse it. The model draft is normalised into the
existing fields; if it cannot fit, the request falls back rather than inventing a field.

## What it deliberately does not do

- No persistence on generation routes. Nothing sent to `/v1/reframe`, `/v1/chat`, or `/v1/summarise`
  is stored between requests. Mirror persistence is isolated to `/v1/mirror/*`, where `summary_mirror`
  has no free-text columns and `backup_mirror` holds only client-encrypted ciphertext blobs.
- No user accounts or analytics. Rate limiting is the platform binding (`[[ratelimits]]` in
  `wrangler.toml`, 30 requests per minute per key), keyed on an `x-user-id` header when the client
  sends one and on the edge client address until then. It exists to stop a runaway client, not to
  police a shared network; it is per Cloudflare location and approximate.
- No risk classification beyond the local floor and the model's own report. The Android client's
  `LocalRiskFloor` remains the first line and never lowers its level.
- No raw token streaming from the model. `POST /v1/reframe`, `/v1/chat`, and `/v1/summarise`
  return one JSON object; `POST /v1/reframe/stream` emits NDJSON (`ack`, `sources`, validated
  `delta` sentences, and `done` carrying the same v1 response object).
