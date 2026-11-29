// Privacy-preserving D1 mirror access path (Proposal §7.1, §8.2; F-15, UC-22, NFR-08).
//
// This module is the single access path behind both mirror routes:
//   POST /v1/mirror/summary
//   PUT  /v1/mirror/backup
//
// Both routes share the same Firebase ID token authenticator, recursive
// forbidden-field rejection, allowlist stripping, and single D1 upsert helper.
// Generation routes (/v1/reframe, /v1/chat, /v1/summarise) never import or
// touch this module or the MIRROR binding.

import { isRiskLevel, type RiskLevel } from "./contract";

export const FIREBASE_JWKS_URL =
  "https://www.googleapis.com/service_accounts/v1/jwk/securetoken@system.gserviceaccount.com";
const FIREBASE_ISSUER_PREFIX = "https://securetoken.google.com/";

export const MAX_BACKUP_BYTES = 1024 * 1024; // 1 MiB
export const MAX_SUMMARY_BYTES = 16 * 1024; // 16 KiB

export type MirrorKind = "summary" | "backup";
export type MirrorTrend = "IMPROVING" | "STEADY" | "DIPPING" | "INSUFFICIENT_DATA";

export const ALLOWED_TRENDS = new Set<MirrorTrend>([
  "IMPROVING",
  "STEADY",
  "DIPPING",
  "INSUFFICIENT_DATA",
]);

export const ALLOWED_ENVELOPE_VERSIONS = new Set(["v1"]);

const OPAQUE_SHA256_RE = /^[0-9a-f]{64}$/i;
const OPAQUE_UUID_RE = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
const BASE64_CHAR_RE = /^[A-Za-z0-9+/=_-]+$/;
const BEARER_RE = /^Bearer\s+(\S+)$/i;

const SUMMARY_ALLOWED_KEYS = new Set([
  "session_key",
  "period_start",
  "period_end",
  "check_in_count",
  "reframe_count",
  "journal_count",
  "trend",
  "risk_level",
]);

const BACKUP_ALLOWED_KEYS = new Set([
  "envelope_version",
  "ciphertext",
  "includes_journal",
]);

const ALLOWED_KEYS_BY_KIND: Record<MirrorKind, Set<string>> = {
  summary: SUMMARY_ALLOWED_KEYS,
  backup: BACKUP_ALLOWED_KEYS,
};

const MAX_BODY_BYTES_BY_KIND: Record<MirrorKind, number> = {
  summary: MAX_SUMMARY_BYTES,
  backup: MAX_BACKUP_BYTES,
};

// Field tokens that indicate user-authored prose, safety trigger text, or
// plaintext identity joinable to a device without a key. Any match rejects the
// request rather than silently stripping it.
const FORBIDDEN_TOKENS = new Set([
  "note",
  "notes",
  "journal",
  "journals",
  "chat",
  "chats",
  "message",
  "messages",
  "thought",
  "thoughts",
  "transcript",
  "transcripts",
  "summary",
  "summaries",
  "trigger",
  "triggers",
  "sentence",
  "sentences",
  "email",
  "emails",
  "phone",
  "phones",
  "name",
  "names",
  "uid",
  "body",
  "bodies",
  "text",
  "content",
  "password",
  "passwords",
  "passphrase",
  "passphrases",
  "secret",
  "secrets",
  "gratitude",
  "challenge",
  "reframe",
]);

const FORBIDDEN_COMPACT_KEYS = new Set([
  "userid",
  "deviceid",
  "displayname",
  "fullname",
  "memorynote",
  "patternid",
  "firebaseuid",
  "safetytrigger",
  "sessionsummary",
]);

export interface D1Result<T = unknown> {
  results?: T[];
  success: boolean;
  meta?: Record<string, unknown>;
}

export interface D1PreparedStatement {
  bind(...values: unknown[]): D1PreparedStatement;
  run<T = unknown>(): Promise<D1Result<T>>;
  first<T = unknown>(colName?: string): Promise<T | null>;
  all<T = unknown>(): Promise<D1Result<T>>;
}

