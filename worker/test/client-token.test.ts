import { describe, expect, it, vi } from "vitest";
import Ajv2020 from "ajv/dist/2020.js";
import schema from "../../contract/generation-v1.schema.json";
import worker from "../src/index";
import { CLIENT_TOKEN_HEADER } from "../src/client-token";
import type { Env } from "../src/pipeline";

const ajv = new Ajv2020({ allErrors: true, strict: false });
const validate = ajv.compile(schema);

// A fixture value, not a secret: low entropy on purpose so the repo secret scan ignores it.
const TOKEN = "test-client-token";

const ROUTES: Array<{ path: string; body: unknown }> = [
  { path: "/v1/reframe", body: { thought: "Exams are weighing on me." } },
  { path: "/v1/chat", body: { message: "Hello.", mode: "listen" } },
  { path: "/v1/reframe/stream", body: { thought: "Exams are weighing on me." } },
  { path: "/v1/summarise", body: { transcript: ["I am worried about my exam."] } },
];

function post(
  path: string,
  body: unknown,
  env: Env,
  headers: Record<string, string> = {},
): Promise<Response> {
  return worker.fetch(
    new Request(`http://worker.test${path}`, {
      method: "POST",
      headers: { "content-type": "application/json", ...headers },
      body: typeof body === "string" ? body : JSON.stringify(body),
    }),
    env,
  );
}

describe("client token gate", () => {
  it("refuses every generation route when the header is absent and the token is set", async () => {
    for (const route of ROUTES) {
      const res = await post(route.path, route.body, { CLIENT_TOKEN: TOKEN });
      expect(res.status, route.path).toBe(401);
      expect(await res.json()).toEqual({ error: "unauthorized" });
    }
  });

  it("refuses a wrong value of any length", async () => {
    for (const route of ROUTES) {
      const shorter = await post(route.path, route.body, { CLIENT_TOKEN: TOKEN }, {
        [CLIENT_TOKEN_HEADER]: "test-client",
      });
      expect(shorter.status, `${route.path} shorter`).toBe(401);

      const sameLength = await post(route.path, route.body, { CLIENT_TOKEN: TOKEN }, {
        [CLIENT_TOKEN_HEADER]: "Xest-client-token",
      });
      expect(sameLength.status, `${route.path} same length`).toBe(401);

      const longer = await post(route.path, route.body, { CLIENT_TOKEN: TOKEN }, {
        [CLIENT_TOKEN_HEADER]: `${TOKEN}-extra`,
      });
      expect(longer.status, `${route.path} longer`).toBe(401);
    }
  });

  it("refuses before reading the body, so malformed JSON is a 401 and not a 400", async () => {
    const res = await post("/v1/reframe", "{not json", { CLIENT_TOKEN: TOKEN });
    expect(res.status).toBe(401);
    expect(await res.json()).toEqual({ error: "unauthorized" });
  });

  it("accepts the exact token and keeps the v1 response shape", async () => {
    const env: Env = { CLIENT_TOKEN: TOKEN };
    const headers = { [CLIENT_TOKEN_HEADER]: TOKEN };

    for (const path of ["/v1/reframe", "/v1/chat", "/v1/summarise"]) {
      const res = await post(path, ROUTES.find((route) => route.path === path)?.body, env, headers);
      expect(res.status, path).toBe(200);
      expect(validate(await res.json()), path).toBe(true);
    }

    const stream = await post(
      "/v1/reframe/stream",
      { thought: "Exams are weighing on me." },
      env,
      headers,
    );
    expect(stream.status).toBe(200);
    expect(stream.headers.get("content-type")).toBe("application/x-ndjson");
    const lines = (await stream.text()).split("\n").filter((line) => line.length > 0);
    expect(lines.length).toBeGreaterThan(0);
    expect(JSON.parse(lines[0] ?? "").type).toBe("ack");
  });

  it("leaves the routes open when the token is unset or blank", async () => {
    for (const env of [{}, { CLIENT_TOKEN: "" }, { CLIENT_TOKEN: "   " }] as Env[]) {
      for (const route of ROUTES) {
        const res = await post(route.path, route.body, env);
        expect(res.status, `${route.path} ${JSON.stringify(env)}`).toBe(200);
      }
    }
  });

  it("keeps /v1/health open whether or not the token is set", async () => {
    for (const env of [{}, { CLIENT_TOKEN: TOKEN }] as Env[]) {
      const res = await worker.fetch(new Request("http://worker.test/v1/health"), env);
      expect(res.status).toBe(200);
      expect(await res.json()).toMatchObject({ ok: true });
    }
  });

  it("runs the limiter for an authorized request and never calls the model on a refusal", async () => {
    const limit = vi.fn(async () => ({ success: true }));
    const run = vi.fn(async () => ({ response: "{}" }));
    const env: Env = {
      CLIENT_TOKEN: TOKEN,
      RATE_LIMITER: { limit },
      AI: { run },
    };

    const refused = await post("/v1/reframe", { thought: "Exams are weighing on me." }, env);
    expect(refused.status).toBe(401);
    expect(limit).not.toHaveBeenCalled();
    expect(run).not.toHaveBeenCalled();

    const allowed = await post(
      "/v1/reframe",
      { thought: "Exams are weighing on me." },
      env,
      { [CLIENT_TOKEN_HEADER]: TOKEN },
    );
    expect(allowed.status).toBe(200);
    expect(limit).toHaveBeenCalledTimes(1);
  });
});
