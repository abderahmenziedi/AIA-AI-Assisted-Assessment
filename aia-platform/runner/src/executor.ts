/**
 * One job, end to end: fetch source + trusted test bundle, execute in a
 * fresh sandbox, normalize into ExecutionResultV1 (architecture doc §14.3).
 *
 * Determinism rules: a resource-limit breach maps to its specific status
 * (TIME_LIMIT_EXCEEDED / MEMORY_LIMIT_EXCEEDED / OUTPUT_LIMIT_EXCEEDED) and
 * aborts the remaining cases; a candidate-code crash is RUNTIME_ERROR; a
 * wrong answer is TEST_FAILURE; infrastructure faults are SYSTEM_ERROR and
 * never masquerade as candidate failures.
 *
 * PRIVACY: per-case detail is emitted for VISIBLE cases only. Expected
 * outputs and stdin fixtures are never included anywhere — not even for
 * visible cases. Hidden tests exist in the result only as aggregate counts.
 */

import type Docker from 'dockerode';
import { BundleError, outputsMatch, parseBundle, type TestBundle } from './bundle.js';
import type { RunnerConfig } from './config.js';
import {
  CONTRACT_VERSION,
  type CompileResult,
  type ExecutionRequestV1,
  type ExecutionResultV1,
  type TerminalStatus,
  type TestCaseResult,
  type TestSummary,
  type ExitClass,
} from './contract.js';
import { resolveProfile, type LanguageProfile } from './languages.js';
import { log } from './logger.js';
import { ensureImage, Sandbox } from './sandbox.js';
import type { Storage } from './storage.js';

const MAX_CASE_MESSAGE_CHARS = 600;
const COMPILE_TIMEOUT_SEC = 60;

interface CaseOutcome {
  name: string;
  hidden: boolean;
  passed: boolean;
  crashed: boolean;
  message: string | null;
  durationMs: number;
}