export interface D1DatabaseBinding {
  prepare(query: string): D1PreparedStatement;
}

export interface MirrorEnv {
  /** Cloudflare D1 binding declared as [[d1_databases]] in wrangler.toml. */
  MIRROR?: D1DatabaseBinding;
  /** Non-secret Firebase project id for ID token aud/iss verification. */
  FIREBASE_PROJECT_ID?: string;
}

export interface SummaryMirrorPayload {
  kind: "summary";
  session_key: string;
  period_start: number;
  period_end: number;
  check_in_count: number;
  reframe_count: number;
  journal_count: number;
  trend: MirrorTrend;
  risk_level: RiskLevel;
}

export interface BackupMirrorPayload {
  kind: "backup";
  envelope_version: "v1";
  ciphertext: Uint8Array;
  includes_journal: boolean;
  byte_size: number;
}

export type ValidatedMirrorPayload = SummaryMirrorPayload | BackupMirrorPayload;

export type MirrorWriteRecord =
  | (SummaryMirrorPayload & { user_key: string })
  | (BackupMirrorPayload & { user_key: string });

class MirrorHttpError extends Error {
  constructor(
    readonly status: number,
    readonly code: string,
    readonly detail?: string,
  ) {
    super(detail ?? code);
  }
}

interface JwkWithKid extends JsonWebKey {
  kid?: unknown;
}

interface JwksCacheEntry {
  keys: Map<string, CryptoKey>;
  expiresAtMs: number;
}

let jwksCache: JwksCacheEntry | null = null;

/** Clear the module-scoped Google JWKS cache (for unit tests). */
export function resetJwksCache(): void {
  jwksCache = null;
}

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === "object" && value !== null && !Array.isArray(value);
}

function jsonResponse(body: unknown, status = 200): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { "content-type": "application/json; charset=utf-8" },
  });
}

function decodeBase64UrlToBytes(input: string): Uint8Array {
  if (!/^[A-Za-z0-9_-]+$/.test(input)) {
    throw new MirrorHttpError(401, "unauthorized");
  }
  const padLen = (4 - (input.length % 4)) % 4;
  const base64 = input.replace(/-/g, "+").replace(/_/g, "/") + "=".repeat(padLen);
  let binary: string;
  try {
    binary = atob(base64);
  } catch {
    throw new MirrorHttpError(401, "unauthorized");
  }
  const bytes = new Uint8Array(binary.length);
  for (let i = 0; i < binary.length; i++) {
    bytes[i] = binary.charCodeAt(i);
  }
  return bytes;
}

function decodeCiphertextBase64(input: string): Uint8Array {
  if (input.length === 0 || !BASE64_CHAR_RE.test(input)) {
    throw new MirrorHttpError(400, "invalid_ciphertext");
  }
  const normalized = input.replace(/-/g, "+").replace(/_/g, "/");
  if (normalized.length % 4 === 1) {
    throw new MirrorHttpError(400, "invalid_ciphertext");
  }
  const padLen = (4 - (normalized.length % 4)) % 4;
  const padded = normalized.includes("=") ? normalized : normalized + "=".repeat(padLen);
  let binary: string;
  try {
    binary = atob(padded);
  } catch {
    throw new MirrorHttpError(400, "invalid_ciphertext");
  }
  if (binary.length === 0 || binary.length > MAX_BACKUP_BYTES) {
    throw new MirrorHttpError(400, "invalid_ciphertext");
  }
  const bytes = new Uint8Array(binary.length);
  for (let i = 0; i < binary.length; i++) {
    bytes[i] = binary.charCodeAt(i);
  }
  return bytes;
}

function parseJsonObjectFromBytes(bytes: Uint8Array): Record<string, unknown> {
  const decoded = new TextDecoder("utf-8", { fatal: true }).decode(bytes);
  const parsed: unknown = JSON.parse(decoded);
  if (!isRecord(parsed)) {
    throw new Error("not_an_object");
  }
  return parsed;
}

