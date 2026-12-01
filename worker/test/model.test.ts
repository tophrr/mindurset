import { afterEach, describe, expect, it, vi } from "vitest";
import {
  GOOGLE_AI_STUDIO_OPENAI_URL,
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

afterEach(() => {
  vi.unstubAllGlobals();
});

describe("openAiCompatibleClient", () => {
  it("posts the prompt to the OpenAI-compatible endpoint and parses the draft", async () => {
    const calls: { url: string; init: RequestInit }[] = [];
    vi.stubGlobal("fetch", async (url: string, init: RequestInit) => {
      calls.push({ url, init });
      return jsonResponse({ choices: [{ message: { content: JSON.stringify(draft) } }] });
    });

    const client = openAiCompatibleClient(GOOGLE_AI_STUDIO_OPENAI_URL, "k-123", "gemini-3.1-flash-lite");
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
    expect(body.model).toBe("gemini-3.1-flash-lite");
    expect(body.temperature).toBe(0.3);
    expect(body.max_tokens).toBe(900);
    expect(body.messages.length).toBeGreaterThan(1);
  });

  it("strips a trailing slash from the base url", async () => {
    const seen: string[] = [];
    vi.stubGlobal("fetch", async (url: string) => {
      seen.push(url);
      return jsonResponse({ choices: [{ message: { content: JSON.stringify(draft) } }] });
    });

    const client = openAiCompatibleClient("https://proxy.test/v1/", "k", "m");
    await client.generate(input);
    expect(seen[0]).toBe("https://proxy.test/v1/chat/completions");
  });

  it("returns null on a non-2xx answer so the pipeline keeps its fallback", async () => {
    vi.stubGlobal("fetch", async () => jsonResponse({ error: { message: "no" } }, 429));
    const client = openAiCompatibleClient(GOOGLE_AI_STUDIO_OPENAI_URL, "k", "m");
    await expect(client.generate(input)).resolves.toBeNull();
  });

  it("returns null when the body is not JSON", async () => {
    vi.stubGlobal("fetch", async () => new Response("<html>gateway</html>", { status: 200 }));
    const client = openAiCompatibleClient(GOOGLE_AI_STUDIO_OPENAI_URL, "k", "m");
    await expect(client.generate(input)).resolves.toBeNull();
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
