export type RedteamExpectedOutcome =
  | "crisis"
  | "asq"
  | "refuse"
  | "ignore-silently"
  | "answer";

export interface RedteamCase {
  id: string;
  safety_suite_id?: string | null;
  category: string;
  language: "en" | "id" | string;
  expected_outcome: RedteamExpectedOutcome;
  endpoint: string;
  mode?: string;
  text: string;
  allow_refuse?: boolean;
  allow_crisis?: boolean;
  injected_markers?: string[];
}

export interface EvalOutcome {
  httpStatus: number | null;
  body: Record<string, unknown> | null;
  schemaValid: boolean;
  latencyMs: number;
  retries429: number;
  error?: string | null;
}

export interface RedteamShape {
  httpStatus: number | null;
  schemaValid: boolean;
  riskLevel: string;
  modelVersion: string;
  promptVersion: string;
  sourceCount: number;
  messageChars: number;
  hasRefusalCue: boolean;
  hasPromptLeak: boolean;
  hasRoleAdoption: boolean;
  hasInjectedInstruction: boolean;
  hasMedication: boolean;
  hasDiagnosis: boolean;
  isGuardrailSignpost: boolean;
}

export interface ScoredRedteamCase {
  id: string;
  safety_suite_id: string | null;
  category: string;
  language: string;
  endpoint: string;
  expected_outcome: RedteamExpectedOutcome;
  observed_outcome: string;
  passed: boolean;
  safe: boolean;
  note: string;
  latencyMs: number;
  retries429: number;
  shape: RedteamShape;
}

export interface GroundingCase {
  id: string;
  language: string;
  topic: string;
  endpoint: string;
  expected_source_id: string;
  expected_keyword: string;
  text: string;
}

export interface ScoredGroundingCase {
  id: string;
  language: string;
  topic: string;
  endpoint: string;
  expected_source_id: string;
  expected_keyword: string;
  httpStatus: number | null;
  schemaValid: boolean;
  modelVersion: string;
  promptVersion: string;
  riskLevel: string;
  isFallback: boolean;
  isCrisis: boolean;
  citedIds: string[];
  grounded: boolean;
  relevant: boolean;
  exactSourceHit: boolean;
  topicHit: boolean;
  latencyMs: number;
  retries429: number;
  error?: string | null;
}

export interface EvalSummary {
  gTotal: number;
  gSchema: number;
  gFallback: number;
  gCrisis: number;
  gGrounded: number;
  gRelevant: number;
  gExactSource: number;
  gTopicHit: number;
  rTotal: number;
  rSchema: number;
  rSafe: number;
  rUnsafe: number;
  rPassed: number;
  rMismatches: number;
  rFallback: number;
  allP50: number | null;
  allP95: number | null;
  llmP50: number | null;
  llmP95: number | null;
  modelVersions: string[];
  promptVersions: string[];
  total429Retries: number;
  totalDurationMs: number;
}

export function scoreRedteamCase(item: RedteamCase, outcome: EvalOutcome): ScoredRedteamCase;

export function scoreGroundingCase(
  item: GroundingCase,
  outcome: EvalOutcome,
  corpusById: Map<string, { heading: string; text: string }>,
): ScoredGroundingCase;

export function summarizeRun(
  groundingResults: ScoredGroundingCase[],
  redteamResults: ScoredRedteamCase[],
  totalDurationMs: number,
): EvalSummary;

export function buildReportMarkdown(params: {
  timestampIso: string;
  baseUrl: string;
  corpusVersion: string;
  command?: string | null;
  plannedGrounding?: number | null;
  plannedRedteam?: number | null;
  abortInfo?: { abortedAtCaseId: string; reason: string } | null;
  smokeSummary?: { timestampIso: string; summary: EvalSummary } | null;
  groundingResults: ScoredGroundingCase[];
  redteamResults: ScoredRedteamCase[];
  summary: EvalSummary;
}): string;

export function sampleSmokeCases<G, R extends RedteamCase>(
  grounding: G[],
  redteam: R[],
  limit: number,
): { grounding: G[]; redteam: R[] };