export async function executeJob(docker: Docker, storage: Storage,
    config: RunnerConfig, request: ExecutionRequestV1): Promise<ExecutionResultV1> {
  const startedAt = Date.now();
  const base = {
    version: CONTRACT_VERSION,
    runId: request.runId,
    correlationId: request.correlationId ?? null,
  };

  const profile = resolveProfile(request.language);
  if (!profile) {
    return systemError(base, `Language ${request.language} is not enabled on this runner.`);
  }

  // ---- Fetch inputs (infrastructure faults → SYSTEM_ERROR) --------------
  let source: string;
  let bundle: TestBundle | null = null;
  try {
    source = await storage.getText(request.sourceBucket, request.sourceKey);
    if (request.testBundleKey) {
      const rawBundle = await storage.getText(request.testBundleBucket, request.testBundleKey);
      bundle = parseBundle(rawBundle, config.maxCases);
    }
  } catch (error) {
    const reason = error instanceof BundleError
      ? `Invalid test bundle: ${error.message}`
      : 'Could not fetch the run inputs from storage.';
    log.error('Input staging failed.', { runId: request.runId, error: (error as Error).message });
    return systemError(base, reason);
  }

  const timeLimitSec = clamp(request.timeLimitSec, 1, config.maxTimeLimitSec);
  const memoryLimitMb = clamp(request.memoryLimitMb, 16, config.maxMemoryLimitMb);
  const caseCount = bundle ? bundle.cases.length : 1;
  const lifetimeSec = Math.min(COMPILE_TIMEOUT_SEC + (caseCount + 1) * timeLimitSec + 60, 900);

  // ---- Sandbox ----------------------------------------------------------
  let sandbox: Sandbox;
  const logLines: string[] = [];
  try {
    await ensureImage(docker, profile.image);
    sandbox = await Sandbox.create(docker, profile.image,
      { timeLimitSec, memoryLimitMb, maxOutputBytes: config.maxOutputBytes }, lifetimeSec);
  } catch (error) {
    log.error('Sandbox creation failed.', { runId: request.runId, error: (error as Error).message });
    return systemError(base, 'The execution sandbox could not be started.');
  }

  try {
    await sandbox.writeFile(profile.sourceFile, source);

    // ---- Compile phase --------------------------------------------------
    let compile: CompileResult | null = null;
    if (profile.compileCmd) {
      const compiled = await sandbox.exec(profile.compileCmd, '', COMPILE_TIMEOUT_SEC);
      const output = truncate(compiled.stderr || compiled.stdout, 8000);
      compile = { ok: compiled.exitCode === 0, output: output || null };
      logLines.push(`[compile] exit=${compiled.exitCode}`);
      if (output) {
        logLines.push(output);
      }
      if (compiled.exitCode !== 0) {
        return finalize(base, 'COMPILE_ERROR', 'COMPILE_ERROR', compile, null,
          Date.now() - startedAt, 'The code does not compile.', await uploadLog());
      }
    }

    // ---- Test cases (or a single smoke run without a bundle) ------------
    const outcomes: CaseOutcome[] = [];
    let abort: { status: TerminalStatus; exitClass: ExitClass; message: string } | null = null;

    const cases = bundle
      ? bundle.cases
      : [{ name: 'program runs', hidden: false, stdin: '', expectedStdout: '' }];

    for (const testCase of cases) {
      const run = await sandbox.exec(profile.runCmd, testCase.stdin);
      const oom = run.exitCode === 137 && (await sandbox.wasOomKilled());
      logLines.push(`[case] ${testCase.name} exit=${run.exitCode} ms=${run.durationMs}`
        + (run.timedOut ? ' TIMEOUT' : '') + (run.outputExceeded ? ' OUTPUT_LIMIT' : '')
        + (oom ? ' OOM' : ''));

      if (run.timedOut) {
        abort = { status: 'TIME_LIMIT_EXCEEDED', exitClass: 'TIMEOUT',
          message: `A test exceeded the time limit of ${timeLimitSec}s.` };
      } else if (oom || run.exitCode === 137) {
        abort = { status: 'MEMORY_LIMIT_EXCEEDED', exitClass: 'OOM',
          message: `The program exceeded the memory limit of ${memoryLimitMb} MB.` };
      } else if (run.outputExceeded) {
        abort = { status: 'OUTPUT_LIMIT_EXCEEDED', exitClass: 'OUTPUT_LIMIT',
          message: 'The program produced too much output.' };
      }
      if (abort) {
        outcomes.push({ name: testCase.name, hidden: testCase.hidden, passed: false,
          crashed: false, message: abort.message, durationMs: run.durationMs });
        break;
      }

      if (run.exitCode !== 0) {
        const excerpt = truncate(run.stderr, MAX_CASE_MESSAGE_CHARS);
        outcomes.push({ name: testCase.name, hidden: testCase.hidden, passed: false,
          crashed: true,
          message: `Runtime error (exit ${run.exitCode}).` + (excerpt ? `\n${excerpt}` : ''),
          durationMs: run.durationMs });
        continue;
      }

      const passed = bundle ? outputsMatch(run.stdout, testCase.expectedStdout) : true;
      outcomes.push({ name: testCase.name, hidden: testCase.hidden, passed,
        crashed: false,
        message: passed ? null : 'The output did not match the expected result.',
        durationMs: run.durationMs });
    }

    const tests = summarize(outcomes);
    const durationMs = Date.now() - startedAt;
    if (abort) {
      return finalize(base, abort.status, abort.exitClass, compile, tests, durationMs,
        abort.message, await uploadLog());
    }
    if (outcomes.some((outcome) => outcome.crashed)) {
      return finalize(base, 'RUNTIME_ERROR', 'RUNTIME_ERROR', compile, tests, durationMs,
        'The program crashed on at least one test.', await uploadLog());
    }
    if (tests.failed > 0) {
      return finalize(base, 'TEST_FAILURE', 'TEST_FAILURE', compile, tests, durationMs,
        `${tests.passed} of ${tests.total} tests passed.`, await uploadLog());
    }
    return finalize(base, 'COMPLETED', 'OK', compile, tests, durationMs,
      bundle ? `All ${tests.total} tests passed.` : 'The program ran successfully.',
      await uploadLog());
  } catch (error) {
    log.error('Sandbox execution failed.', { runId: request.runId, error: (error as Error).message });
    return systemError(base, 'The execution failed for a technical reason. Please run again.');
  } finally {
    await sandbox.destroy();
  }

  async function uploadLog(): Promise<string | null> {
    if (logLines.length === 0) {
      return null;
    }
    const key = `runs/${request.runId}/log.txt`;
    try {
      await storage.putText(key, logLines.join('\n') + '\n');
      return key;
    } catch (error) {
      log.warn('Log upload failed.', { runId: request.runId, error: (error as Error).message });
      return null;
    }
  }
}

function summarize(outcomes: CaseOutcome[]): TestSummary {
  const hidden = outcomes.filter((outcome) => outcome.hidden);
  const visible = outcomes.filter((outcome) => !outcome.hidden);
  const cases: TestCaseResult[] = visible.map((outcome) => ({
    name: outcome.name,
    passed: outcome.passed,
    message: outcome.message,
    durationMs: outcome.durationMs,
  }));
  return {
    total: outcomes.length,
    passed: outcomes.filter((outcome) => outcome.passed).length,
    failed: outcomes.filter((outcome) => !outcome.passed).length,
    hiddenTotal: hidden.length,
    hiddenPassed: hidden.filter((outcome) => outcome.passed).length,
    cases,
  };
}

function finalize(base: { version: number; runId: string; correlationId: string | null },
    status: TerminalStatus, exitClass: ExitClass, compile: CompileResult | null,
    tests: TestSummary | null, durationMs: number, message: string,
    logKey: string | null): ExecutionResultV1 {
  return { ...base, status, exitClass, compile, tests, durationMs,
    memoryKb: null, message, logKey };
}

function systemError(base: { version: number; runId: string; correlationId: string | null },
    message: string): ExecutionResultV1 {
  return { ...base, status: 'SYSTEM_ERROR', exitClass: 'SANDBOX_ERROR', compile: null,
    tests: null, durationMs: null, memoryKb: null, message, logKey: null };
}

function clamp(value: number, min: number, max: number): number {
  return Math.min(Math.max(value, min), max);
}

function truncate(value: string, maxChars: number): string {
  return value.length <= maxChars ? value : value.slice(0, maxChars);
}
