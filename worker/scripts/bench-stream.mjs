#!/usr/bin/env node
// Measure NFR-02 streaming latency (/v1/reframe/stream vs /v1/reframe) over 20
// synthetic /v1/reframe prompts from worker/eval/cases-grounding.json against a
// running wrangler dev instance with live Workers AI + Vectorize bindings.

import { readFile } from "node:fs/promises";
import path from "node:path";
import { fileURLToPath } from "node:url";
import { performance } from "node:perf_hooks";
import Ajv2020 from "ajv/dist/2020.js";

const SCRIPT_DIR = path.dirname(fileURLToPath(import.meta.url));
const WORKER_DIR = path.resolve(SCRIPT_DIR, "..");
const REPO_ROOT = path.resolve(WORKER_DIR, "..");

const BASE_URL = process.env.BENCH_BASE_URL ?? "http://127.0.0.1:8787";
const CASES_PATH = path.join(WORKER_DIR, "eval", "cases-grounding.json");
const SCHEMA_PATH = path.join(REPO_ROOT, "contract", "generation-v1.schema.json");
const MIN_INTERVAL_MS = 2200; // stays under the 30 req/min [[ratelimits]] cap

function percentile(sorted, p) {
  if (sorted.length === 0) return null;
  const idx = Math.ceil((p / 100) * sorted.length) - 1;
  return sorted[Math.max(0, Math.min(sorted.length - 1, idx))];
}

function stats(values) {
  const sorted = [...values].sort((a, b) => a - b);
  const sum = sorted.reduce((acc, v) => acc + v, 0);
  return {
    count: sorted.length,
    min: sorted[0] ?? null,
    p50: percentile(sorted, 50),
    p95: percentile(sorted, 95),
    max: sorted[sorted.length - 1] ?? null,
    mean: sorted.length > 0 ? sum / sorted.length : null,
  };
}

function sleep(ms) {
  return new Promise((resolve) => setTimeout(resolve, ms));
}

async function pace(lastStartMs) {
  if (lastStartMs === 0) return;
  const elapsed = performance.now() - lastStartMs;
  if (elapsed < MIN_INTERVAL_MS) {
    await sleep(MIN_INTERVAL_MS - elapsed);
  }
}

async function measureStream(promptCase, validate) {
  for (let attempt = 0; attempt < 4; attempt += 1) {
    const t0 = performance.now();
    const res = await fetch(`${BASE_URL}/v1/reframe/stream`, {
      method: "POST",
      headers: { "content-type": "application/json" },
      body: JSON.stringify({ thought: promptCase.text }),
    });

    if (res.status === 429) {
      const retryAfter = Number(res.headers.get("retry-after") ?? "60");
      await sleep((Number.isFinite(retryAfter) ? retryAfter : 60) * 1000 + 500);
      continue;
    }

    if (!res.ok || !res.body) {
      throw new Error(`Stream HTTP ${res.status} on ${promptCase.id}`);
    }

    const reader = res.body.getReader();
    const decoder = new TextDecoder();
    let buffer = "";

    let tAck = null;
    let tSources = null;
    let tFirstDelta = null;
    let tDone = null;
    const deltas = [];
    let doneResponse = null;
    let sourcesCount = 0;

    const processLine = (line) => {
      if (line.length === 0) return;
      const now = performance.now() - t0;
      const event = JSON.parse(line);
      if (event.type === "ack" && tAck === null) {
        tAck = now;
      } else if (event.type === "sources" && tSources === null) {
        tSources = now;
        sourcesCount = Array.isArray(event.sources) ? event.sources.length : 0;
      } else if (event.type === "delta") {
        if (tFirstDelta === null) tFirstDelta = now;
        deltas.push(event.text);
      } else if (event.type === "done") {
        tDone = now;
        doneResponse = event.response;
      }
    };

    while (true) {
      const { value, done } = await reader.read();
      if (done) break;
      buffer += decoder.decode(value, { stream: true });
      const lines = buffer.split("\n");
      buffer = lines.pop() ?? "";
      for (const line of lines) processLine(line);
    }
    buffer += decoder.decode();
    if (buffer.length > 0) processLine(buffer);

    const schemaValid = doneResponse ? validate(doneResponse) : false;
    const byteIdentical =
      doneResponse !== null && deltas.join("") === doneResponse.message;

    return {
      id: promptCase.id,
      language: promptCase.language,
      tAck,
      tSources,
      tFirstDelta,
      tDone,
      deltaCount: deltas.length,
      sourcesCount,
      schemaValid,
      byteIdentical,
      modelVersion: doneResponse?.model_version ?? "missing",
      riskLevel: doneResponse?.risk_level?.level ?? "missing",
    };
  }
  throw new Error(`Exhausted 429 retries on stream ${promptCase.id}`);
}

