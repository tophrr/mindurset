import { afterEach, describe, expect, it, vi } from "vitest";
import {
  GOOGLE_AI_STUDIO_OPENAI_URL,
  MODEL_COOLDOWN_MS,
  aiGatewayGeminiClient,
  attemptOrder,
  resetModelCooldowns,
  extractGeminiText,
  openAiCompatibleClient,
  workersAiClient,
  type AiBinding,
} from "../src/model";
import type { PromptInput } from "../src/prompts";

const input: PromptInput = {
  kind: "reframe",
  mode: "listen",
  userText: "I will fail no matter what.",
  excerpts: [
    {
      sourceId: "reframing#all-or-nothing",
      topic: "reframing",
      heading: "All-or-nothing thinking",
      text: "A thought can feel total without being true.",
      keywords: ["all-or-nothing", "thinking"],
    },
  ],
  context: "",
};

const draft = {
  message: "That thought reads as all-or-nothing, and the evidence is thinner than it feels.",
  distortion: "All-or-nothing thinking",
  perspectives: ["One hard week is not a verdict."],
  micro_action: { title: "Write down one piece of evidence", minutes: 2 },
  source_ids: ["reframing#all-or-nothing"],
};

function jsonResponse(body: unknown, status = 200): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { "content-type": "application/json" },
  });
}

function draftResponse(): Response {
  return jsonResponse({ choices: [{ message: { content: JSON.stringify(draft) } }] });
}

afterEach(() => {
  vi.unstubAllGlobals();
});

describe("openAiCompatibleClient", () => {
  it("posts the prompt to the OpenAI-compatible endpoint and parses the draft", async () => {
    const calls: { url: string; init: RequestInit }[] = [];
    vi.stubGlobal("fetch", async (url: string, init: RequestInit) => {
      calls.push({ url, init });
      return draftResponse();
    });

    const client = openAiCompatibleClient(GOOGLE_AI_STUDIO_OPENAI_URL, "k-123", [
      "gemini-3.5-flash-lite",
    ]);
    await expect(client.generate(input)).resolves.toEqual(draft);

    expect(calls).toHaveLength(1);
    const { url, init } = calls[0]!;
    expect(url).toBe(`${GOOGLE_AI_STUDIO_OPENAI_URL}/chat/completions`);
    expect(init.method).toBe("POST");
    expect(new Headers(init.headers).get("authorization")).toBe("Bearer k-123");
    const body = JSON.parse(String(init.body)) as {
      model: string;
      messages: unknown[];
      temperature: number;
      max_tokens: number;
    };
    expect(body.model).toBe("gemini-3.5-flash-lite");
    expect(body.temperature).toBe(0.3);
    expect(body.max_tokens).toBe(900);
    expect(body.messages.length).toBeGreaterThan(1);
    expect(client.version).toBe("gemini-3.5-flash-lite");
  });

  it("strips a trailing slash from the base url", async () => {
    const seen: string[] = [];
    vi.stubGlobal("fetch", async (url: string) => {
      seen.push(url);
      return draftResponse();
    });

    await openAiCompatibleClient("https://proxy.test/v1/", "k", ["m"]).generate(input);
    expect(seen[0]).toBe("https://proxy.test/v1/chat/completions");
  });

  it("falls through to the next model when the first one is busy", async () => {
    const models: string[] = [];
    vi.stubGlobal("fetch", async (_url: string, init: RequestInit) => {
      const model = (JSON.parse(String(init.body)) as { model: string }).model;
      models.push(model);
      if (model === "gemini-3.5-flash-lite") {
        return jsonResponse({ error: { code: 503, status: "UNAVAILABLE" } }, 503);
      }
      return draftResponse();
    });

    const client = openAiCompatibleClient(GOOGLE_AI_STUDIO_OPENAI_URL, "k", [
      "gemini-3.5-flash-lite",
      "gemini-3.5-flash",
    ]);
    await expect(client.generate(input)).resolves.toEqual(draft);
    expect(models).toEqual(["gemini-3.5-flash-lite", "gemini-3.5-flash-lite", "gemini-3.5-flash"]);
    expect(client.version).toBe("gemini-3.5-flash");
  });

  it("does not retry a hard failure and moves on to the next model", async () => {
    const models: string[] = [];
    vi.stubGlobal("fetch", async (_url: string, init: RequestInit) => {
      const model = (JSON.parse(String(init.body)) as { model: string }).model;
      models.push(model);
      return model === "gone" ? jsonResponse({ error: "model not found" }, 404) : draftResponse();
    });

    await openAiCompatibleClient(GOOGLE_AI_STUDIO_OPENAI_URL, "k", ["gone", "alive"]).generate(input);
    expect(models).toEqual(["gone", "alive"]);
  });

  it("returns null when every model stays busy, so the pipeline keeps its fallback", async () => {
    const calls: string[] = [];
    vi.stubGlobal("fetch", async (_url: string, init: RequestInit) => {
      calls.push((JSON.parse(String(init.body)) as { model: string }).model);
      return jsonResponse({ error: "busy" }, 503);
    });

    await expect(
      openAiCompatibleClient(GOOGLE_AI_STUDIO_OPENAI_URL, "k", ["a", "b"]).generate(input),
    ).resolves.toBeNull();
    expect(calls).toEqual(["a", "a", "b", "b"]);
  });

  it("returns null when the body is not JSON", async () => {
    vi.stubGlobal("fetch", async () => new Response("<html>gateway</html>", { status: 200 }));
    await expect(
      openAiCompatibleClient(GOOGLE_AI_STUDIO_OPENAI_URL, "k", ["m"]).generate(input),
    ).resolves.toBeNull();
  });
});

