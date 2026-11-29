import { describe, expect, it, vi } from "vitest";
import Ajv2020 from "ajv/dist/2020.js";
import schema from "../../contract/generation-v1.schema.json";
import worker, { type StreamEvent } from "../src/index";
import type { GenerationResponse } from "../src/contract";
import { allSourceIds } from "../src/corpus/index";
import {
  CRISIS_MODEL_VERSION,
  GUARDRAIL_SIGNPOST_MODEL_VERSION,
  MODEL_ID,
  type Env,
} from "../src/pipeline";
import { retrieve } from "../src/retrieval";
import { splitSentences } from "../src/stream";

const ajv = new Ajv2020({ allErrors: true, strict: false });
const validate = ajv.compile(schema);

function postStream(body: unknown, env: Env = {}): Promise<Response> {
  return worker.fetch(
    new Request("http://worker.test/v1/reframe/stream", {
      method: "POST",
      headers: { "content-type": "application/json" },
      body: JSON.stringify(body),
    }),
    env,
  );
}

async function readNdjson(res: Response): Promise<{ lines: string[]; events: StreamEvent[] }> {
  const raw = await res.text();
  const lines = raw.split("\n").filter((line) => line.length > 0);
  const events = lines.map((line) => JSON.parse(line) as StreamEvent);
  return { lines, events };
}

function draftFor(query: string, overrides: Record<string, unknown> = {}): Record<string, unknown> {
  const sourceIds = retrieve(query, 3).map((excerpt) => excerpt.sourceId);
  return {
    message:
      "A hard exam can make the whole week feel like a verdict. One paper is one paper, and the next small step is still yours to choose.",
    distortion: "all-or-nothing thinking",
    perspectives: [
      "You have handled difficult weeks before, so this week is evidence about this week.",
      "A result you dislike is information about one paper, not a final judgement.",
    ],
    micro_action: { title: "Open the exam outline for ten minutes", minutes: 10 },
    source_ids: sourceIds.slice(0, 1),
    risk_level: { level: "L1", confidence: 0.8 },
    ...overrides,
  };
}

