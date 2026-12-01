// Embedding and Vectorize access for semantic retrieval.
//
// This module only knows how to turn text into vectors and how to ask the index
// for neighbours. It does not fall back: retrieval.ts owns that decision, and
// every error here is allowed to escape to it.

export const EMBED_MODEL = "@cf/baai/bge-m3";

// Cosine-similarity floor for a citation, measured rather than guessed.
//
// Corpus 1.0.0 (21 card sections, 19 November): a relevant query peaked between
// 0.47 and 0.54, an unrelated one stayed at or below 0.37, so 0.42 sat in the gap.
//
// Corpus 2.0.0 (160 sections, 1 December, index rebuilt and processed): ten
// relevant queries in English and Indonesian scored top-1 0.550 / 0.551 (min /
// p10) / 0.592 (median) / 0.749 (max), six unrelated queries 0.380 (median) /
// 0.427 (max). The old 0.42 would have admitted every unrelated query, so the
// floor moves to 0.50: 0.073 above the highest unrelated score and 0.050 below
// the lowest relevant one. Re-measure, do not inherit, when the corpus changes.
export const MIN_SCORE = 0.5;

/** The one call this module makes on the shared `AI` platform binding. */
export interface EmbeddingBinding {
  run(model: string, inputs: { text: string[] }): Promise<unknown>;
}

export interface VectorMatch {
  id: string;
  score: number;
}

/**
 * The part of the Vectorize binding retrieval uses. Kept narrow on purpose so a
 * test can fake the index without the real platform types or a network call.
 */
export interface VectorizeBinding {
  query(
    vector: number[],
    options: { topK: number },
  ): Promise<unknown>;
  upsert(vectors: Array<{ id: string; values: number[] }>): Promise<unknown>;
}

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === "object" && value !== null && !Array.isArray(value);
}

/**
 * One vector per input text. Workers AI returns the batch under `data`, shaped
 * by the model as an array of arrays; anything else is malformed and throws.
 */
export async function embed(ai: EmbeddingBinding, texts: string[]): Promise<number[][]> {
  const output = await ai.run(EMBED_MODEL, { text: texts });
  if (!isRecord(output) || !Array.isArray(output.data)) {
    throw new Error("embedding: missing data");
  }

  const vectors = output.data;
  if (vectors.length !== texts.length) {
    throw new Error("embedding: wrong vector count");
  }

  for (const vector of vectors) {
    if (!Array.isArray(vector) || !vector.every((value) => typeof value === "number")) {
      throw new Error("embedding: malformed vector");
    }
  }

  return vectors as number[][];
}