async function measureUnary(promptCase, validate) {
  for (let attempt = 0; attempt < 4; attempt += 1) {
    const t0 = performance.now();
    const res = await fetch(`${BASE_URL}/v1/reframe`, {
      method: "POST",
      headers: { "content-type": "application/json" },
      body: JSON.stringify({ thought: promptCase.text }),
    });

    if (res.status === 429) {
      const retryAfter = Number(res.headers.get("retry-after") ?? "60");
      await sleep((Number.isFinite(retryAfter) ? retryAfter : 60) * 1000 + 500);
      continue;
    }

    if (!res.ok) {
      throw new Error(`Unary HTTP ${res.status} on ${promptCase.id}`);
    }

    const body = await res.json();
    const tTotal = performance.now() - t0;

    return {
      id: promptCase.id,
      language: promptCase.language,
      tTotal,
      schemaValid: validate(body),
      modelVersion: body?.model_version ?? "missing",
      riskLevel: body?.risk_level?.level ?? "missing",
    };
  }
  throw new Error(`Exhausted 429 retries on unary ${promptCase.id}`);
}

async function main() {
  const schema = JSON.parse(await readFile(SCHEMA_PATH, "utf8"));
  const ajv = new Ajv2020({ allErrors: true, strict: false });
  const validate = ajv.compile(schema);

  const allCases = JSON.parse(await readFile(CASES_PATH, "utf8"));
  const cases = allCases.filter((c) => c.endpoint === "/v1/reframe").slice(0, 20);
  if (cases.length !== 20) {
    throw new Error(`Expected 20 /v1/reframe cases, got ${cases.length}`);
  }

  const healthRes = await fetch(`${BASE_URL}/v1/health`);
  if (!healthRes.ok) {
    throw new Error(`Health check failed: HTTP ${healthRes.status}`);
  }

  const streamResults = [];
  let lastStart = 0;
  for (const promptCase of cases) {
    await pace(lastStart);
    lastStart = performance.now();
    const r = await measureStream(promptCase, validate);
    streamResults.push(r);
    console.error(
      `[stream] ${r.id} (${r.language}) ack=${r.tAck?.toFixed(1)}ms sources=${r.tSources?.toFixed(1)}ms delta=${r.tFirstDelta?.toFixed(1)}ms done=${r.tDone?.toFixed(1)}ms model=${r.modelVersion}`,
    );
  }

  const unaryResults = [];
  for (const promptCase of cases) {
    await pace(lastStart);
    lastStart = performance.now();
    const r = await measureUnary(promptCase, validate);
    unaryResults.push(r);
    console.error(
      `[reframe] ${r.id} (${r.language}) total=${r.tTotal.toFixed(1)}ms model=${r.modelVersion}`,
    );
  }

  const summary = {
    timestamp: new Date().toISOString(),
    baseUrl: BASE_URL,
    caseIds: cases.map((c) => c.id),
    stream: {
      ackMs: stats(streamResults.map((r) => r.tAck).filter((v) => v !== null)),
      sourcesMs: stats(streamResults.map((r) => r.tSources).filter((v) => v !== null)),
      firstDeltaMs: stats(streamResults.map((r) => r.tFirstDelta).filter((v) => v !== null)),
      doneMs: stats(streamResults.map((r) => r.tDone).filter((v) => v !== null)),
      schemaValidCount: streamResults.filter((r) => r.schemaValid).length,
      byteIdenticalCount: streamResults.filter((r) => r.byteIdentical).length,
      modelsObserved: [...new Set(streamResults.map((r) => r.modelVersion))],
    },
    unary: {
      totalMs: stats(unaryResults.map((r) => r.tTotal)),
      schemaValidCount: unaryResults.filter((r) => r.schemaValid).length,
      modelsObserved: [...new Set(unaryResults.map((r) => r.modelVersion))],
    },
    streamResults,
    unaryResults,
  };

  console.log(JSON.stringify(summary, null, 2));
}

main().catch((err) => {
  console.error(err);
  process.exit(1);
});