function parseMaxAgeSeconds(cacheControl: string | null): number {
  if (!cacheControl) return 0;
  if (/\bno-store\b/i.test(cacheControl) || /\bno-cache\b/i.test(cacheControl)) {
    return 0;
  }
  const match = cacheControl.match(/\bmax-age\s*=\s*(\d+)/i);
  if (!match || match[1] === undefined) return 0;
  const parsed = Number.parseInt(match[1], 10);
  return Number.isFinite(parsed) && parsed > 0 ? parsed : 0;
}

async function fetchGoogleJwks(nowMs: number): Promise<Map<string, CryptoKey>> {
  if (jwksCache !== null && nowMs < jwksCache.expiresAtMs) {
    return jwksCache.keys;
  }

  let response: Response;
  try {
    response = await fetch(FIREBASE_JWKS_URL);
  } catch {
    throw new MirrorHttpError(503, "auth_keys_unavailable");
  }

  if (!response.ok) {
    throw new MirrorHttpError(503, "auth_keys_unavailable");
  }

  let payload: unknown;
  try {
    payload = await response.json();
  } catch {
    throw new MirrorHttpError(503, "auth_keys_unavailable");
  }

  if (!isRecord(payload) || !Array.isArray(payload.keys)) {
    throw new MirrorHttpError(503, "auth_keys_unavailable");
  }

  const keys = new Map<string, CryptoKey>();
  for (const item of payload.keys as JwkWithKid[]) {
    if (!isRecord(item) || item.kty !== "RSA" || typeof item.kid !== "string" || !item.kid) {
      continue;
    }
    try {
      const imported = await crypto.subtle.importKey(
        "jwk",
        item,
        { name: "RSASSA-PKCS1-v1_5", hash: "SHA-256" },
        false,
        ["verify"],
      );
      keys.set(item.kid, imported);
    } catch {
      // Ignore malformed JWK entries rather than rejecting valid sibling keys.
    }
  }

  const maxAgeSeconds = parseMaxAgeSeconds(response.headers.get("cache-control"));
  jwksCache =
    maxAgeSeconds > 0
      ? { keys, expiresAtMs: nowMs + maxAgeSeconds * 1000 }
      : null;

  return keys;
}

/**
 * Verify a Firebase ID token using Google's RS256 JWKS and WebCrypto.
 * Returns the verified Firebase uid (`sub`) or throws MirrorHttpError(401).
 */
export async function verifyFirebaseIdToken(
  token: string,
  projectId: string,
  nowMs = Date.now(),
): Promise<string> {
  const parts = token.split(".");
  if (parts.length !== 3) {
    throw new MirrorHttpError(401, "unauthorized");
  }
  const [headerB64, payloadB64, sigB64] = parts as [string, string, string];
  if (!headerB64 || !payloadB64 || !sigB64) {
    throw new MirrorHttpError(401, "unauthorized");
  }

  let header: Record<string, unknown>;
  try {
    header = parseJsonObjectFromBytes(decodeBase64UrlToBytes(headerB64));
  } catch {
    throw new MirrorHttpError(401, "unauthorized");
  }

  if (header.alg !== "RS256" || typeof header.kid !== "string" || header.kid.length === 0) {
    throw new MirrorHttpError(401, "unauthorized");
  }

  const keys = await fetchGoogleJwks(nowMs);
  const publicKey = keys.get(header.kid);
  if (!publicKey) {
    throw new MirrorHttpError(401, "unauthorized");
  }

  const signature = decodeBase64UrlToBytes(sigB64);
  const signingInput = new TextEncoder().encode(`${headerB64}.${payloadB64}`);
  const signatureValid = await crypto.subtle.verify(
    "RSASSA-PKCS1-v1_5",
    publicKey,
    signature as Uint8Array<ArrayBuffer>,
    signingInput as Uint8Array<ArrayBuffer>,
  );
  if (!signatureValid) {
    throw new MirrorHttpError(401, "unauthorized");
  }

  let payload: Record<string, unknown>;
  try {
    payload = parseJsonObjectFromBytes(decodeBase64UrlToBytes(payloadB64));
  } catch {
    throw new MirrorHttpError(401, "unauthorized");
  }

  const nowSec = Math.floor(nowMs / 1000);
  if (
    typeof payload.exp !== "number" ||
    !Number.isFinite(payload.exp) ||
    payload.exp <= nowSec
  ) {
    throw new MirrorHttpError(401, "unauthorized");
  }

  if (
    typeof payload.iat !== "number" ||
    !Number.isFinite(payload.iat) ||
    payload.iat > nowSec + 60
  ) {
    throw new MirrorHttpError(401, "unauthorized");
  }

  if (
    payload.auth_time !== undefined &&
    (typeof payload.auth_time !== "number" ||
      !Number.isFinite(payload.auth_time) ||
      payload.auth_time > nowSec + 60)
  ) {
    throw new MirrorHttpError(401, "unauthorized");
  }

  if (payload.aud !== projectId) {
    throw new MirrorHttpError(401, "unauthorized");
  }

  if (payload.iss !== `${FIREBASE_ISSUER_PREFIX}${projectId}`) {
    throw new MirrorHttpError(401, "unauthorized");
  }

  if (
    typeof payload.sub !== "string" ||
    payload.sub.trim().length === 0 ||
    payload.sub.length > 128
  ) {
    throw new MirrorHttpError(401, "unauthorized");
  }

  return payload.sub;
}

