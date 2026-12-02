// Model boundary.
//
// The pipeline talks to a ModelClient, not to Workers AI directly. That keeps
// the real binding and the deterministic local adapter interchangeable:
//  - workersAiClient: the production path, through the `AI` platform binding;
//  - localModelClient: a deterministic dev adapter behind DEV_MODEL=local,
//    so `wrangler dev --local` can exercise retrieval, prompts, normalisation
//    and guardrails without an account or a workers.dev subdomain.
//
// The local adapter is explicitly labelled "local-stub-v1". It is not a model
// answer and must never be enabled in production.

import { detectLanguage } from "./guardrails";
import { buildMessages, type ChatMessage, type PromptInput } from "./prompts";

export const LOCAL_MODEL_VERSION = "local-stub-v1";

export interface AiBinding {
  run(
    model: string,
    inputs: {
      messages: ChatMessage[];
      max_tokens?: number;
      temperature?: number;
    },
    options?: {
      gateway?: { id: string };
      returnRawResponse?: boolean;
    },
  ): Promise<unknown>;
}

export interface ModelClient {
  readonly version: string;
  /** A draft object the pipeline will normalise, or null when nothing usable came back. */
  generate(input: PromptInput): Promise<unknown | null>;
}

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === "object" && value !== null && !Array.isArray(value);
}

/** Pull the text out of the shapes Workers AI returns for text-generation models. */
export function extractModelText(output: unknown): string | null {
  if (typeof output === "string") return output;
  if (!isRecord(output)) return null;
  if (typeof output.response === "string") return output.response;

  if (isRecord(output.result) && typeof output.result.response === "string") {
    return output.result.response;
  }

  if (Array.isArray(output.choices)) {
    const first = output.choices[0];
    if (isRecord(first)) {
      if (isRecord(first.message) && typeof first.message.content === "string") {
        return first.message.content;
      }
      if (typeof first.text === "string") return first.text;
    }
  }

  return null;
}

function parseJsonObject(text: string): Record<string, unknown> | null {
  const fenced = text.match(/```(?:json)?\s*([\s\S]*?)```/i);
  const candidate = fenced?.[1] ?? text;
  const start = candidate.indexOf("{");
  const end = candidate.lastIndexOf("}");
  if (start === -1 || end <= start) return null;

  try {
    const parsed: unknown = JSON.parse(candidate.slice(start, end + 1));
    return isRecord(parsed) ? parsed : null;
  } catch {
    return null;
  }
}

export function workersAiClient(ai: AiBinding, model: string, gatewayId?: string): ModelClient {
  const options = gatewayId ? { gateway: { id: gatewayId } } : undefined;
  return {
    version: model,
    async generate(input) {
      const output = await ai.run(
        model,
        {
          messages: buildMessages(input),
          max_tokens: 900,
          temperature: 0.3,
        },
        options,
      );
      const text = extractModelText(output);
      return text ? parseJsonObject(text) : null;
    },
  };
}

export const GOOGLE_AI_STUDIO_OPENAI_URL = "https://generativelanguage.googleapis.com/v1beta/openai";

/**
 * Any endpoint that speaks the OpenAI chat-completions schema: Google AI Studio,
 * a self-hosted proxy, or another gateway. The key never leaves the Worker; a
 * non-2xx answer returns null so the pipeline keeps its offline fallback instead
 * of surfacing a provider error to the client.
 */
export function openAiCompatibleClient(
  baseUrl: string,
  apiKey: string,
  models: string[],
): ModelClient {
  const endpoint = `${baseUrl.replace(/\/+$/, "")}/chat/completions`;
  let served = models[0] ?? "";
  return {
    get version(): string {
      return served;
    },
    async generate(input) {
      for (const model of attemptOrder(models)) {
        for (let attempt = 0; attempt < 2; attempt += 1) {
          const result = await requestDraft(endpoint, apiKey, model, input);
          if (result.kind === "draft") {
            served = model;
            return result.draft;
          }
          if (result.kind === "transient") {
            markCooling(model, Date.now());
            continue;
          }
          break;
        }
      }
      return null;
    },
  };
}

