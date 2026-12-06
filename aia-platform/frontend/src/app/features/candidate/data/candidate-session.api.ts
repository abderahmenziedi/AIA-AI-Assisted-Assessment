import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';
import { ApiService } from '../../../core/http/api.service';

/**
 * Candidate assessment runtime models — the exact key-free shapes served
 * by the session engine. Steps are addressed by their 1-based order and
 * questions by their public id; no internal identifier ever reaches the
 * candidate.
 */
export type SessionStatus = 'READY' | 'IN_PROGRESS' | 'COMPLETED' | 'EXPIRED';
export type SessionStepStatus = 'LOCKED' | 'AVAILABLE' | 'IN_PROGRESS' | 'COMPLETED' | 'EXPIRED';

export interface StepSummary {
  order: number;
  title: string;
  type: string;
  durationSec: number | null;
  status: SessionStepStatus;
  questionCount: number;
}

export interface QcmOption {
  id: string;
  text: string;
}

export interface QcmContent {
  mode: 'SINGLE' | 'MULTIPLE';
  options: QcmOption[];
}

export interface DesignBrief {
  requirements: string[];
  constraints: string[];
  deliverable: string | null;
}

export interface CodeTask {
  language: string;
  starterCode: string | null;
}

/** Typed autosave payloads (QCM selection, free text, code). */
export type AnswerPayload =
  | { selectedOptionIds: string[] }
  | { text: string }
  | { language: string; code: string };

export interface SavedAnswer {
  payload: AnswerPayload | null;
  serverVersion: number;
  savedAt: string;
  submittedAt: string | null;
}

export interface SessionQuestion {
  questionId: string;
  versionNo: number;
  type: 'QCM' | 'QROC' | 'CODE' | 'DEBUG' | 'SYSTEM_DESIGN';
  title: string;
  statement: string | null;
  durationHintSec: number | null;
  qcm: QcmContent | null;
  design: DesignBrief | null;
  code: CodeTask[] | null;
  answer: SavedAnswer | null;
}

export interface StepDetail {
  order: number;
  title: string;
  type: string;
  durationSec: number | null;
  status: SessionStepStatus;
  startedAt: string | null;
  expiresAt: string | null;
  /** Present only while the step is IN_PROGRESS. */
  questions: SessionQuestion[] | null;
}

export interface SessionRuntimeState {
  status: SessionStatus;
  jobTitle: string;
  organizationName: string | null;
  candidateName: string;
  /** Authoritative server clock at response time — timers derive from it. */
  serverTime: string;
  startedAt: string | null;
  expiresAt: string | null;
  completedAt: string | null;
  totalSteps: number;
  completedSteps: number;
  currentStepOrder: number | null;
  steps: StepSummary[];
  currentStep: StepDetail | null;
}

export interface SaveAnswerResult {
  savedAt: string;
  serverVersion: number;
}

// ---------------------------------------------------------------------
// Code execution (P8) — candidate-safe run shapes. Hidden tests appear
// only as aggregate counters; test content never reaches the client.
// ---------------------------------------------------------------------

export type CodeRunStatus =
  | 'QUEUED'
  | 'RUNNING'
  | 'COMPLETED'
  | 'COMPILE_ERROR'
  | 'TEST_FAILURE'
  | 'TIME_LIMIT_EXCEEDED'
  | 'MEMORY_LIMIT_EXCEEDED'
  | 'OUTPUT_LIMIT_EXCEEDED'
  | 'RUNTIME_ERROR'
  | 'SYSTEM_ERROR'
  | 'CANCELLED';

export interface RunCompile {
  ok: boolean;
  output: string | null;
}

export interface RunTestCase {
  name: string;
  passed: boolean;
  message: string | null;
  durationMs: number | null;
}

export interface RunTests {
  total: number;
  passed: number;
  failed: number;
  hiddenTotal: number;
  hiddenPassed: number;
  /** Visible cases only. */
  cases: RunTestCase[];
}