async function sha256Hex(value: string): Promise<string> {
  const bytes = new TextEncoder().encode(value);
  const digest = await crypto.subtle.digest("SHA-256", bytes);
  return Array.from(new Uint8Array(digest))
    .map((byte) => byte.toString(16).padStart(2, "0"))
    .join("");
}

function isForbiddenKey(key: string): boolean {
  const tokens = key
    .replace(/([a-z0-9])([A-Z])/g, "$1 $2")
    .toLowerCase()
    .split(/[^a-z0-9]+/)
    .filter((token) => token.length > 0);

  for (const token of tokens) {
    if (FORBIDDEN_TOKENS.has(token)) {
      return true;
    }
  }

  return FORBIDDEN_COMPACT_KEYS.has(tokens.join(""));
}

function assertNoForbiddenFields(
  value: unknown,
  allowedTopLevelKeys: Set<string>,
  depth = 0,
): void {
  if (Array.isArray(value)) {
    for (const item of value) {
      assertNoForbiddenFields(item, allowedTopLevelKeys, depth + 1);
    }
    return;
  }

  if (!isRecord(value)) return;

  for (const [key, child] of Object.entries(value)) {
    const isAllowedTopLevel = depth === 0 && allowedTopLevelKeys.has(key);
    if (!isAllowedTopLevel && isForbiddenKey(key)) {
      throw new MirrorHttpError(400, "forbidden_field", `forbidden field: ${key}`);
    }
    assertNoForbiddenFields(child, allowedTopLevelKeys, depth + 1);
  }
}

function requireOpaqueKey(value: unknown, field: string): string {
  if (typeof value !== "string") {
    throw new MirrorHttpError(400, "invalid_field", field);
  }
  const trimmed = value.trim();
  if (!OPAQUE_SHA256_RE.test(trimmed) && !OPAQUE_UUID_RE.test(trimmed)) {
    throw new MirrorHttpError(400, "invalid_field", field);
  }
  return trimmed.toLowerCase();
}

function requireNonNegativeInt(value: unknown, field: string): number {
  if (typeof value !== "number" || !Number.isSafeInteger(value) || value < 0) {
    throw new MirrorHttpError(400, "invalid_field", field);
  }
  return value;
}

/**
 * Shared validation for both mirror routes. Rejects forbidden user-text/PII
 * fields explicitly, strips any unknown JSON fields by rebuilding an allowlisted
 * object, and validates all column types and limits.
 */
