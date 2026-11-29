import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from "vitest";
import worker, { type WorkerEnv } from "../src/index";
import {
  FIREBASE_JWKS_URL,
  MAX_BACKUP_BYTES,
  resetJwksCache,
  type D1DatabaseBinding,
  type D1PreparedStatement,
  type D1Result,
} from "../src/mirror";

const PROJECT_ID = "mindurset-test-project";
const SESSION_KEY_A = "a".repeat(64);
const SESSION_UUID_B = "123e4567-e89b-12d3-a456-426614174000";

interface SummaryRow {
  user_key: string;
  session_key: string;
  period_start: number;
  period_end: number;
  check_in_count: number;
  reframe_count: number;
  journal_count: number;
  trend: string;
  risk_level: string;
  written_at: number;
}

interface BackupRow {
  user_key: string;
  envelope_version: string;
  ciphertext: Uint8Array;
  includes_journal: number;
  byte_size: number;
  written_at: number;
}

/**
 * In-memory D1 test double that mirrors the SQLite upsert keys and records
 * every SQL call and bound parameter tuple so tests can assert zero writes on
 * rejected requests and exact parameter stripping on accepted writes.
 */
function createFakeD1(options: { throwOnRun?: boolean } = {}) {
  const summaries = new Map<string, SummaryRow>();
  const backups = new Map<string, BackupRow>();
  const statements: Array<{ sql: string; bindings: unknown[] }> = [];
  let prepareCount = 0;

  const db: D1DatabaseBinding = {
    prepare(sql: string): D1PreparedStatement {
      prepareCount += 1;
      let bound: unknown[] = [];
      const stmt: D1PreparedStatement = {
        bind(...values: unknown[]) {
          bound = values;
          return stmt;
        },
        async run<T = unknown>(): Promise<D1Result<T>> {
          statements.push({ sql, bindings: bound });
          if (options.throwOnRun) {
            throw new Error("D1 unavailable");
          }

          if (sql.includes("INSERT INTO summary_mirror")) {
            const [
              user_key,
              session_key,
              period_start,
              period_end,
              check_in_count,
              reframe_count,
              journal_count,
              trend,
              risk_level,
              written_at,
            ] = bound as [
              string,
              string,
              number,
              number,
              number,
              number,
              number,
              string,
              string,
              number,
            ];
            summaries.set(`${user_key}:${session_key}`, {
              user_key,
              session_key,
              period_start,
              period_end,
              check_in_count,
              reframe_count,
              journal_count,
              trend,
              risk_level,
              written_at,
            });
            return { success: true };
          }

          if (sql.includes("INSERT INTO backup_mirror")) {
            const [
              user_key,
              envelope_version,
              ciphertext,
              includes_journal,
              byte_size,
              written_at,
            ] = bound as [string, string, Uint8Array, number, number, number];
            backups.set(user_key, {
              user_key,
              envelope_version,
              ciphertext,
              includes_journal,
              byte_size,
              written_at,
            });
            return { success: true };
          }

          throw new Error(`Unexpected SQL: ${sql}`);
        },
        async first<T = unknown>(): Promise<T | null> {
          return null;
        },
        async all<T = unknown>(): Promise<D1Result<T>> {
          return { success: true, results: [] };
        },
      };
      return stmt;
    },
  };

  return {
    db,
    summaries,
    backups,
    statements,
    get prepareCount() {
      return prepareCount;
    },
  };
}

function encodeBase64Url(bytes: Uint8Array): string {
  let binary = "";
  for (const byte of bytes) {
    binary += String.fromCharCode(byte);
  }
  return btoa(binary).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");
}

function encodeJsonBase64Url(value: unknown): string {
  return encodeBase64Url(new TextEncoder().encode(JSON.stringify(value)));
}

async function signJwt(
  privateKey: CryptoKey,
  kid: string,
  claims: Record<string, unknown>,
): Promise<string> {
  const headerB64 = encodeJsonBase64Url({ alg: "RS256", typ: "JWT", kid });
  const payloadB64 = encodeJsonBase64Url(claims);
  const signingInput = new TextEncoder().encode(`${headerB64}.${payloadB64}`);
  const signature = await crypto.subtle.sign(
    "RSASSA-PKCS1-v1_5",
    privateKey,
    signingInput as Uint8Array<ArrayBuffer>,
  );
  return `${headerB64}.${payloadB64}.${encodeBase64Url(new Uint8Array(signature))}`;
}

