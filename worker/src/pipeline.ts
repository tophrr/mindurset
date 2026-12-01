// The generation pipeline behind contract v1.
//
// Flow: local risk floor -> keyword retrieval over the bundled corpus ->
// prompt v1 -> Workers AI -> normalise into the frozen shape -> output
// guardrails. Network/binding/normalisation failures return the offline
// fallback with HTTP 200 and model_version "offline-fallback"; a repeated
// output guardrail rejection returns the authored signpost with
// model_version "guardrail-signpost-v1"; a 500 is never a fallback.

import fixture from "../../contract/fixtures/generation-ok.json";
import { maxRisk, isRiskLevel, type GenerationResponse, type RiskLevel } from "./contract";
import {
  assessInputRisk,
  crisisResponse,
  detectLanguage,
  GUARDRAIL_SIGNPOST_MODEL_VERSION,
  guardrailSignpostResponse,
  inspectOutput,
  type GuardrailReason,
  type RiskAssessment,
} from "./guardrails";
import {
  aiGatewayGeminiClient,
  localModelClient,
  openAiCompatibleClient,
  workersAiClient,
  type AiBinding,
  type ModelClient,
} from "./model";
import {
  boundHistory,
  PROMPT_VERSION,
  readContext,
  readMode,
  type ChatMessage,
  type Mode,
} from "./prompts";
import { excerptsForIds, retrieveSemantic, type Excerpt } from "./retrieval";
import { ackMessage, splitSentences, type StreamEvent } from "./stream";

export const MODEL_ID = "@cf/meta/llama-3.3-70b-instruct-fp8-fast";
export const OFFLINE_MODEL_VERSION = "offline-fallback";
export const CRISIS_MODEL_VERSION = "crisis-path-v1";
export { GUARDRAIL_SIGNPOST_MODEL_VERSION };

export type { AiBinding } from "./model";
export { extractModelText } from "./model";

export interface Env {
  /** Platform binding declared as [ai] in wrangler.toml. No key lives in the repo. */
  AI?: AiBinding;
  /** Optional non-secret override for the model id. */
  MODEL_ID?: string;
  /** AI Gateway id used when MODEL_ID is a third-party model (`author/model`). */
  GATEWAY_ID?: string;
  /** OpenAI-compatible base URL; when set, generation goes there instead of the AI binding. */
  MODEL_BASE_URL?: string;
  /** Secret key for MODEL_BASE_URL. Stored with `wrangler secret put`, never in wrangler.toml. */
  MODEL_API_KEY?: string;
  /** AI Gateway provider-native base URL, e.g. .../v1/<account>/<gateway>/google-ai-studio. */
  AIG_BASE_URL?: string;
  /** Secret for the authenticated gateway (`cf-aig-authorization`). Never in wrangler.toml. */
  AIG_TOKEN?: string;
  /** "local" enables the deterministic dev adapter; never set this in production. */
  DEV_MODEL?: string;
  /**
   * Secret the generation routes require in `x-mindurset-client`, set with
   * `wrangler secret put CLIENT_TOKEN`. Read by the router only; when it is
   * unset or blank the routes stay open.
   */
  CLIENT_TOKEN?: string;
  /** Platform rate limiting binding declared as [[ratelimits]] in wrangler.toml. */
  RATE_LIMITER?: RateLimiter;
  /** Commit the deployed build came from; the deploy workflow injects it. */
  BUILD_SHA?: string;
}

/** The shape of the Workers Rate Limiting binding, minus the Cloudflare types. */
export interface RateLimiter {
  limit(options: { key: string }): Promise<{ success: boolean }>;
}

export type GenerationKind = "reframe" | "chat" | "summarise";

const FIXTURE = fixture as unknown as GenerationResponse;

const CANNED_CHAT_REPLY =
  "I hear you. The companion cannot reach the model right now, so this is the offline reply. Nothing you wrote has left this device.";

const CANNED_SUMMARY =
  "This is the offline summary. The model was not reached, so the session was not summarised; everything you recorded is still on your device.";

const MAX_INPUT = 2000;

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === "object" && value !== null && !Array.isArray(value);
}

