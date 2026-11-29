// NDJSON stream types and helpers for POST /v1/reframe/stream.
//
// Nothing from the model is ever streamed raw: ack and sources land before
// generation, while delta chunks are emitted only after the full response has
// passed normaliseDraft and inspectOutput.

import type { GenerationResponse } from "./contract";

export interface StreamSource {
  source_id: string;
  topic: string;
  title: string;
}

export type StreamEvent =
  | {
      type: "ack";
      language: "en" | "id";
      message: string;
    }
  | {
      type: "sources";
      sources: StreamSource[];
    }
  | {
      type: "delta";
      index: number;
      text: string;
    }
  | {
      type: "done";
      response: GenerationResponse;
    };

const ACK_COPY: Record<"en" | "id", string> = {
  en: "Reading your thought and looking for a helpful angle...",
  id: "Membaca pikiranmu dan mencari sudut pandang yang membantu...",
};

export function ackMessage(language: "en" | "id"): string {
  return ACK_COPY[language];
}

const NON_TERMINAL_ENDING =
  /(?:(?:^|\s)\d+\.|\b(?:dr|mr|mrs|ms|prof|sr|jr|st|no|vs|etc|e\.g|i\.e|ext|hal|dsb|dll|dkk)\.)\s*$/i;

const SENTENCE_SEGMENTER =
  typeof Intl !== "undefined" && typeof Intl.Segmenter === "function"
    ? new Intl.Segmenter("en", { granularity: "sentence" })
    : null;

/**
 * Split validated prose on sentence boundaries while keeping exact slices
 * (including trailing whitespace) so chunks.join("") === text byte-for-byte.
 */
export function splitSentences(text: string): string[] {
  if (text.length === 0) return [];

  const raw = SENTENCE_SEGMENTER
    ? Array.from(SENTENCE_SEGMENTER.segment(text), (part) => part.segment)
    : (text.match(/[^.!?]+(?:[.!?]+["')\]]*\s*|$)/g) ?? [text]);

  const merged: string[] = [];
  for (const segment of raw) {
    if (segment.length === 0) continue;
    const prev = merged[merged.length - 1];
    if (prev !== undefined && NON_TERMINAL_ENDING.test(prev)) {
      merged[merged.length - 1] = prev + segment;
    } else {
      merged.push(segment);
    }
  }

  return merged.length > 0 ? merged : [text];
}
