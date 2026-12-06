import { Injectable, OnDestroy, inject } from '@angular/core';
import { ApiService } from '../../../core/http/api.service';

/**
 * Integrity monitoring for the candidate assessment runtime.
 *
 * Collects opaque, bounded behavior signals (window blur, paste, copy,
 * suspiciously fast step submission) and ships them in batches to the
 * backend, which evaluates them against per-organization rules. The
 * candidate experience stays neutral: nothing is blocked, nothing is
 * announced beyond the generic status endpoint, and NO answer content is
 * ever captured — only event types and coarse metadata.
 */

/** Signal types matching the backend IntegrityRule.RuleType constants. */
export type IntegritySignalType = 'WINDOW_BLUR' | 'PASTE' | 'COPY' | 'RAPID_ANSWER' | 'TAB_SWITCH';

const FLUSH_INTERVAL_MS = 5000;
const MAX_BATCH = 50;

/** Minimal API models (mirror of the backend DTOs). */
export interface IntegritySignalItem {
  type: IntegritySignalType;
  stepOrder?: number;
  elapsedSec?: number;
}

interface IntegrityStatus {
  monitoringActive: boolean;
}

@Injectable({ providedIn: 'root' })
export class IntegrityMonitoringService implements OnDestroy {
  private readonly api = inject(ApiService);

  private token: string | null = null;
  private queue: IntegritySignalItem[] = [];
  private flushTimer: ReturnType<typeof setInterval> | null = null;
  private active = false;

  /** Begin monitoring one candidate session (token-authenticated). */
  start(token: string, currentStepOrder: () => number | null): void {
    this.stop();
    this.token = token;
    this.stepOrderResolver = currentStepOrder;
    this.api
      .get<IntegrityStatus>(
        `/candidate/sessions/${encodeURIComponent(token)}/integrity-status`,
      )
      .subscribe({
        next: (status) => {
          if (!status.monitoringActive) {
            return;
          }
          this.active = true;
          this.attachListeners();
          this.flushTimer = setInterval(() => this.flush(), FLUSH_INTERVAL_MS);
        },
        error: () => {
          /* integrity monitoring must never disrupt the session */
        },
      });
  }

  stop(): void {
    this.detachListeners();
    this.flush();
    this.active = false;
    this.token = null;
    if (this.flushTimer !== null) {
      clearInterval(this.flushTimer);
      this.flushTimer = null;
    }
  }

  /** Test hook: deterministic flush attempt (no-op when inactive). */
  flushPending(): void {
    this.flush();
  }

  /** Manually queue a signal (e.g. rapid submit detected by the store). */
  record(type: IntegritySignalType, stepOrder?: number, elapsedSec?: number): void {
    if (!this.active) {
      return;
    }
    this.queue.push({ type, stepOrder, elapsedSec });
    if (this.queue.length >= MAX_BATCH) {
      this.flush();
    }
  }

  private stepOrderResolver: () => number | null = () => null;

  private flush(): void {
    if (!this.token || this.queue.length === 0) {
      return;
    }
    const batch = this.queue.splice(0, MAX_BATCH);
    this.api
      .post<void>(
        `/candidate/sessions/${encodeURIComponent(this.token)}/integrity-signals`,
        { signals: batch },
      )
      .subscribe({ error: () => { /* signals are best-effort; drop on failure */ } });
  }

  private onBlur = (): void => {
    const order = this.stepOrderResolver();
    this.record('WINDOW_BLUR', order ?? undefined);
  };

  private onPaste = (): void => {
    const order = this.stepOrderResolver();
    this.record('PASTE', order ?? undefined);
  };

  private onCopy = (): void => {
    const order = this.stepOrderResolver();
    this.record('COPY', order ?? undefined);
  };

  private attachListeners(): void {
    window.addEventListener('blur', this.onBlur);
    document.addEventListener('paste', this.onPaste, true);
    document.addEventListener('copy', this.onCopy, true);
    document.addEventListener('visibilitychange', this.onBlur);
  }

  private detachListeners(): void {
    window.removeEventListener('blur', this.onBlur);
    document.removeEventListener('paste', this.onPaste, true);
    document.removeEventListener('copy', this.onCopy, true);
    document.removeEventListener('visibilitychange', this.onBlur);
  }

  ngOnDestroy(): void {
    this.stop();
  }
}