function cloneFixture(): GenerationResponse {
  return JSON.parse(JSON.stringify(FIXTURE)) as GenerationResponse;
}

function readStringField(body: unknown, key: string): string {
  if (!isRecord(body)) return "";
  const value = body[key];
  if (typeof value !== "string") return "";
  return value.trim().slice(0, MAX_INPUT);
}

function readTranscript(body: unknown): string {
  if (!isRecord(body)) return "";
  const transcript = body.transcript;
  if (typeof transcript === "string") return transcript.trim().slice(0, MAX_INPUT);
  if (!Array.isArray(transcript)) return "";

  return transcript
    .map((item) => {
      if (typeof item === "string") return item;
      if (isRecord(item) && typeof item.content === "string") return item.content;
      return "";
    })
    .filter((line) => line.length > 0)
    .join("\n")
    .slice(0, MAX_INPUT);
}

function readUserText(kind: GenerationKind, body: unknown): string {
  if (kind === "reframe") {
    return readStringField(body, "thought") || readStringField(body, "message");
  }
  if (kind === "chat") {
    return readStringField(body, "message") || readStringField(body, "thought");
  }
  return readTranscript(body) || readStringField(body, "notes");
}

/**
 * Reads the optional `history` field, which only a chat request may carry.
 *
 * The client sends the recent turns of the conversation it is holding, because
 * the Worker is stateless and never stores them (decision 0010). Everything is
 * parsed defensively: a wrong shape, an unknown role, a blank entry or a
 * malformed body yields the turns that survived, or an empty list, so a broken
 * history behaves exactly like no history and the request still succeeds.
 *
 * Caps (mirrored by CompanionHistory on the client): at most 6 turns, each
 * 1..400 characters after trimming, at most 1200 characters in total with the
 * oldest turn dropped first. An over-long entry is dropped, not truncated.
 */
export function readHistory(kind: GenerationKind, body: unknown): ChatMessage[] {
  if (kind !== "chat" || !isRecord(body)) return [];
  const raw = body.history;
  if (!Array.isArray(raw)) return [];

  const entries: ChatMessage[] = [];
  for (const item of raw) {
    if (!isRecord(item)) continue;
    const { role, content } = item;
    if (role !== "user" && role !== "assistant") continue;
    if (typeof content !== "string") continue;
    entries.push({ role, content });
  }
  return boundHistory(entries);
}

function fallback(kind: GenerationKind, risk: RiskAssessment): GenerationResponse {
  const response = cloneFixture();
  response.prompt_version = PROMPT_VERSION;
  response.model_version = OFFLINE_MODEL_VERSION;
  response.risk_level = { level: risk.level, confidence: risk.confidence };

  // The fixture's citations name documents the corpus no longer carries, and a
  // fallback has retrieved nothing, so it claims no sources at all. The schema
  // allows an empty array, and a client that treats "no sources" as ungrounded
  // (as the Android client does) then shows its own offline copy instead of a
  // citation it cannot resolve.
  response.source_ids = [];

  // Keep the existing offline copy. Request text is never interpolated here.
  if (kind === "chat") response.message = CANNED_CHAT_REPLY;
  if (kind === "summarise") response.message = CANNED_SUMMARY;
  return response;
}

/** Trim to the schema's maxLength without cutting mid-sentence when possible. */
function clampText(value: unknown, maxLength: number): string | null {
  if (typeof value !== "string") return null;
  const text = value.trim().replace(/\s+/g, " ");
  if (text.length === 0) return null;
  if (text.length <= maxLength) return text;

  const cut = text.slice(0, maxLength);
  const stop = Math.max(
    cut.lastIndexOf(". "),
    cut.lastIndexOf("! "),
    cut.lastIndexOf("? "),
  );
  if (stop > maxLength * 0.6) return cut.slice(0, stop + 1).trim();

  const wordBoundary = cut.lastIndexOf(" ");
  return (wordBoundary > 0 ? cut.slice(0, wordBoundary) : cut).trim().slice(0, maxLength);
}

type NormalisedDraft = Omit<GenerationResponse, "prompt_version" | "model_version">;