type Attempt = { kind: "draft"; draft: Record<string, unknown> } | { kind: "transient" } | { kind: "failed" };

/**
 * How long a model that answered 429/5xx is moved to the back of the queue.
 *
 * A provider spike lasts seconds to minutes, so hammering the same model on every
 * request only adds latency to each one. Requesting the ids after it is enough:
 * no timer, no config, and the original order returns as soon as the cooldown
 * expires. Reset between tests with [resetModelCooldowns].
 */
export const MODEL_COOLDOWN_MS = 60_000;
const cooldownUntil = new Map<string, number>();

export function resetModelCooldowns(): void {
  cooldownUntil.clear();
}

function isCooling(model: string, now: number): boolean {
  const until = cooldownUntil.get(model);
  if (until === undefined) return false;
  if (until <= now) {
    cooldownUntil.delete(model);
    return false;
  }
  return true;
}

function markCooling(model: string, now: number): void {
  cooldownUntil.set(model, now + MODEL_COOLDOWN_MS);
}

/** Models in a spike go last; the author's order holds inside each group. */
export function attemptOrder(models: readonly string[], now = Date.now()): string[] {
  const cool = models.filter((model) => isCooling(model, now));
  const ready = models.filter((model) => !cool.includes(model));
  return [...ready, ...cool];
}

/** A 429 or 5xx is a provider spike worth one immediate retry; anything else is final. */
async function requestDraft(
  endpoint: string,
  apiKey: string,
  model: string,
  input: PromptInput,
): Promise<Attempt> {
  const response = await fetch(endpoint, {
    method: "POST",
    headers: {
      "content-type": "application/json",
      authorization: `Bearer ${apiKey}`,
    },
    body: JSON.stringify({
      model,
      messages: buildMessages(input),
      max_tokens: 900,
      temperature: 0.3,
    }),
  });
  if (response.status === 429 || response.status >= 500) return { kind: "transient" };
  if (!response.ok) return { kind: "failed" };
  const payload: unknown = await response.json().catch(() => null);
  const text = extractModelText(payload);
  const draft = text ? parseJsonObject(text) : null;
  return draft ? { kind: "draft", draft } : { kind: "failed" };
}

export const AI_GATEWAY_GEMINI_VERSION = "v1beta";

/**
 * Google AI Studio through the AI Gateway provider-native endpoint, which is the
 * only gateway path that consults a BYOK key stored under provider
 * `google-ai-studio`: `google/*` on the binding resolves to Vertex AI instead.
 * The gateway must be authenticated, so `AIG_TOKEN` travels as
 * `cf-aig-authorization`; the provider key never enters this Worker.
 */
export function aiGatewayGeminiClient(
  baseUrl: string,
  token: string,
  models: string[],
): ModelClient {
  const root = `${baseUrl.replace(/\/+$/, "")}/${AI_GATEWAY_GEMINI_VERSION}`;
  let served = models[0] ?? "";
  return {
    get version(): string {
      return served;
    },
    async generate(input) {
      for (const model of attemptOrder(models)) {
        for (let attempt = 0; attempt < 2; attempt += 1) {
          const result = await requestGeminiDraft(root, token, model, input);
          if (result.kind === "draft") {
            served = model;
            return result.draft;
          }
          if (result.kind === "transient") {
            markCooling(model, Date.now());
            continue;
          }
          break;
        }
      }
      return null;
    },
  };
}

/** Gemini answers with candidates[].content.parts[].text, not choices[]. */
export function extractGeminiText(output: unknown): string | null {
  if (!isRecord(output)) return null;
  const feedback = output.promptFeedback;
  if (isRecord(feedback) && typeof feedback.blockReason === "string") return null;
  if (!Array.isArray(output.candidates)) return null;
  const candidate = output.candidates[0];
  if (!isRecord(candidate) || !isRecord(candidate.content)) return null;
  const parts = candidate.content.parts;
  if (!Array.isArray(parts)) return null;
  const text = parts
    .map((part) => (isRecord(part) && typeof part.text === "string" ? part.text : ""))
    .join("")
    .trim();
  return text.length > 0 ? text : null;
}

