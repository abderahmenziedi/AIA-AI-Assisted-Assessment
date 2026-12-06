import { DestroyRef, Injectable, computed, inject, signal } from '@angular/core';
import { isApiError } from '../../../core/http/api-error.model';
import {
  AnswerPayload,
  CandidateResult,
  CandidateSessionApiService,
  CodeRun,
  SessionRuntimeState,
} from '../data/candidate-session.api';

/** What the assessment shell should render right now. */
export type SessionViewState =
  | 'loading'
  | 'ready'
  | 'running'
  | 'completed'
  | 'expired'
  | 'not-ready'
  | 'revoked'
  | 'invalid'
  | 'network-error';

export type SaveStatus = 'idle' | 'saving' | 'saved' | 'error';

/** Per-question code execution state (current run + budget + feedback). */
export interface QuestionRunState {
  /** Latest run — in-flight or terminal. */
  current: CodeRun | null;
  /** Remaining run budget, when known. */
  remainingRuns: number | null;
  /** A run request is being sent. */
  requesting: boolean;
  /** Human feedback for policy rejections (cooldown, budget…). */
  notice: string | null;
}

/** Timer urgency derived from the remaining time (never color-only UI). */
export type TimerUrgency = 'normal' | 'warning' | 'critical' | 'expired';

const AUTOSAVE_DEBOUNCE_MS = 2500;
const WARNING_THRESHOLD_SEC = 300;
const CRITICAL_THRESHOLD_SEC = 60;
const RUN_POLL_INTERVAL_MS = 1500;

/**
 * Focused signals store of the candidate assessment runtime: session
 * state, the display timer (anchored to the SERVER clock — the device
 * clock only measures elapsed time since the last response) and the
 * debounced, idempotent autosave queue. The backend stays authoritative:
 * when a local countdown hits zero the store refetches state instead of
 * deciding anything itself.
 */
@Injectable()
export class AssessmentSessionStore {
  private readonly api = inject(CandidateSessionApiService);
  private readonly destroyRef = inject(DestroyRef);

  readonly view = signal<SessionViewState>('loading');
  readonly session = signal<SessionRuntimeState | null>(null);
  readonly starting = signal(false);
  readonly submitting = signal(false);
  readonly saveStatus = signal<SaveStatus>('idle');
  readonly lastSavedAt = signal<string | null>(null);

  /** Candidate-safe result (P9) — null until fetched after completion. */
  readonly result = signal<CandidateResult | null>(null);
  private resultRequested = false;

  /** Local, not-yet-confirmed edits per question id. */
  private readonly drafts = new Map<string, AnswerPayload>();
  private readonly dirtyIds = signal<ReadonlySet<string>>(new Set());
  private debounceHandle: ReturnType<typeof setTimeout> | null = null;
  private tickHandle: ReturnType<typeof setInterval> | null = null;
  private expiryRefreshPending = false;

  /** Code execution state per question id (CODE/DEBUG questions only). */
  private readonly runStates = signal<ReadonlyMap<string, QuestionRunState>>(new Map());
  private readonly runPollHandles = new Map<string, ReturnType<typeof setInterval>>();

  /** Milliseconds offset: serverTime − deviceTime at the last response. */
  private serverOffsetMs = 0;
  private readonly nowTick = signal(Date.now());

  private token = '';

  constructor() {
    this.destroyRef.onDestroy(() => {
      this.clearDebounce();
      if (this.tickHandle !== null) {
        clearInterval(this.tickHandle);
      }
      for (const handle of this.runPollHandles.values()) {
        clearInterval(handle);
      }
      this.runPollHandles.clear();
    });
  }

  readonly hasUnsavedChanges = computed(() => this.dirtyIds().size > 0);

  readonly currentStep = computed(() => this.session()?.currentStep ?? null);

  /** Remaining seconds of the running step (null when untimed/no step). */
  readonly stepRemainingSec = computed(() => {
    const step = this.session()?.currentStep;
    if (!step || step.status !== 'IN_PROGRESS' || !step.expiresAt) {
      return null;
    }
    return this.remainingSec(step.expiresAt);
  });