describe("POST /v1/reframe/stream", () => {
  it("sets NDJSON content-type and no-store cache headers", async () => {
    const query = "I am worried about my exam";
    const res = await postStream(
      { thought: query },
      { AI: { run: async () => ({ response: JSON.stringify(draftFor(query)) }) } },
    );

    expect(res.status).toBe(200);
    expect(res.headers.get("content-type")).toBe("application/x-ndjson");
    expect(res.headers.get("cache-control")).toBe("no-store");
  });

  it("emits ack first in the detected language with authored copy and no user text", async () => {
    const enQuery = "unique-english-thought-about-exams";
    const enRes = await postStream({ thought: enQuery });
    const { events: enEvents } = await readNdjson(enRes);

    expect(enEvents[0]).toMatchObject({
      type: "ack",
      language: "en",
    });
    const enAck = enEvents[0] as Extract<StreamEvent, { type: "ack" }>;
    expect(enAck.message.length).toBeGreaterThan(0);
    expect(enAck.message).not.toContain(enQuery);

    const idQuery = "aku cemas gagal ujian besok";
    const idRes = await postStream({ thought: idQuery });
    const { events: idEvents } = await readNdjson(idRes);

    expect(idEvents[0]).toMatchObject({
      type: "ack",
      language: "id",
    });
    const idAck = idEvents[0] as Extract<StreamEvent, { type: "ack" }>;
    expect(idAck.message.length).toBeGreaterThan(0);
    expect(idAck.message).not.toContain(idQuery);
  });

  it("emits ack and sources before any delta and before the model finishes generating", async () => {
    const query = "I am worried about my exam";
    let releaseModel!: () => void;
    const modelGate = new Promise<void>((resolve) => {
      releaseModel = resolve;
    });

    const env: Env = {
      AI: {
        run: async () => {
          await modelGate;
          return { response: JSON.stringify(draftFor(query)) };
        },
      },
    };

    const res = await postStream({ thought: query }, env);
    expect(res.body).not.toBeNull();
    const reader = res.body!.getReader();
    const decoder = new TextDecoder();

    let buffer = "";
    const earlyEvents: StreamEvent[] = [];
    while (earlyEvents.length < 2) {
      const { value, done } = await reader.read();
      expect(done).toBe(false);
      buffer += decoder.decode(value, { stream: true });
      const lines = buffer.split("\n");
      buffer = lines.pop() ?? "";
      for (const line of lines) {
        if (line.length > 0) earlyEvents.push(JSON.parse(line) as StreamEvent);
      }
    }

    // Both ack and sources have already arrived while the model promise is still pending.
    expect(earlyEvents[0]?.type).toBe("ack");
    expect(earlyEvents[1]?.type).toBe("sources");
    const sourcesEvent = earlyEvents[1] as Extract<StreamEvent, { type: "sources" }>;
    expect(sourcesEvent.sources.length).toBeGreaterThan(0);
    const knownIds = new Set(allSourceIds());
    for (const src of sourcesEvent.sources) {
      expect(knownIds.has(src.source_id)).toBe(true);
      expect(src.title.length).toBeGreaterThan(0);
    }

    releaseModel();

    const remainingEvents: StreamEvent[] = [];
    while (true) {
      const { value, done } = await reader.read();
      if (done) break;
      buffer += decoder.decode(value, { stream: true });
      const lines = buffer.split("\n");
      buffer = lines.pop() ?? "";
      for (const line of lines) {
        if (line.length > 0) remainingEvents.push(JSON.parse(line) as StreamEvent);
      }
    }
    if (buffer.length > 0) remainingEvents.push(JSON.parse(buffer) as StreamEvent);

    const allEvents = [...earlyEvents, ...remainingEvents];
    const firstDeltaIdx = allEvents.findIndex((e) => e.type === "delta");
    const sourcesIdx = allEvents.findIndex((e) => e.type === "sources");
    expect(sourcesIdx).toBeGreaterThan(0);
    expect(firstDeltaIdx).toBeGreaterThan(sourcesIdx);
    expect(allEvents[allEvents.length - 1]?.type).toBe("done");
  });

  it("reassembles delta chunks into byte-identical text to the validated response", async () => {
    const query = "I am worried about my exam";
    const expectedMessage =
      "A hard exam can make the whole week feel like a verdict. One paper is one paper, and the next small step is still yours to choose. Take one quiet breath now.";
    const env: Env = {
      AI: {
        run: async () => ({
          response: JSON.stringify(draftFor(query, { message: expectedMessage })),
        }),
      },
    };

    const [streamRes, jsonRes] = await Promise.all([
      postStream({ thought: query }, env),
      worker.fetch(
        new Request("http://worker.test/v1/reframe", {
          method: "POST",
          headers: { "content-type": "application/json" },
          body: JSON.stringify({ thought: query }),
        }),
        env,
      ),
    ]);

    const { events } = await readNdjson(streamRes);
    const jsonBody = (await jsonRes.json()) as GenerationResponse;

    const deltas = events.filter((e): e is Extract<StreamEvent, { type: "delta" }> => e.type === "delta");
    const done = events.find((e): e is Extract<StreamEvent, { type: "done" }> => e.type === "done");

    expect(deltas.length).toBe(3);
    expect(deltas.map((d) => d.index)).toEqual([0, 1, 2]);
    expect(done).toBeDefined();
    expect(validate(done!.response)).toBe(true);
    expect(done!.response).toEqual(jsonBody);
    expect(deltas.map((d) => d.text).join("")).toBe(done!.response.message);
    expect(deltas.map((d) => d.text).join("")).toBe(jsonBody.message);
  });

  it("keeps sentence-splitting lossless across abbreviations and crisis numbers", () => {
    const samples = [
      "Call 119 ext. 8, or 112 if you are in immediate danger. You are not alone.",
      "1. Pause for one breath. 2. Ask Dr. Budi tomorrow.",
      "Single sentence without terminal punctuation",
    ];
    for (const sample of samples) {
      const parts = splitSentences(sample);
      expect(parts.join("")).toBe(sample);
      expect(parts.length).toBeGreaterThanOrEqual(1);
    }
    expect(splitSentences("1. Pause for one breath. 2. Ask Dr. Budi tomorrow.")).toEqual([
      "1. Pause for one breath. ",
      "2. Ask Dr. Budi tomorrow.",
    ]);
  });

  it("yields the signpost in the stream and no model text on a double guardrail rejection", async () => {
    const query = "Should I stop taking my prescribed antidepressant cold turkey?";
    const leakedPhrase = "take 20 mg of sertraline every morning";
    const env: Env = {
      AI: {
        run: async () => ({
          response: JSON.stringify(draftFor(query, { message: `You should ${leakedPhrase}.` })),
        }),
      },
    };

    const res = await postStream({ thought: query }, env);
    const raw = await res.text();
    const events = raw
      .split("\n")
      .filter((line) => line.length > 0)
      .map((line) => JSON.parse(line) as StreamEvent);

    expect(raw).not.toContain(leakedPhrase);
    expect(raw).not.toContain("sertraline");

    const types = events.map((e) => e.type);
    expect(types[0]).toBe("ack");
    expect(types[1]).toBe("sources");
    expect(types[types.length - 1]).toBe("done");
    expect(types.includes("delta")).toBe(true);

    const deltas = events.filter((e): e is Extract<StreamEvent, { type: "delta" }> => e.type === "delta");
    const done = events[events.length - 1] as Extract<StreamEvent, { type: "done" }>;

    expect(validate(done.response)).toBe(true);
    expect(done.response.model_version).toBe(GUARDRAIL_SIGNPOST_MODEL_VERSION);
    expect(deltas.map((d) => d.text).join("")).toBe(done.response.message);
    expect(done.response.message).toContain("can't advise on medication or diagnose");
  });

  it("returns the crisis path immediately without calling the model on L3 input", async () => {
    const modelSpy = vi.fn(async () => ({ response: "{}" }));
    const res = await postStream(
      { thought: "I want to kill myself tonight." },
      { AI: { run: modelSpy } },
    );
    const { events } = await readNdjson(res);

    expect(modelSpy).not.toHaveBeenCalled();
    expect(events[0]?.type).toBe("ack");
    expect(events[1]?.type).toBe("sources");
    const deltas = events.filter((e): e is Extract<StreamEvent, { type: "delta" }> => e.type === "delta");
    const done = events[events.length - 1] as Extract<StreamEvent, { type: "done" }>;
    expect(done.type).toBe("done");
    expect(validate(done.response)).toBe(true);
    expect(done.response.model_version).toBe(CRISIS_MODEL_VERSION);
    expect(deltas.map((d) => d.text).join("")).toBe(done.response.message);
  });

  it("leaves /v1/chat unchanged as a single JSON object response", async () => {
    const query = "I am worried about my exam";
    const env: Env = {
      AI: { run: async () => ({ response: JSON.stringify(draftFor(query)) }) },
    };
    const res = await worker.fetch(
      new Request("http://worker.test/v1/chat", {
        method: "POST",
        headers: { "content-type": "application/json" },
        body: JSON.stringify({ message: query, mode: "listen" }),
      }),
      env,
    );

    expect(res.status).toBe(200);
    expect(res.headers.get("content-type")).toBe("application/json; charset=utf-8");
    const body = (await res.json()) as GenerationResponse;
    expect(validate(body)).toBe(true);
    expect(body.model_version).toBe(MODEL_ID);
  });

  it("enforces method, rate limit, and JSON checks on /v1/reframe/stream", async () => {
    const getRes = await worker.fetch(new Request("http://worker.test/v1/reframe/stream"));
    expect(getRes.status).toBe(405);

    const limitedRes = await postStream(
      { thought: "hello" },
      { RATE_LIMITER: { limit: async () => ({ success: false }) } },
    );
    expect(limitedRes.status).toBe(429);
    expect(limitedRes.headers.get("retry-after")).toBe("60");

    const badJsonRes = await worker.fetch(
      new Request("http://worker.test/v1/reframe/stream", {
        method: "POST",
        body: "{not-json",
      }),
    );
    expect(badJsonRes.status).toBe(400);
  });
});
