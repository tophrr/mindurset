# 0011 — The client token is a speed bump, not authentication

Status: accepted, 1 December 2026.
Touches: `worker/src/index.ts`, `worker/src/client-token.ts`, generation routes request headers,
`app/build.gradle.kts` (`CLIENT_TOKEN`), `GenerationClient`, `.github/workflows/android.yml`.

## Context

The generation endpoints (`/v1/chat`, `/v1/reframe`, `/v1/reframe/stream`, `/v1/summarise`) answer
anyone who knows the URL. The only control was the platform rate limiter: 30 requests per 60 seconds,
keyed on `x-user-id` when present and on `cf-connecting-ip` otherwise. The app never sends
`x-user-id`, so every user behind one campus NAT shares a single bucket, and a script that ignores the
app entirely spends the AI Gateway quota at whatever rate that bucket allows.

The model key itself is not in the app. It lives in Cloudflare (BYOK), so the exposure is quota and
reputation — a public endpoint that will happily generate text for anyone who points a scraper at it —
not key theft.

## Decision

The Worker reads a secret `CLIENT_TOKEN`. When it is set and non-blank, every generation route
requires the request header `x-mindurset-client` whose value equals the secret; otherwise it returns
`401 {"error":"unauthorized"}` before the rate limiter runs and before the body is parsed. When the
secret is unset or blank the routes stay open, so an existing deployment keeps serving until the
secret is set. `/v1/health` stays open, and the mirror routes keep their Firebase verification
untouched.

The Android client carries the same value as `BuildConfig.CLIENT_TOKEN`, fed by the Gradle property
`mindurset.clientToken` or the environment variable `MINDURSET_CLIENT_TOKEN`, defaulting to an empty
string so a contributor build still compiles. `GenerationClient` sends the header only when the value
is non-blank, on all three generation calls, and changes nothing else about the request.

The comparison is a length-folded XOR loop rather than `===`, so it does not exit at the first
differing character. That closes the trivial timing probe. It does not make the value a credential.

## What this actually protects

An APK is not a trust boundary. `BuildConfig.CLIENT_TOKEN` is a plain string in the compiled DEX;
`strings`, `apktool` or a decompiler recovers it in minutes. Treat the token as public the moment a
build carrying it is distributed.

So the gate is honest about its job:

- It stops **casual scraping**: a crawler that found the URL, a copied `curl` from a blog post, a
  script that never looked at the app. Those get a 401 and cost nothing.
- It **does not stop a determined attacker**, who extracts the token from the APK and keeps spending
  the same quota. Replacing the token then costs a new app release, which is why it should not be
  rotated on a schedule.

The controls that carry the real weight are unchanged and are not replaced by this:

1. **The rate limiter** still runs after the gate and is still the thing that bounds a single
   caller's spend.
2. **Play Integrity** is the eventual answer for "is this request from a genuine, unmodified
   install". The app already links `play-core-integrity`; no verdict is checked today, so a future
   decision would attach it to the same route gate.
3. **The provider key stays in Cloudflare** (BYOK). Nothing in the app can leak it, so the worst case
   of a leaked client token is spent quota and a bad reputation, not a stolen credential.

## Rollout order

The secret and the carrying build must not cross: a gated Worker with an ungated app returns 401 to
every existing install, and an ungated Worker with a gated app keeps working (the header is ignored).

1. Ship the app build that carries `CLIENT_TOKEN` first, or set the Worker secret first and ship the
   app in the same window. While the secret is unset the Worker is open, so shipping the app first is
   the safe order: no client can be locked out.
2. Set the secret with `wrangler secret put CLIENT_TOKEN` and redeploy. From that point an app build
   without the value is refused.
3. Verify with one request from a current build (200) and one `curl` without the header (401).

A build whose `CLIENT_TOKEN` is empty still compiles and still talks to an ungated Worker, which is
what keeps contributors and the debug loop working.

## Consequences

- One more secret to set per environment. The Worker test suite covers set, unset, wrong, missing and
  blank, so the fail-open path cannot regress silently.
- The token is per-deployment, not per-user: it does not separate users, does not replace
  `x-user-id`, and does not change the rate-limit key. A shared campus NAT still shares one bucket.
- Rotation is a release, not a secret update, because the value lives in shipped APKs. Plan for it
  only if the token is actually abused, and expect old builds to break when it changes.
- Because the refusal happens before the limiter and before the body read, a rejected request costs
  no rate-limit slot and no JSON parse, and the refusal shape is fixed.

## Alternatives considered

- **A per-install token minted by a registration endpoint.** Requires an account server and a session
  on a backend, both of which the project does not have.
- **Play Integrity only, now.** It is the right long-term control, but it needs a Google Cloud
  project, a verdict check and a fallback path for devices without Play services. The client token is
  the small step that can land today and does not block that work.
- **Leaving the endpoints open and tightening the limiter.** The limiter is per Cloudflare location
  and approximate, and one bucket per NAT means tightening it punishes real users before it punishes
  a scraper.