async function sha256Hex(value: string): Promise<string> {
  const digest = await crypto.subtle.digest("SHA-256", new TextEncoder().encode(value));
  return Array.from(new Uint8Array(digest))
    .map((b) => b.toString(16).padStart(2, "0"))
    .join("");
}

function validSummaryBody(overrides: Record<string, unknown> = {}): Record<string, unknown> {
  return {
    session_key: SESSION_KEY_A,
    period_start: 1_700_000_000_000,
    period_end: 1_701_209_600_000,
    check_in_count: 5,
    reframe_count: 2,
    journal_count: 3,
    trend: "IMPROVING",
    risk_level: "L1",
    ...overrides,
  };
}

function validBackupBody(overrides: Record<string, unknown> = {}): Record<string, unknown> {
  return {
    envelope_version: "v1",
    ciphertext: btoa("opaque-encrypted-envelope-bytes"),
    includes_journal: false,
    ...overrides,
  };
}

function mirrorRequest(
  path: "/v1/mirror/summary" | "/v1/mirror/backup",
  body: unknown,
  token?: string,
  methodOverride?: string,
): Request {
  const method = methodOverride ?? (path === "/v1/mirror/summary" ? "POST" : "PUT");
  const headers: Record<string, string> = { "content-type": "application/json" };
  if (token !== undefined) {
    headers.authorization = `Bearer ${token}`;
  }
  return new Request(`http://worker.test${path}`, {
    method,
    headers,
    body: typeof body === "string" ? body : JSON.stringify(body),
  });
}