  /** Remaining seconds of the whole session (null when not started). */
  readonly sessionRemainingSec = computed(() => {
    const session = this.session();
    if (!session || session.status !== 'IN_PROGRESS' || !session.expiresAt) {
      return null;
    }
    return this.remainingSec(session.expiresAt);
  });

  /** The timer shown in the shell: step timer first, session otherwise. */
  readonly displayRemainingSec = computed(
    () => this.stepRemainingSec() ?? this.sessionRemainingSec(),
  );

  readonly timerUrgency = computed<TimerUrgency>(() => {
    const remaining = this.displayRemainingSec();
    if (remaining === null) {
      return 'normal';
    }
    if (remaining <= 0) {
      return 'expired';
    }
    if (remaining <= CRITICAL_THRESHOLD_SEC) {
      return 'critical';
    }
    if (remaining <= WARNING_THRESHOLD_SEC) {
      return 'warning';
    }
    return 'normal';
  });

  // ------------------------------------------------------------------
  // Lifecycle actions
  // ------------------------------------------------------------------

  load(token: string): void {
    this.token = token;
    if (!token) {
      this.view.set('invalid');
      return;
    }
    this.view.set('loading');
    this.api.state(token).subscribe({
      next: (state) => this.applyState(state),
      error: (error: unknown) => this.applyLoadError(error),
    });
  }

  start(): void {
    if (this.starting()) {
      return;
    }
    this.starting.set(true);
    this.api.start(this.token).subscribe({
      next: (state) => {
        this.starting.set(false);
        this.applyState(state);
      },
      error: (error: unknown) => {
        this.starting.set(false);
        this.applyLoadError(error);
      },
    });
  }

  startStep(order: number): void {
    if (this.starting()) {
      return;
    }
    this.starting.set(true);
    this.api.startStep(this.token, order).subscribe({
      next: (state) => {
        this.starting.set(false);
        this.applyState(state);
      },
      error: (error: unknown) => {
        this.starting.set(false);
        this.applyLoadError(error);
      },
    });
  }

  /**
   * Records a local edit and schedules the debounced autosave. The UI
   * shows "Saving…" only while a request is actually in flight and never
   * claims "Saved" before the backend confirmed it.
   */
  updateAnswer(questionId: string, payload: AnswerPayload): void {
    this.drafts.set(questionId, payload);
    const next = new Set(this.dirtyIds());
    next.add(questionId);
    this.dirtyIds.set(next);
    this.scheduleAutosave();
  }

  /** Local draft (if any) layered over the server-confirmed answer. */
  draftFor(questionId: string): AnswerPayload | null {
    return this.drafts.get(questionId) ?? null;
  }

  /** Immediate flush — blur, navigation, visibility change, submit. */
  flush(onDone?: () => void): void {
    this.clearDebounce();
    const step = this.session()?.currentStep;
    const pending = [...this.dirtyIds()];
    if (!step || pending.length === 0) {
      onDone?.();
      return;
    }
    this.saveStatus.set('saving');
    let remaining = pending.length;
    let failed = false;
    for (const questionId of pending) {
      const payload = this.drafts.get(questionId);
      if (!payload) {
        remaining--;
        continue;
      }
      this.api.saveAnswer(this.token, step.order, questionId, payload).subscribe({
        next: (result) => {
          const next = new Set(this.dirtyIds());
          next.delete(questionId);
          this.dirtyIds.set(next);
          this.lastSavedAt.set(result.savedAt);
          if (--remaining === 0) {
            this.saveStatus.set(failed ? 'error' : 'saved');
            onDone?.();
          }
        },
        error: () => {
          failed = true;
          if (--remaining === 0) {
            this.saveStatus.set('error');
            onDone?.();
          }
        },
      });
    }
    if (remaining === 0) {
      this.saveStatus.set('saved');
      onDone?.();
    }
  }

  /** Flushes drafts first, then submits — the confirmed dialog's action. */
  submitCurrentStep(): void {
    const step = this.session()?.currentStep;
    if (!step || this.submitting()) {
      return;
    }
    this.submitting.set(true);
    this.flush(() => {
      this.api.submitStep(this.token, step.order).subscribe({
        next: (state) => {
          this.submitting.set(false);
          this.applyState(state);
        },
        error: (error: unknown) => {
          this.submitting.set(false);
          this.applyLoadError(error);
        },
      });
    });
  }