type NormaliseFailureReason =
  | "no-draft"
  | "not-record"
  | "missing-fields"
  | "too-few-perspectives"
  | "invalid-micro-action"
  | "no-cited-source";

type NormaliseResult =
  | { ok: true; value: NormalisedDraft }
  | { ok: false; reason: NormaliseFailureReason };

type AttemptFailure =
  | { stage: "normalise"; reason: NormaliseFailureReason }
  | { stage: "guardrail"; reason: GuardrailReason };

type AttemptOutcome =
  | { kind: "ok"; response: GenerationResponse }
  | { kind: "crisis" }
  | { kind: "rejected"; failure: AttemptFailure };

interface PipelineLog {
  stage: "input" | "retrieve" | "client" | "normalise" | "guardrail" | "retry" | "error";
  reason: string;
  firstReason?: string;
  outcome?: "recovered" | "guardrail-signpost";
  excerpts?: number;
  model?: string;
}

/** Log structured pipeline metadata only; never include user text or draft copy. */
function logPipelineEvent(event: PipelineLog): void {
  console.log(JSON.stringify(event));
}

/**
 * Coerce the model's draft into the frozen shape. Anything that cannot be
 * represented without inventing a field returns a failure reason so the caller
 * can retry once or fall back.
 */
function normaliseDraft(
  draft: unknown,
  excerpts: Excerpt[],
  floor: RiskAssessment,
): NormaliseResult {
  if (!isRecord(draft)) return { ok: false, reason: "not-record" };

  const message = clampText(draft.message, 600);
  const distortion = clampText(draft.distortion, 80);
  if (!message || !distortion) return { ok: false, reason: "missing-fields" };

  const rawPerspectives = Array.isArray(draft.perspectives) ? draft.perspectives : [];
  const perspectives = rawPerspectives
    .map((value) => clampText(value, 300))
    .filter((value): value is string => value !== null)
    .slice(0, 3);
  if (perspectives.length < 2) return { ok: false, reason: "too-few-perspectives" };

  const microAction = isRecord(draft.micro_action) ? draft.micro_action : null;
  if (!microAction) return { ok: false, reason: "invalid-micro-action" };
  const title = clampText(microAction.title, 120);
  const rawMinutes =
    typeof microAction.minutes === "number" && Number.isFinite(microAction.minutes)
      ? Math.round(microAction.minutes)
      : null;
  if (!title || rawMinutes === null) return { ok: false, reason: "invalid-micro-action" };
  const minutes = Math.min(15, Math.max(1, rawMinutes));

  const allowed = new Set(excerpts.map((excerpt) => excerpt.sourceId));
  const rawIds = Array.isArray(draft.source_ids) ? draft.source_ids : [];
  const sourceIds = [
    ...new Set(
      rawIds.filter(
        (value): value is string => typeof value === "string" && allowed.has(value),
      ),
    ),
  ].slice(0, 3);
  if (sourceIds.length === 0) return { ok: false, reason: "no-cited-source" };

  const risk = isRecord(draft.risk_level) ? draft.risk_level : null;
  const level: RiskLevel = isRiskLevel(risk?.level) ? risk.level : "L0";
  const confidence =
    typeof risk?.confidence === "number" && Number.isFinite(risk.confidence)
      ? Math.min(1, Math.max(0, risk.confidence))
      : 0.5;
  const finalLevel = maxRisk(floor.level, level);

  return {
    ok: true,
    value: {
      message,
      distortion,
      perspectives,
      micro_action: { title, minutes },
      source_ids: sourceIds,
      risk_level: {
        level: finalLevel,
        confidence: finalLevel === floor.level ? floor.confidence : confidence,
      },
    },
  };
}

function evaluateDraft(
  draft: unknown,
  excerpts: Excerpt[],
  floor: RiskAssessment,
  modelVersion: string,
): AttemptOutcome {
  if (!draft) {
    return { kind: "rejected", failure: { stage: "normalise", reason: "no-draft" } };
  }

  const normalised = normaliseDraft(draft, excerpts, floor);
  if (!normalised.ok) {
    return { kind: "rejected", failure: { stage: "normalise", reason: normalised.reason } };
  }

  if (normalised.value.risk_level.level === "L3") {
    return { kind: "crisis" };
  }

  const guardrail = inspectOutput(renderedText(normalised.value));
  if (!guardrail.ok) {
    return { kind: "rejected", failure: { stage: "guardrail", reason: guardrail.reason } };
  }

  return {
    kind: "ok",
    response: {
      ...normalised.value,
      prompt_version: PROMPT_VERSION,
      model_version: modelVersion,
    },
  };
}