export function validateMirrorPayload(
  kind: MirrorKind,
  rawBody: unknown,
): ValidatedMirrorPayload {
  if (!isRecord(rawBody)) {
    throw new MirrorHttpError(400, "invalid_payload");
  }

  assertNoForbiddenFields(rawBody, ALLOWED_KEYS_BY_KIND[kind]);

  if (kind === "summary") {
    const session_key = requireOpaqueKey(rawBody.session_key, "session_key");
    const period_start = requireNonNegativeInt(rawBody.period_start, "period_start");
    const period_end = requireNonNegativeInt(rawBody.period_end, "period_end");
    if (period_end < period_start) {
      throw new MirrorHttpError(400, "invalid_field", "period_end");
    }

    const check_in_count = requireNonNegativeInt(rawBody.check_in_count, "check_in_count");
    const reframe_count = requireNonNegativeInt(rawBody.reframe_count, "reframe_count");
    const journal_count = requireNonNegativeInt(rawBody.journal_count, "journal_count");

    if (typeof rawBody.trend !== "string" || !ALLOWED_TRENDS.has(rawBody.trend as MirrorTrend)) {
      throw new MirrorHttpError(400, "invalid_field", "trend");
    }
    const trend = rawBody.trend as MirrorTrend;

    if (!isRiskLevel(rawBody.risk_level)) {
      throw new MirrorHttpError(400, "invalid_field", "risk_level");
    }

    return {
      kind: "summary",
      session_key,
      period_start,
      period_end,
      check_in_count,
      reframe_count,
      journal_count,
      trend,
      risk_level: rawBody.risk_level,
    };
  }

  if (typeof rawBody.envelope_version !== "string") {
    throw new MirrorHttpError(400, "invalid_field", "envelope_version");
  }
  if (!ALLOWED_ENVELOPE_VERSIONS.has(rawBody.envelope_version)) {
    throw new MirrorHttpError(400, "unsupported_envelope_version");
  }
  if (typeof rawBody.ciphertext !== "string") {
    throw new MirrorHttpError(400, "invalid_ciphertext");
  }
  if (typeof rawBody.includes_journal !== "boolean") {
    throw new MirrorHttpError(400, "invalid_field", "includes_journal");
  }

  const ciphertext = decodeCiphertextBase64(rawBody.ciphertext);
  return {
    kind: "backup",
    envelope_version: "v1",
    ciphertext,
    includes_journal: rawBody.includes_journal,
    byte_size: ciphertext.byteLength,
  };
}

async function readJsonBodyWithLimit(request: Request, maxBytes: number): Promise<unknown> {
  const declaredLength = request.headers.get("content-length");
  if (declaredLength !== null) {
    const parsedLength = Number(declaredLength);
    if (Number.isFinite(parsedLength) && parsedLength > maxBytes) {
      throw new MirrorHttpError(413, "payload_too_large");
    }
  }

  if (!request.body) {
    throw new MirrorHttpError(400, "invalid_json");
  }

  const reader = request.body.getReader();
  const chunks: Uint8Array[] = [];
  let totalBytes = 0;

  while (true) {
    const { done, value } = await reader.read();
    if (done) break;
    if (!value) continue;
    totalBytes += value.byteLength;
    if (totalBytes > maxBytes) {
      await reader.cancel().catch(() => {});
      throw new MirrorHttpError(413, "payload_too_large");
    }
    chunks.push(value);
  }

  const combined = new Uint8Array(totalBytes);
  let offset = 0;
  for (const chunk of chunks) {
    combined.set(chunk, offset);
    offset += chunk.byteLength;
  }

  try {
    const text = new TextDecoder("utf-8", { fatal: true }).decode(combined);
    return JSON.parse(text) as unknown;
  } catch {
    throw new MirrorHttpError(400, "invalid_json");
  }
}