  // ------------------------------------------------------------------
  // Code execution (P8): request → poll → terminal result
  // ------------------------------------------------------------------

  /** Run state of one question (empty default when nothing ran yet). */
  runStateFor(questionId: string): QuestionRunState {
    return (
      this.runStates().get(questionId) ?? {
        current: null,
        remainingRuns: null,
        requesting: false,
        notice: null,
      }
    );
  }

  /**
   * Restores the latest run + remaining budget after a reload. Fetched
   * once per question — polling resumes automatically when the restored
   * run is still in flight.
   */
  ensureRunHistory(questionId: string): void {
    if (this.runStates().has(questionId)) {
      return;
    }
    const step = this.session()?.currentStep;
    if (!step) {
      return;
    }
    this.patchRunState(questionId, {});
    this.api.listCodeRuns(this.token, step.order, questionId).subscribe({
      next: (list) => {
        const latest = list.runs[0] ?? null;
        this.patchRunState(questionId, { current: latest, remainingRuns: list.remainingRuns });
        if (latest && !latest.terminal) {
          this.startRunPolling(questionId, step.order, latest.runId);
        }
      },
      error: () => {
        // Non-fatal: the panel simply starts without history.
      },
    });
  }

  /** Saves the source (server-side) and requests one sandboxed run. */
  runCode(questionId: string, language: string, sourceCode: string): void {
    const step = this.session()?.currentStep;
    if (!step || this.runStateFor(questionId).requesting) {
      return;
    }
    // The run persists the source as the current answer — the local draft
    // is confirmed by the same request.
    this.patchRunState(questionId, { requesting: true, notice: null });
    this.api.requestCodeRun(this.token, step.order, questionId, language, sourceCode).subscribe({
      next: (run) => {
        const next = new Set(this.dirtyIds());
        next.delete(questionId);
        this.dirtyIds.set(next);
        const state = this.runStateFor(questionId);
        this.patchRunState(questionId, {
          requesting: false,
          current: run,
          remainingRuns: state.remainingRuns === null ? null : state.remainingRuns - 1,
        });
        this.startRunPolling(questionId, step.order, run.runId);
      },
      error: (error: unknown) => {
        this.patchRunState(questionId, {
          requesting: false,
          notice: this.runErrorMessage(error),
        });
        if (isApiError(error) && ['STEP_EXPIRED', 'STEP_NOT_ACTIVE', 'SESSION_EXPIRED',
            'SESSION_COMPLETED'].includes(error.code)) {
          this.refresh();
        }
      },
    });
  }

  private startRunPolling(questionId: string, stepOrder: number, runId: string): void {
    this.stopRunPolling(questionId);
    const handle = setInterval(() => {
      this.api.getCodeRun(this.token, stepOrder, runId).subscribe({
        next: (run) => {
          this.patchRunState(questionId, { current: run });
          if (run.terminal) {
            this.stopRunPolling(questionId);
          }
        },
        error: () => {
          // Transient poll failure — keep trying until terminal/destroy.
        },
      });
    }, RUN_POLL_INTERVAL_MS);
    this.runPollHandles.set(questionId, handle);
  }

  private stopRunPolling(questionId: string): void {
    const handle = this.runPollHandles.get(questionId);
    if (handle !== undefined) {
      clearInterval(handle);
      this.runPollHandles.delete(questionId);
    }
  }

  private patchRunState(questionId: string, patch: Partial<QuestionRunState>): void {
    const next = new Map(this.runStates());
    next.set(questionId, { ...this.runStateFor(questionId), ...patch });
    this.runStates.set(next);
  }

  private runErrorMessage(error: unknown): string {
    if (!isApiError(error)) {
      return 'The run could not be sent. Check your connection and try again.';
    }
    switch (error.code) {
      case 'RUN_COOLDOWN':
        return 'Please wait a few seconds between runs.';
      case 'RUN_IN_PROGRESS':
        return 'A run is already executing. Wait for its result.';
      case 'RUN_LIMIT_EXCEEDED':
        return 'The run limit for this question is reached. You can still submit your code.';
      case 'EXECUTION_UNAVAILABLE':
        return 'Code execution is temporarily unavailable. Please try again.';
      case 'INVALID_ANSWER_PAYLOAD':
        return error.message || 'The code could not be executed.';
      default:
        return error.message || 'The run could not be started.';
    }
  }