describe("workersAiClient", () => {
  it("passes the gateway option only when one is configured", async () => {
    const seen: unknown[][] = [];
    const ai: AiBinding = {
      async run(model, inputs, options) {
        seen.push([model, inputs, options]);
        return { response: JSON.stringify(draft) };
      },
    };

    await workersAiClient(ai, "m").generate(input);
    await workersAiClient(ai, "m", "mindurset").generate(input);

    expect(seen[0]?.[2]).toBeUndefined();
    expect(seen[1]?.[2]).toEqual({ gateway: { id: "mindurset" } });
  });
});

const AIG_BASE = "https://gateway.ai.cloudflare.com/v1/acct/mindurset/google-ai-studio";

function geminiResponse(text: string): Response {
  return jsonResponse({ candidates: [{ content: { parts: [{ text }] }, finishReason: "STOP" }] });
}

describe("aiGatewayGeminiClient", () => {
  it("calls the provider-native generateContent endpoint with the gateway token", async () => {
    const calls: { url: string; init: RequestInit }[] = [];
    vi.stubGlobal("fetch", async (url: string, init: RequestInit) => {
      calls.push({ url, init });
      return geminiResponse(JSON.stringify(draft));
    });

    const client = aiGatewayGeminiClient(AIG_BASE, "aig-token", ["gemini-3.5-flash-lite"]);
    await expect(client.generate(input)).resolves.toEqual(draft);

    const { url, init } = calls[0]!;
    expect(url).toBe(`${AIG_BASE}/v1beta/models/gemini-3.5-flash-lite:generateContent`);
    expect(new Headers(init.headers).get("cf-aig-authorization")).toBe("Bearer aig-token");
    const body = JSON.parse(String(init.body)) as {
      contents: { role: string; parts: { text: string }[] }[];
      systemInstruction: { parts: { text: string }[] };
      generationConfig: { temperature: number; maxOutputTokens: number };
    };
    expect(body.contents).toHaveLength(1);
    expect(body.contents[0]?.role).toBe("user");
    expect(body.systemInstruction.parts[0]?.text.length).toBeGreaterThan(0);
    expect(body.generationConfig).toEqual({ temperature: 0.3, maxOutputTokens: 900 });
    expect(client.version).toBe("gemini-3.5-flash-lite");
  });

  it("falls through to the next model when the gateway reports the provider is unavailable", async () => {
    const models: string[] = [];
    vi.stubGlobal("fetch", async (url: string) => {
      const model = url.match(/models\/([^:]+):/)?.[1] ?? "";
      models.push(model);
      return model === "busy" ? jsonResponse({ error: "unavailable" }, 503) : geminiResponse(JSON.stringify(draft));
    });

    const client = aiGatewayGeminiClient(AIG_BASE, "t", ["busy", "calm"]);
    await expect(client.generate(input)).resolves.toEqual(draft);
    expect(models).toEqual(["busy", "busy", "calm"]);
    expect(client.version).toBe("calm");
  });

  it("treats a blocked prompt as no draft", async () => {
    vi.stubGlobal("fetch", async () => jsonResponse({ promptFeedback: { blockReason: "SAFETY" } }));
    await expect(aiGatewayGeminiClient(AIG_BASE, "t", ["m"]).generate(input)).resolves.toBeNull();
  });

  it("reads text from candidates[].content.parts[]", () => {
    expect(
      extractGeminiText({ candidates: [{ content: { parts: [{ text: "{\"a\":" }, { text: "1}" }] } }] }),
    ).toBe('{"a":1}');
    expect(extractGeminiText({ candidates: [{ content: { parts: [] } }] })).toBeNull();
    expect(extractGeminiText({ promptFeedback: { blockReason: "OTHER" } })).toBeNull();
    expect(extractGeminiText(null)).toBeNull();
  });
});


describe("provider spike resilience", () => {
  afterEach(() => {
    resetModelCooldowns();
  });

  it("moves a model that answered 503 behind the others for the cooldown window", async () => {
    const calls: string[] = [];
    vi.stubGlobal("fetch", async (url: string, init: RequestInit) => {
      const model = (JSON.parse(String(init.body)) as { model: string }).model;
      calls.push(model);
      return model === "hot" ? jsonResponse({ error: "busy" }, 503) : draftResponse();
    });

    const client = openAiCompatibleClient(GOOGLE_AI_STUDIO_OPENAI_URL, "k", ["hot", "calm"]);
    await expect(client.generate(input)).resolves.toEqual(draft);
    // hot is retried once, then the list moves on.
    expect(calls).toEqual(["hot", "hot", "calm"]);

    calls.length = 0;
    await expect(client.generate(input)).resolves.toEqual(draft);
    // Next request: the model in a spike is not tried first any more.
    expect(calls).toEqual(["calm"]);
  });

  it("orders ready models first and keeps the author order inside each group", () => {
    const now = Date.now();
    resetModelCooldowns();
    const order = attemptOrder(["a", "b", "c"], now);
    expect(order).toEqual(["a", "b", "c"]);
    expect(MODEL_COOLDOWN_MS).toBeGreaterThan(0);
  });

  it("still falls back to nothing when every model is in a spike", async () => {
    vi.stubGlobal("fetch", async () => jsonResponse({ error: "busy" }, 503));
    await expect(
      openAiCompatibleClient(GOOGLE_AI_STUDIO_OPENAI_URL, "k", ["a", "b"]).generate(input),
    ).resolves.toBeNull();
  });
});