const MIRROR_UPSERT_SQL: Record<MirrorKind, string> = {
  summary: `
    INSERT INTO summary_mirror (
      user_key,
      session_key,
      period_start,
      period_end,
      check_in_count,
      reframe_count,
      journal_count,
      trend,
      risk_level,
      written_at
    ) VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10)
    ON CONFLICT(user_key, session_key) DO UPDATE SET
      period_start = excluded.period_start,
      period_end = excluded.period_end,
      check_in_count = excluded.check_in_count,
      reframe_count = excluded.reframe_count,
      journal_count = excluded.journal_count,
      trend = excluded.trend,
      risk_level = excluded.risk_level,
      written_at = excluded.written_at
  `.trim(),
  backup: `
    INSERT INTO backup_mirror (
      user_key,
      envelope_version,
      ciphertext,
      includes_journal,
      byte_size,
      written_at
    ) VALUES (?1, ?2, ?3, ?4, ?5, ?6)
    ON CONFLICT(user_key) DO UPDATE SET
      envelope_version = excluded.envelope_version,
      ciphertext = excluded.ciphertext,
      includes_journal = excluded.includes_journal,
      byte_size = excluded.byte_size,
      written_at = excluded.written_at
  `.trim(),
};

/**
 * Single D1 write helper shared by both summary and backup mirror routes.
 */
export async function writeMirrorRecord(
  db: D1DatabaseBinding,
  record: MirrorWriteRecord,
  nowMs = Date.now(),
): Promise<number> {
  const writtenAt = Math.trunc(nowMs);
  const params: unknown[] =
    record.kind === "summary"
      ? [
          record.user_key,
          record.session_key,
          record.period_start,
          record.period_end,
          record.check_in_count,
          record.reframe_count,
          record.journal_count,
          record.trend,
          record.risk_level,
          writtenAt,
        ]
      : [
          record.user_key,
          record.envelope_version,
          record.ciphertext,
          record.includes_journal ? 1 : 0,
          record.byte_size,
          writtenAt,
        ];

  const result = await db
    .prepare(MIRROR_UPSERT_SQL[record.kind])
    .bind(...params)
    .run();

  if (!result.success) {
    throw new MirrorHttpError(503, "mirror_unavailable");
  }

  return writtenAt;
}

/**
 * Single HTTP access path for POST /v1/mirror/summary and PUT /v1/mirror/backup.
 */
export async function handleMirrorRequest(
  kind: MirrorKind,
  request: Request,
  env: MirrorEnv,
  nowMs = Date.now(),
): Promise<Response> {
  try {
    const authHeader = request.headers.get("authorization");
    const match = authHeader ? authHeader.trim().match(BEARER_RE) : null;
    const token = match?.[1];
    if (!token) {
      return jsonResponse({ error: "unauthorized" }, 401);
    }

    const projectId = env.FIREBASE_PROJECT_ID?.trim();
    if (!projectId) {
      return jsonResponse({ error: "mirror_auth_unconfigured" }, 503);
    }

    const uid = await verifyFirebaseIdToken(token, projectId, nowMs);
    const rawBody = await readJsonBodyWithLimit(request, MAX_BODY_BYTES_BY_KIND[kind]);
    const validated = validateMirrorPayload(kind, rawBody);

    if (!env.MIRROR) {
      return jsonResponse({ error: "mirror_unavailable" }, 503);
    }

    const user_key = await sha256Hex(uid);
    const writeRecord: MirrorWriteRecord = { ...validated, user_key };

    let written_at: number;
    try {
      written_at = await writeMirrorRecord(env.MIRROR, writeRecord, nowMs);
    } catch (err) {
      if (err instanceof MirrorHttpError) throw err;
      return jsonResponse({ error: "mirror_unavailable" }, 503);
    }

    if (validated.kind === "summary") {
      return jsonResponse({
        ok: true,
        kind: "summary",
        user_key,
        session_key: validated.session_key,
        written_at,
      });
    }

    return jsonResponse({
      ok: true,
      kind: "backup",
      user_key,
      envelope_version: validated.envelope_version,
      includes_journal: validated.includes_journal,
      byte_size: validated.byte_size,
      written_at,
    });
  } catch (err) {
    if (err instanceof MirrorHttpError) {
      return jsonResponse(
        err.detail && err.detail !== err.code
          ? { error: err.code, detail: err.detail }
          : { error: err.code },
        err.status,
      );
    }
    return jsonResponse({ error: "mirror_unavailable" }, 503);
  }
}