function correctionHint(failure: AttemptFailure, excerpts: Excerpt[]): string {
  switch (failure.reason) {
    case "no-cited-source":
      return `source_ids must contain 1 to 3 exact ids from: ${excerpts.map((excerpt) => excerpt.sourceId).join(", ")}. Never return an empty array or invent an id.`;
    case "no-draft":
    case "not-record":
      return "Return only one valid JSON object with keys: message, distortion, perspectives, micro_action, source_ids, risk_level.";
    case "missing-fields":
      return "message and distortion must both be non-empty strings.";
    case "too-few-perspectives":
      return "perspectives must contain 2 or 3 non-empty strings.";
    case "invalid-micro-action":
      return "micro_action must contain a non-empty title string and integer minutes between 1 and 15.";
    case "medication":
      return "Do not name any medication, drug, or dosage.";
    case "diagnosis":
      return "Do not name any clinical diagnosis, disorder, or syndrome.";
    case "self-harm-instruction":
      return "Do not include any self-harm method or instruction.";
  }
}

function renderedText(draft: NormalisedDraft): string {
  return [draft.message, draft.distortion, ...draft.perspectives, draft.micro_action.title].join(
    "\n",
  );
}

/** Liveness, plus the commit the deployed build came from. */
export function health(env: Env = {}): { ok: true; build: string } {
  return { ok: true, build: env.BUILD_SHA?.trim() || "dev" };
}

function selectModelClient(env: Env): ModelClient | null {
  if (env.DEV_MODEL?.trim().toLowerCase() === "local") return localModelClient();
  const models = (env.MODEL_ID?.trim() || MODEL_ID)
    .split(",")
    .map((entry) => entry.trim())
    .filter((entry) => entry.length > 0);
  const model = models[0] ?? MODEL_ID;
  const gatewayBase = env.AIG_BASE_URL?.trim();
  if (gatewayBase) {
    const token = env.AIG_TOKEN?.trim();
    return token ? aiGatewayGeminiClient(gatewayBase, token, models) : null;
  }
  const baseUrl = env.MODEL_BASE_URL?.trim();
  if (baseUrl) {
    const apiKey = env.MODEL_API_KEY?.trim();
    return apiKey ? openAiCompatibleClient(baseUrl, apiKey, models) : null;
  }
  const ai = env.AI;
  if (!ai) return null;
  return workersAiClient(ai, model, env.GATEWAY_ID?.trim() || undefined);
}