  /**
   * Fetches the candidate-safe result once after completion. PENDING is a
   * normal outcome (evaluation not finished) — the thank-you copy stays.
   */
  private fetchResult(): void {
    if (this.resultRequested) {
      return;
    }
    this.resultRequested = true;
    this.api.result(this.token).subscribe({
      next: (result) => this.result.set(result),
      error: () => {
        // Non-fatal: the completion screen works without a result.
      },
    });
  }

  /** Refetch after a local countdown hit zero — the server decides. */
  refresh(): void {
    if (!this.token) {
      return;
    }
    this.api.state(this.token).subscribe({
      next: (state) => this.applyState(state),
      error: (error: unknown) => this.applyLoadError(error),
    });
  }

  // ------------------------------------------------------------------
  // Internals
  // ------------------------------------------------------------------

  private applyState(state: SessionRuntimeState): void {
    const previousOrder = this.session()?.currentStep?.order ?? null;
    this.serverOffsetMs = Date.parse(state.serverTime) - Date.now();
    this.session.set(state);
    this.expiryRefreshPending = false;

    // Drop drafts of questions that are no longer editable.
    if (state.currentStep?.status !== 'IN_PROGRESS') {
      this.drafts.clear();
      this.dirtyIds.set(new Set());
    }

    // Moving to another step: its questions are new — reset run panels.
    const currentOrder = state.currentStep?.order ?? null;
    if (previousOrder !== null && currentOrder !== previousOrder) {
      for (const questionId of this.runPollHandles.keys()) {
        this.stopRunPolling(questionId);
      }
      this.runStates.set(new Map());
    }

    switch (state.status) {
      case 'READY':
        this.view.set('ready');
        break;
      case 'IN_PROGRESS':
        this.view.set('running');
        break;
      case 'COMPLETED':
        this.view.set('completed');
        this.fetchResult();
        break;
      case 'EXPIRED':
        this.view.set('expired');
        break;
    }
    this.syncTicker();
  }

  private applyLoadError(error: unknown): void {
    if (!isApiError(error)) {
      this.view.set('network-error');
      return;
    }
    switch (error.code) {
      case 'SESSION_NOT_READY':
        this.view.set('not-ready');
        break;
      case 'INVITATION_REVOKED':
        this.view.set('revoked');
        break;
      case 'SESSION_EXPIRED':
        this.view.set('expired');
        this.refresh();
        break;
      case 'SESSION_COMPLETED':
      case 'STEP_EXPIRED':
      case 'STEP_NOT_ACTIVE':
      case 'STEP_LOCKED':
        // The server moved on (timeout, concurrent tab…): re-sync state
        // instead of guessing.
        this.refresh();
        break;
      default:
        this.view.set(error.status === 404 ? 'invalid' : 'network-error');
    }
  }

  private scheduleAutosave(): void {
    this.clearDebounce();
    this.debounceHandle = setTimeout(() => {
      this.debounceHandle = null;
      this.flush();
    }, AUTOSAVE_DEBOUNCE_MS);
  }

  private clearDebounce(): void {
    if (this.debounceHandle !== null) {
      clearTimeout(this.debounceHandle);
      this.debounceHandle = null;
    }
  }

  private remainingSec(expiresAtIso: string): number {
    this.nowTick(); // reactive dependency: recompute every tick
    const serverNow = Date.now() + this.serverOffsetMs;
    const remaining = Math.floor((Date.parse(expiresAtIso) - serverNow) / 1000);
    if (remaining <= 0 && !this.expiryRefreshPending) {
      // Ask the backend to finalize — the display never decides alone.
      this.expiryRefreshPending = true;
      setTimeout(() => this.refresh(), 750);
    }
    return Math.max(0, remaining);
  }

  private syncTicker(): void {
    const running = this.session()?.status === 'IN_PROGRESS';
    if (running && this.tickHandle === null) {
      this.tickHandle = setInterval(() => this.nowTick.set(Date.now()), 1000);
    } else if (!running && this.tickHandle !== null) {
      clearInterval(this.tickHandle);
      this.tickHandle = null;
    }
  }
}
