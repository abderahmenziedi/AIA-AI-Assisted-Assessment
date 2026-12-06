/**
 * The versioned JSON contract with the backend. Mirrors
 * `backend/.../execution/api/ExecutionMessages.java` — any change is a
 * contract change and must bump CONTRACT_VERSION on both sides.
 *
 * PRIVACY INVARIANTS: requests carry only the run's public ULID, language,
 * storage refs and limits. Results list per-case detail for VISIBLE tests
 * only; hidden tests are reported strictly as aggregate counts.
 */

export const CONTRACT_VERSION = 1;

export interface ExecutionRequestV1 {
  version: number;
  runId: string;
  language: string;
  sourceBucket: string;
  sourceKey: string;
  testBundleBucket: string | null;
  testBundleKey: string | null;
  timeLimitSec: number;
  memoryLimitMb: number;
  correlationId: string | null;
}

export type TerminalStatus =
  | 'COMPLETED'
  | 'COMPILE_ERROR'
  | 'TEST_FAILURE'
  | 'TIME_LIMIT_EXCEEDED'
  | 'MEMORY_LIMIT_EXCEEDED'
  | 'OUTPUT_LIMIT_EXCEEDED'
  | 'RUNTIME_ERROR'
  | 'SYSTEM_ERROR';

export type ExitClass =
  | 'OK'
  | 'COMPILE_ERROR'
  | 'TEST_FAILURE'
  | 'TIMEOUT'
  | 'OOM'
  | 'OUTPUT_LIMIT'
  | 'RUNTIME_ERROR'
  | 'SANDBOX_ERROR';

export interface CompileResult {
  ok: boolean;
  output: string | null;
}

export interface TestCaseResult {
  name: string;
  passed: boolean;
  message: string | null;
  durationMs: number | null;
}

export interface TestSummary {
  total: number;
  passed: number;
  failed: number;
  hiddenTotal: number;
  hiddenPassed: number;
  /** VISIBLE cases only — hidden case detail never leaves the runner. */
  cases: TestCaseResult[];
}

export interface ExecutionResultV1 {
  version: number;
  runId: string;
  status: 'RUNNING' | TerminalStatus;
  exitClass: ExitClass | null;
  compile: CompileResult | null;
  tests: TestSummary | null;
  durationMs: number | null;
  memoryKb: number | null;
  message: string | null;
  logKey: string | null;
  correlationId: string | null;
}