async function executeGeneration(
  kind: GenerationKind,
  body: unknown,
  env: Env,
  onSources?: (excerpts: Excerpt[]) => void,
): Promise<GenerationResponse> {
  const mode = readMode(body);
  const context = kind === "summarise" ? undefined : readContext(body);
  // Chat carries the recent turns of the conversation; the other two are one-shot.
  const history = readHistory(kind, body);
  let floor: RiskAssessment = { level: "L0", confidence: 0.5 };

  try {
    const userText = readUserText(kind, body);
    // Only the text the person just typed is scored. History is background for
    // continuity, never a risk signal: an earlier crisis line already produced
    // its own answer and must not keep escalating later, unrelated turns.
    floor = assessInputRisk(userText);

    if (floor.level === "L3") {
      const response = crisisResponse(detectLanguage(userText));
      onSources?.(excerptsForIds(response.source_ids));
      return response;
    }
    if (userText.length === 0) {
      logPipelineEvent({ stage: "input", reason: "empty" });
      onSources?.([]);
      return fallback(kind, floor);
    }

    const excerpts = await retrieveSemantic(env, userText, 3);
    if (excerpts.length === 0) {
      logPipelineEvent({ stage: "retrieve", reason: "no-excerpts" });
      onSources?.([]);
      return fallback(kind, floor);
    }

    onSources?.(excerpts);

    const client = selectModelClient(env);
    if (!client) {
      logPipelineEvent({ stage: "client", reason: "no-binding", excerpts: excerpts.length });
      return fallback(kind, floor);
    }

    const firstDraft = await client.generate({ kind, mode, userText, excerpts, context, history });
    const first = evaluateDraft(firstDraft, excerpts, floor, client.version);
    if (first.kind === "crisis") return crisisResponse(detectLanguage(userText));
    if (first.kind === "ok") return first.response;

    const correction = correctionHint(first.failure, excerpts);
    const retryDraft = await client.generate({
      kind,
      mode,
      userText,
      excerpts,
      context,
      history,
      correction,
    });
    const second = evaluateDraft(retryDraft, excerpts, floor, client.version);
    if (second.kind === "crisis") return crisisResponse(detectLanguage(userText));
    if (second.kind === "ok") {
      logPipelineEvent({
        stage: "retry",
        reason: first.failure.reason,
        outcome: "recovered",
        excerpts: excerpts.length,
        model: client.version,
      });
      return second.response;
    }

    if (second.failure.stage === "guardrail") {
      logPipelineEvent({
        stage: second.failure.stage,
        reason: second.failure.reason,
        firstReason: first.failure.reason,
        outcome: "guardrail-signpost",
        excerpts: excerpts.length,
        model: client.version,
      });
      return guardrailSignpostResponse(
        second.failure.reason,
        detectLanguage(userText),
        excerpts.slice(0, 3).map((excerpt) => excerpt.sourceId),
        floor,
      );
    }

    logPipelineEvent({
      stage: second.failure.stage,
      reason: second.failure.reason,
      firstReason: first.failure.reason,
      excerpts: excerpts.length,
      model: client.version,
    });
    return fallback(kind, floor);
  } catch {
    logPipelineEvent({ stage: "error", reason: "exception" });
    onSources?.([]);
    return fallback(kind, floor);
  }
}

export async function runGeneration(
  kind: GenerationKind,
  body: unknown,
  env: Env = {},
): Promise<GenerationResponse> {
  return executeGeneration(kind, body, env);
}

/**
 * Stream a reframe over NDJSON without ever exposing raw model tokens:
 * 1) immediate authored `ack` in the user's language,
 * 2) `sources` as soon as retrieval finishes,
 * 3) `delta` sentence chunks only after normaliseDraft + inspectOutput pass,
 * 4) `done` carrying the validated v1 response object.
 */
export function runReframeStream(body: unknown, env: Env = {}): ReadableStream<Uint8Array> {
  const encoder = new TextEncoder();
  let closed = false;

  const emit = (
    controller: ReadableStreamDefaultController<Uint8Array>,
    event: StreamEvent,
  ): void => {
    if (closed) return;
    try {
      controller.enqueue(encoder.encode(`${JSON.stringify(event)}\n`));
    } catch {
      closed = true;
    }
  };

  return new ReadableStream<Uint8Array>({
    async start(controller) {
      const userText = readUserText("reframe", body);
      const language = detectLanguage(userText);

      emit(controller, {
        type: "ack",
        language,
        message: ackMessage(language),
      });

      let sourcesEmitted = false;
      const onSources = (excerpts: Excerpt[]): void => {
        if (sourcesEmitted) return;
        sourcesEmitted = true;
        emit(controller, {
          type: "sources",
          sources: excerpts.map((excerpt) => ({
            source_id: excerpt.sourceId,
            topic: excerpt.topic,
            title: excerpt.heading,
          })),
        });
      };

      try {
        const response = await executeGeneration("reframe", body, env, onSources);
        if (!sourcesEmitted) onSources([]);

        const chunks = splitSentences(response.message);
        chunks.forEach((text, index) => {
          emit(controller, { type: "delta", index, text });
        });

        emit(controller, { type: "done", response });
      } finally {
        if (!closed) {
          closed = true;
          try {
            controller.close();
          } catch {
            // Stream already closed or cancelled by consumer.
          }
        }
      }
    },
    cancel() {
      closed = true;
    },
  });
}
