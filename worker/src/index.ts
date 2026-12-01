// Mind-Ur-Set Worker.
//
// The HTTP surface is unchanged from the stub: the same four paths, the same
// contract/generation-v1.schema.json response shape, so the Android client
// needs no code change to start receiving real answers. The stub's fixed JSON
// is now the offline fallback, not the normal path.
//
// Real generation runs through Workers AI behind the `AI` platform binding. A
// missing binding, a model error, or malformed model output returns a
// contract-valid 200 with model_version "offline-fallback"; repeated output
// guardrail rejections return a contract-valid 200 with
// model_version "guardrail-signpost-v1".

import { isClientAuthorized } from "./client-token";
import { handleMirrorRequest, type MirrorEnv } from "./mirror";
import { health, runGeneration, runReframeStream, type Env, type GenerationKind } from "./pipeline";

export type { GenerationResponse } from "./contract";
export type { StreamEvent, StreamSource } from "./stream";
export type WorkerEnv = Env & MirrorEnv;

function json(body: unknown, status = 200, extraHeaders: Record<string, string> = {}): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { "content-type": "application/json; charset=utf-8", ...extraHeaders },
  });
}

/**
 * The key a generation request is counted against.
 *
 * Once the client sends an account uid (the Firebase work in the proposal) that
 * is the key. Until then the edge client address is the only stable identifier
 * a request carries; Cloudflare discourages IP keys because a mobile network
 * shares one address across many people, so the limit below is deliberately
 * loose and exists to stop a runaway loop, not to police users.
 */
function rateLimitKey(request: Request): string {
  const uid = request.headers.get("x-user-id")?.trim();
  if (uid) return `uid:${uid}`;
  const ip = request.headers.get("cf-connecting-ip")?.trim();
  return `ip:${ip && ip.length > 0 ? ip : "anonymous"}`;
}

function generationKind(pathname: string): GenerationKind | null {
  if (pathname === "/v1/reframe") return "reframe";
  if (pathname === "/v1/chat") return "chat";
  if (pathname === "/v1/summarise") return "summarise";
  return null;
}

export default {
  async fetch(request: Request, env: WorkerEnv = {}): Promise<Response> {
    const { pathname } = new URL(request.url);
    const method = request.method.toUpperCase();

    if (pathname === "/v1/health") {
      return method === "GET"
        ? json(health(env))
        : json({ error: "method_not_allowed" }, 405);
    }

    if (pathname === "/v1/mirror/summary") {
      return method === "POST"
        ? handleMirrorRequest("summary", request, {
            MIRROR: env.MIRROR,
            FIREBASE_PROJECT_ID: env.FIREBASE_PROJECT_ID,
          })
        : json({ error: "method_not_allowed" }, 405);
    }

    if (pathname === "/v1/mirror/backup") {
      return method === "PUT"
        ? handleMirrorRequest("backup", request, {
            MIRROR: env.MIRROR,
            FIREBASE_PROJECT_ID: env.FIREBASE_PROJECT_ID,
          })
        : json({ error: "method_not_allowed" }, 405);
    }

    const {
      MIRROR: _mirror,
      FIREBASE_PROJECT_ID: _projectId,
      CLIENT_TOKEN: clientToken,
      ...generationEnv
    } = env;

    const isStreamReframe = pathname === "/v1/reframe/stream";
    const kind = isStreamReframe ? null : generationKind(pathname);
    if (isStreamReframe || kind !== null) {
      if (method !== "POST") {
        return json({ error: "method_not_allowed" }, 405);
      }

      // Before the limiter and before the body: an unauthenticated caller must not
      // spend a rate-limit slot or a JSON parse, and the refusal is a fixed shape.
      if (!isClientAuthorized(request, clientToken)) {
        return json({ error: "unauthorized" }, 401);
      }

      const limiter = generationEnv.RATE_LIMITER;
      if (limiter) {
        const { success } = await limiter.limit({ key: rateLimitKey(request) });
        if (!success) {
          return json({ error: "rate_limited" }, 429, { "retry-after": "60" });
        }
      }

      let body: unknown;
      try {
        body = await request.json();
      } catch {
        return json({ error: "invalid_json" }, 400);
      }

      if (isStreamReframe || kind === null) {
        return new Response(runReframeStream(body, generationEnv), {
          status: 200,
          headers: {
            "content-type": "application/x-ndjson",
            "cache-control": "no-store",
          },
        });
      }

      return json(await runGeneration(kind, body, generationEnv));
    }

    return json({ error: "not_found" }, 404);
  },
};