export interface CodeRun {
  runId: string;
  status: CodeRunStatus;
  terminal: boolean;
  exitClass: string | null;
  compile: RunCompile | null;
  tests: RunTests | null;
  durationMs: number | null;
  message: string | null;
  queuedAt: string;
  startedAt: string | null;
  completedAt: string | null;
}

export interface CodeRunList {
  runs: CodeRun[];
  remainingRuns: number;
}

// ---------------------------------------------------------------------
// Candidate-safe result (P9) — aggregate percentages only. Verdicts,
// thresholds, answer keys and reviewer material never reach this shape.
// ---------------------------------------------------------------------

export interface CandidateSkillResult {
  name: string;
  percent: number;
}

export interface CandidateResult {
  /** PENDING until the evaluation is fully complete. */
  status: 'PENDING' | 'AVAILABLE';
  overallPercent: number | null;
  skills: CandidateSkillResult[] | null;
}

/**
 * Token-authenticated assessment runtime endpoints: the consumed
 * invitation token is the credential, carried only in the URL path —
 * never persisted client-side.
 */
@Injectable({ providedIn: 'root' })
export class CandidateSessionApiService {
  private readonly api = inject(ApiService);

  state(token: string): Observable<SessionRuntimeState> {
    return this.api.get<SessionRuntimeState>(`/candidate/sessions/${encodeURIComponent(token)}`);
  }

  start(token: string): Observable<SessionRuntimeState> {
    return this.api.post<SessionRuntimeState>(
      `/candidate/sessions/${encodeURIComponent(token)}/start`,
    );
  }

  startStep(token: string, order: number): Observable<SessionRuntimeState> {
    return this.api.post<SessionRuntimeState>(
      `/candidate/sessions/${encodeURIComponent(token)}/steps/${order}/start`,
    );
  }

  saveAnswer(
    token: string,
    order: number,
    questionId: string,
    payload: AnswerPayload,
  ): Observable<SaveAnswerResult> {
    return this.api.put<SaveAnswerResult>(
      `/candidate/sessions/${encodeURIComponent(token)}/steps/${order}/answers/${encodeURIComponent(questionId)}`,
      { payload },
    );
  }

  submitStep(token: string, order: number): Observable<SessionRuntimeState> {
    return this.api.post<SessionRuntimeState>(
      `/candidate/sessions/${encodeURIComponent(token)}/steps/${order}/submit`,
    );
  }

  complete(token: string): Observable<SessionRuntimeState> {
    return this.api.post<SessionRuntimeState>(
      `/candidate/sessions/${encodeURIComponent(token)}/complete`,
    );
  }

  /** Candidate-safe assessment result (P9): aggregates only. */
  result(token: string): Observable<CandidateResult> {
    return this.api.get<CandidateResult>(
      `/candidate/sessions/${encodeURIComponent(token)}/result`,
    );
  }

  // -------------------------------------------------------------------
  // Code execution (P8): asynchronous — request, then poll.
  // -------------------------------------------------------------------

  requestCodeRun(
    token: string,
    order: number,
    questionId: string,
    language: string,
    sourceCode: string,
  ): Observable<CodeRun> {
    return this.api.post<CodeRun>(
      `/candidate/sessions/${encodeURIComponent(token)}/steps/${order}/code-runs`,
      { questionId, language, sourceCode },
    );
  }

  getCodeRun(token: string, order: number, runId: string): Observable<CodeRun> {
    return this.api.get<CodeRun>(
      `/candidate/sessions/${encodeURIComponent(token)}/steps/${order}/code-runs/${encodeURIComponent(runId)}`,
    );
  }

  listCodeRuns(token: string, order: number, questionId: string): Observable<CodeRunList> {
    return this.api.get<CodeRunList>(
      `/candidate/sessions/${encodeURIComponent(token)}/steps/${order}/code-runs`,
      { questionId },
    );
  }
}