describe("D1 mirror endpoints", () => {
  let primaryKeyPair: CryptoKeyPair;
  let otherKeyPair: CryptoKeyPair;
  let primaryPublicJwk: JsonWebKey;
  let jwksFetchCount = 0;

  beforeAll(async () => {
    primaryKeyPair = (await crypto.subtle.generateKey(
      {
        name: "RSASSA-PKCS1-v1_5",
        modulusLength: 2048,
        publicExponent: new Uint8Array([1, 0, 1]),
        hash: "SHA-256",
      },
      true,
      ["sign", "verify"],
    )) as CryptoKeyPair;

    otherKeyPair = (await crypto.subtle.generateKey(
      {
        name: "RSASSA-PKCS1-v1_5",
        modulusLength: 2048,
        publicExponent: new Uint8Array([1, 0, 1]),
        hash: "SHA-256",
      },
      true,
      ["sign", "verify"],
    )) as CryptoKeyPair;

    primaryPublicJwk = (await crypto.subtle.exportKey(
      "jwk",
      primaryKeyPair.publicKey,
    )) as JsonWebKey;
  });

  beforeEach(() => {
    resetJwksCache();
    jwksFetchCount = 0;
    vi.stubGlobal(
      "fetch",
      vi.fn(async (input: string | URL | Request) => {
        const url = typeof input === "string" ? input : input instanceof URL ? input.href : input.url;
        if (url === FIREBASE_JWKS_URL) {
          jwksFetchCount += 1;
          return new Response(
            JSON.stringify({
              keys: [{ ...primaryPublicJwk, kid: "kid-primary", alg: "RS256", use: "sig" }],
            }),
            {
              status: 200,
              headers: {
                "content-type": "application/json",
                "cache-control": "public, max-age=3600",
              },
            },
          );
        }
        throw new Error(`Unexpected fetch URL: ${url}`);
      }),
    );
  });

  afterEach(() => {
    vi.unstubAllGlobals();
    vi.useRealTimers();
  });

  function makeClaims(overrides: Record<string, unknown> = {}): Record<string, unknown> {
    const nowSec = Math.floor(Date.now() / 1000);
    return {
      aud: PROJECT_ID,
      iss: `https://securetoken.google.com/${PROJECT_ID}`,
      sub: "firebase-uid-123",
      iat: nowSec - 30,
      exp: nowSec + 3600,
      ...overrides,
    };
  }

  it("writes one opaque row with a valid Firebase token and caches JWKS for max-age", async () => {
    const fakeD1 = createFakeD1();
    const env: WorkerEnv = { MIRROR: fakeD1.db, FIREBASE_PROJECT_ID: PROJECT_ID };
    const token = await signJwt(primaryKeyPair.privateKey, "kid-primary", makeClaims());

    const summaryRes = await worker.fetch(
      mirrorRequest("/v1/mirror/summary", validSummaryBody(), token),
      env,
    );
    expect(summaryRes.status).toBe(200);

    const expectedUserKey = await sha256Hex("firebase-uid-123");
    expect(fakeD1.summaries.size).toBe(1);
    const storedSummary = fakeD1.summaries.get(`${expectedUserKey}:${SESSION_KEY_A}`);
    expect(storedSummary).toBeDefined();
    expect(storedSummary?.user_key).toBe(expectedUserKey);
    expect(storedSummary?.user_key).not.toContain("firebase-uid-123");
    expect(storedSummary?.check_in_count).toBe(5);
    expect(storedSummary?.reframe_count).toBe(2);
    expect(storedSummary?.journal_count).toBe(3);
    expect(storedSummary?.trend).toBe("IMPROVING");
    expect(storedSummary?.risk_level).toBe("L1");

    const backupRes = await worker.fetch(
      mirrorRequest("/v1/mirror/backup", validBackupBody(), token),
      env,
    );
    expect(backupRes.status).toBe(200);
    expect(fakeD1.backups.size).toBe(1);
    const storedBackup = fakeD1.backups.get(expectedUserKey);
    expect(storedBackup?.envelope_version).toBe("v1");
    expect(storedBackup?.includes_journal).toBe(0);
    expect(storedBackup?.ciphertext).toBeInstanceOf(Uint8Array);
    expect(storedBackup?.byte_size).toBe(
      new TextEncoder().encode("opaque-encrypted-envelope-bytes").byteLength,
    );

    // Module-scope JWKS cache served the second request without refetching Google keys.
    expect(jwksFetchCount).toBe(1);
  });

  it("refetches JWKS once max-age expires", async () => {
    vi.useFakeTimers();
    vi.setSystemTime(new Date("2026-11-29T10:00:00Z"));
    const fakeD1 = createFakeD1();
    const env: WorkerEnv = { MIRROR: fakeD1.db, FIREBASE_PROJECT_ID: PROJECT_ID };
    const token = await signJwt(primaryKeyPair.privateKey, "kid-primary", makeClaims());

    expect(
      (await worker.fetch(mirrorRequest("/v1/mirror/summary", validSummaryBody(), token), env)).status,
    ).toBe(200);
    expect(jwksFetchCount).toBe(1);

    vi.advanceTimersByTime(3599 * 1000);
    expect(
      (await worker.fetch(mirrorRequest("/v1/mirror/summary", validSummaryBody(), token), env)).status,
    ).toBe(200);
    expect(jwksFetchCount).toBe(1);

    vi.advanceTimersByTime(2 * 1000);
    const freshToken = await signJwt(primaryKeyPair.privateKey, "kid-primary", makeClaims());
    expect(
      (await worker.fetch(mirrorRequest("/v1/mirror/summary", validSummaryBody(), freshToken), env))
        .status,
    ).toBe(200);
    expect(jwksFetchCount).toBe(2);
  });

  it("rejects missing, expired, wrong-aud, wrong-iss, and wrongly-signed tokens with 401 and writes nothing", async () => {
    const fakeD1 = createFakeD1();
    const env: WorkerEnv = { MIRROR: fakeD1.db, FIREBASE_PROJECT_ID: PROJECT_ID };
    const nowSec = Math.floor(Date.now() / 1000);

    const expiredToken = await signJwt(
      primaryKeyPair.privateKey,
      "kid-primary",
      makeClaims({ exp: nowSec - 10 }),
    );
    const wrongAudToken = await signJwt(
      primaryKeyPair.privateKey,
      "kid-primary",
      makeClaims({ aud: "other-firebase-project" }),
    );
    const wrongIssToken = await signJwt(
      primaryKeyPair.privateKey,
      "kid-primary",
      makeClaims({ iss: "https://securetoken.google.com/other-firebase-project" }),
    );
    const forgedKeyToken = await signJwt(
      otherKeyPair.privateKey,
      "kid-primary",
      makeClaims(),
    );

    const badRequests: Array<[string, Request]> = [
      ["missing auth header", mirrorRequest("/v1/mirror/summary", validSummaryBody())],
      ["expired token", mirrorRequest("/v1/mirror/summary", validSummaryBody(), expiredToken)],
      ["wrong aud", mirrorRequest("/v1/mirror/summary", validSummaryBody(), wrongAudToken)],
      ["wrong iss", mirrorRequest("/v1/mirror/summary", validSummaryBody(), wrongIssToken)],
      ["other signing key", mirrorRequest("/v1/mirror/backup", validBackupBody(), forgedKeyToken)],
    ];

    for (const [label, req] of badRequests) {
      const res = await worker.fetch(req, env);
      expect(res.status, label).toBe(401);
      expect(await res.json(), label).toEqual({ error: "unauthorized" });
    }

    expect(fakeD1.prepareCount).toBe(0);
    expect(fakeD1.summaries.size).toBe(0);
    expect(fakeD1.backups.size).toBe(0);
  });

  it("rejects any summary or backup payload containing a forbidden field rather than silently dropping it", async () => {
    const fakeD1 = createFakeD1();
    const env: WorkerEnv = { MIRROR: fakeD1.db, FIREBASE_PROJECT_ID: PROJECT_ID };
    const token = await signJwt(primaryKeyPair.privateKey, "kid-primary", makeClaims());

    const forbiddenPayloads: Array<{
      path: "/v1/mirror/summary" | "/v1/mirror/backup";
      body: Record<string, unknown>;
    }> = [
      { path: "/v1/mirror/summary", body: validSummaryBody({ note: "felt overwhelmed" }) },
      { path: "/v1/mirror/summary", body: validSummaryBody({ summary: "talked about exams" }) },
      {
        path: "/v1/mirror/summary",
        body: validSummaryBody({ session_summary: "user stressed" }),
      },
      { path: "/v1/mirror/summary", body: validSummaryBody({ journal_body: "private entry" }) },
      { path: "/v1/mirror/summary", body: validSummaryBody({ safety_trigger: "trigger text" }) },
      { path: "/v1/mirror/summary", body: validSummaryBody({ email: "student@example.ac.id" }) },
      { path: "/v1/mirror/summary", body: validSummaryBody({ user_id: "device-local-id" }) },
      {
        path: "/v1/mirror/summary",
        body: validSummaryBody({ nested: { note: "hidden inside object" } }),
      },
      { path: "/v1/mirror/backup", body: validBackupBody({ email: "student@example.ac.id" }) },
      { path: "/v1/mirror/backup", body: validBackupBody({ message: "chat text" }) },
    ];

    for (const { path, body } of forbiddenPayloads) {
      const res = await worker.fetch(mirrorRequest(path, body, token), env);
      expect(res.status).toBe(400);
      const err = (await res.json()) as { error: string };
      expect(err.error).toBe("forbidden_field");
    }

    expect(fakeD1.prepareCount).toBe(0);
    expect(fakeD1.summaries.size).toBe(0);
    expect(fakeD1.backups.size).toBe(0);
  });

  it("rejects an oversized backup (> 1 MiB) before any D1 insert", async () => {
    const fakeD1 = createFakeD1();
    const env: WorkerEnv = { MIRROR: fakeD1.db, FIREBASE_PROJECT_ID: PROJECT_ID };
    const token = await signJwt(primaryKeyPair.privateKey, "kid-primary", makeClaims());

    const oversizedCiphertext = "A".repeat(MAX_BACKUP_BYTES + 4);
    const oversizedJson = JSON.stringify(
      validBackupBody({ ciphertext: oversizedCiphertext }),
    );
    expect(new TextEncoder().encode(oversizedJson).byteLength).toBeGreaterThan(MAX_BACKUP_BYTES);

    const res = await worker.fetch(
      mirrorRequest("/v1/mirror/backup", oversizedJson, token),
      env,
    );
    expect(res.status).toBe(413);
    expect(await res.json()).toEqual({ error: "payload_too_large" });
    expect(fakeD1.prepareCount).toBe(0);
    expect(fakeD1.backups.size).toBe(0);
  });

  it("rejects an unknown envelope version and strips unknown benign JSON fields", async () => {
    const fakeD1 = createFakeD1();
    const env: WorkerEnv = { MIRROR: fakeD1.db, FIREBASE_PROJECT_ID: PROJECT_ID };
    const token = await signJwt(primaryKeyPair.privateKey, "kid-primary", makeClaims());

    const badVersion = await worker.fetch(
      mirrorRequest("/v1/mirror/backup", validBackupBody({ envelope_version: "v99" }), token),
      env,
    );
    expect(badVersion.status).toBe(400);
    expect(await badVersion.json()).toEqual({ error: "unsupported_envelope_version" });
    expect(fakeD1.prepareCount).toBe(0);

    const summaryWithExtra = await worker.fetch(
      mirrorRequest(
        "/v1/mirror/summary",
        validSummaryBody({ client_build: 42, extra_flag: true }),
        token,
      ),
      env,
    );
    expect(summaryWithExtra.status).toBe(200);
    // Exact 10 bound parameters for summary_mirror — unknown fields were stripped.
    expect(fakeD1.statements[0]?.bindings).toHaveLength(10);
    expect(fakeD1.statements[0]?.bindings).not.toContain(42);
    expect(fakeD1.statements[0]?.bindings).not.toContain(true);

    const backupWithExtra = await worker.fetch(
      mirrorRequest(
        "/v1/mirror/backup",
        validBackupBody({ client_build: 99, extra_flag: "ignored" }),
        token,
      ),
      env,
    );
    expect(backupWithExtra.status).toBe(200);
    // Exact 6 bound parameters for backup_mirror — unknown fields were stripped.
    expect(fakeD1.statements[1]?.bindings).toHaveLength(6);
    expect(fakeD1.statements[1]?.bindings).not.toContain(99);
    expect(fakeD1.statements[1]?.bindings).not.toContain("ignored");
  });

  it("updates rather than duplicates when two writes share the same opaque key", async () => {
    const fakeD1 = createFakeD1();
    const env: WorkerEnv = { MIRROR: fakeD1.db, FIREBASE_PROJECT_ID: PROJECT_ID };
    const token = await signJwt(primaryKeyPair.privateKey, "kid-primary", makeClaims());
    const userKey = await sha256Hex("firebase-uid-123");

    await worker.fetch(
      mirrorRequest(
        "/v1/mirror/summary",
        validSummaryBody({ check_in_count: 3, trend: "STEADY", risk_level: "L0" }),
        token,
      ),
      env,
    );
    await worker.fetch(
      mirrorRequest(
        "/v1/mirror/summary",
        validSummaryBody({ check_in_count: 8, trend: "IMPROVING", risk_level: "L1" }),
        token,
      ),
      env,
    );

    expect(fakeD1.summaries.size).toBe(1);
    const updatedSummary = fakeD1.summaries.get(`${userKey}:${SESSION_KEY_A}`);
    expect(updatedSummary?.check_in_count).toBe(8);
    expect(updatedSummary?.trend).toBe("IMPROVING");
    expect(updatedSummary?.risk_level).toBe("L1");

    // Different opaque session key creates a second row for the same user.
    await worker.fetch(
      mirrorRequest(
        "/v1/mirror/summary",
        validSummaryBody({ session_key: SESSION_UUID_B, check_in_count: 1 }),
        token,
      ),
      env,
    );
    expect(fakeD1.summaries.size).toBe(2);

    // Two backup writes for the same opaque user key update in place.
    await worker.fetch(
      mirrorRequest(
        "/v1/mirror/backup",
        validBackupBody({ ciphertext: btoa("first-cipher"), includes_journal: false }),
        token,
      ),
      env,
    );
    await worker.fetch(
      mirrorRequest(
        "/v1/mirror/backup",
        validBackupBody({ ciphertext: btoa("second-longer-cipher"), includes_journal: true }),
        token,
      ),
      env,
    );

    expect(fakeD1.backups.size).toBe(1);
    const updatedBackup = fakeD1.backups.get(userKey);
    expect(updatedBackup?.includes_journal).toBe(1);
    expect(updatedBackup?.byte_size).toBe("second-longer-cipher".length);
  });

  it("fails mirror routes independently if D1 is down without affecting generation routes", async () => {
    const failingD1 = createFakeD1({ throwOnRun: true });
    const env: WorkerEnv = { MIRROR: failingD1.db, FIREBASE_PROJECT_ID: PROJECT_ID };
    const token = await signJwt(primaryKeyPair.privateKey, "kid-primary", makeClaims());

    const mirrorRes = await worker.fetch(
      mirrorRequest("/v1/mirror/summary", validSummaryBody(), token),
      env,
    );
    expect(mirrorRes.status).toBe(503);
    expect(await mirrorRes.json()).toEqual({ error: "mirror_unavailable" });

    // Generation routes never touch MIRROR and still respond normally.
    const reframeRes = await worker.fetch(
      new Request("http://worker.test/v1/reframe", {
        method: "POST",
        headers: { "content-type": "application/json" },
        body: JSON.stringify({ thought: "I am worried about my exam." }),
      }),
      env,
    );
    expect(reframeRes.status).toBe(200);

    const chatRes = await worker.fetch(
      new Request("http://worker.test/v1/chat", {
        method: "POST",
        headers: { "content-type": "application/json" },
        body: JSON.stringify({ message: "hello" }),
      }),
      env,
    );
    expect(chatRes.status).toBe(200);
  });
});