async function requestGeminiDraft(
  root: string,
  token: string,
  model: string,
  input: PromptInput,
): Promise<Attempt> {
  const messages = buildMessages(input);
  const system = messages
    .filter((message) => message.role === "system")
    .map((message) => message.content)
    .join("\n\n");
  const contents = messages
    .filter((message) => message.role !== "system")
    .map((message) => ({
      // Gemini names the assistant role `model`; sending an earlier reply as a
      // `user` part would tell the model the person said it.
      role: message.role === "assistant" ? "model" : "user",
      parts: [{ text: message.content }],
    }));

  const response = await fetch(`${root}/models/${model}:generateContent`, {
    method: "POST",
    headers: {
      "content-type": "application/json",
      "cf-aig-authorization": `Bearer ${token}`,
    },
    body: JSON.stringify({
      contents,
      ...(system.length > 0 ? { systemInstruction: { parts: [{ text: system }] } } : {}),
      generationConfig: { temperature: 0.3, maxOutputTokens: 900 },
    }),
  });
  if (response.status === 429 || response.status >= 500) return { kind: "transient" };
  if (!response.ok) return { kind: "failed" };
  const payload: unknown = await response.json().catch(() => null);
  const text = extractGeminiText(payload);
  const draft = text ? parseJsonObject(text) : null;
  return draft ? { kind: "draft", draft } : { kind: "failed" };
}

function buildLocalDraft(input: PromptInput): Record<string, unknown> | null {
  const primary = input.excerpts[0]?.sourceId;
  if (!primary) return null;
  const secondary = input.excerpts[1]?.sourceId;
  const sourceIds = secondary ? [primary, secondary] : [primary];
  const english = detectLanguage(input.userText) === "en";

  const message = (() => {
    if (input.kind === "summarise") {
      return english
        ? "This session moved through a check-in and a reframe. What stands out is how much room the hard moment took, and that the next step stayed small enough to start."
        : "Sesi ini bergerak dari check-in ke reframe. Yang terlihat adalah seberapa besar ruang yang diambil momen berat itu, dan bahwa langkah berikutnya tetap cukup kecil untuk dimulai.";
    }
    if (input.mode === "solve") {
      return english
        ? "It sounds like this is taking up a lot of room right now. Pick one small step you can finish in the next few minutes; that is enough to start."
        : "Kedengarannya ini sedang memenuhi banyak ruang sekarang. Pilih satu langkah kecil yang bisa selesai dalam beberapa menit; itu sudah cukup untuk mulai.";
    }
    if (input.mode === "distract") {
      return english
        ? "Let us step away from the spiral for a minute. Name five things you can see around you, slowly, out loud if you can."
        : "Ayo menjauh dari pusaran itu sebentar. Sebutkan lima benda yang bisa kamu lihat di sekitarmu, pelan-pelan, dengan suara keras kalau bisa.";
    }
    return english
      ? "It sounds like this is taking up a lot of room right now. I am here with you; what feels heaviest as you say it out loud?"
      : "Kedengarannya ini sedang memenuhi banyak ruang sekarang. Aku di sini; bagian mana yang paling berat kalau kamu ucapkan pelan-pelan?";
  })();

  return {
    message,
    distortion: english ? "narrowed attention" : "perhatian menyempit",
    perspectives: english
      ? [
          "A hard moment is information about the moment, not a verdict about you.",
          "The next small step can be chosen without solving the whole week.",
        ]
      : [
          "Momen yang berat adalah informasi tentang momen itu, bukan vonis tentang dirimu.",
          "Langkah kecil berikutnya bisa dipilih tanpa harus menyelesaikan seluruh minggu.",
        ],
    micro_action: {
      title: english ? "Write down one small next step" : "Tulis satu langkah kecil berikutnya",
      minutes: 5,
    },
    source_ids: sourceIds,
    risk_level: { level: "L0", confidence: 0.6 },
  };
}

export function localModelClient(): ModelClient {
  return {
    version: LOCAL_MODEL_VERSION,
    async generate(input) {
      return buildLocalDraft(input);
    },
  };
}
