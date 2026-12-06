import { Injectable, computed, inject, signal } from '@angular/core';
import { forkJoin, of } from 'rxjs';
import { catchError } from 'rxjs/operators';
import { isApiError } from '../../../core/http/api-error.model';
import { NotificationService } from '../../../core/services/notification.service';
import { OrgContextService } from '../../../core/tenancy/org-context.service';
import { AiApiService } from '../data/ai.api';
import { AiStatusView, AiSummaryView, QrocAssistView } from '../data/ai.models';
import { ApplicationsApiService } from '../data/applications.api';
import { ApplicationStatus } from '../data/candidate.models';
import { ScoringApiService } from '../data/scoring.api';
import { EvidenceView, ManualEvaluationInput, ScoreView } from '../data/scoring.models';
import { WorkspaceApiService } from '../data/workspace.api';
import {
  DecisionInput,
  DecisionView,
  NoteView,
  TimelineEvent,
  WorkspaceView,
} from '../data/workspace.models';
import { IntegrityApiService } from '../data/integrity.api';
import { SessionIntegrityView } from '../data/integrity.models';

/**
 * State of one candidate workspace (P10). The store composes the P10
 * workspace endpoints with the existing P9 scoring endpoints — score and
 * evidence data always come from the immutable P9 results, never from a
 * second calculation. Evidence is loaded lazily on first drill-down.
 */
@Injectable()
export class ApplicationWorkspaceStore {
  private readonly workspaceApi = inject(WorkspaceApiService);
  private readonly scoringApi = inject(ScoringApiService);
  private readonly applicationsApi = inject(ApplicationsApiService);
  private readonly aiApi = inject(AiApiService);
  private readonly integrityApi = inject(IntegrityApiService);
  private readonly orgContext = inject(OrgContextService);
  private readonly notifications = inject(NotificationService);

  readonly loading = signal(true);
  readonly error = signal<string | null>(null);

  readonly workspace = signal<WorkspaceView | null>(null);
  readonly score = signal<ScoreView | null>(null);
  readonly evidence = signal<EvidenceView | null>(null);
  readonly notes = signal<NoteView[] | null>(null);
  readonly decisions = signal<DecisionView[] | null>(null);
  readonly timeline = signal<TimelineEvent[] | null>(null);

  /** AI assistance (P12): availability, generated artifacts, per-question suggestions. */
  readonly aiStatus = signal<AiStatusView | null>(null);
  readonly aiSummary = signal<AiSummaryView | null>(null);
  readonly aiSummaryError = signal<string | null>(null);
  readonly qrocAssist = signal<Record<string, QrocAssistView | 'loading' | 'error'>>({});

  /** Integrity (P15): fraud-signal summary for the session behind this application. */
  readonly integrity = signal<SessionIntegrityView | null>(null);
  readonly integrityError = signal(false);

  /** Which write operation is in flight (writes disable together). */
  readonly busy = signal<'note' | 'decision' | 'rubric' | 'recalculate' | 'status' | 'ai' | null>(
    null,
  );

  private applicationId: string | null = null;
  private evidenceRequested = false;

  readonly orgId = computed(() => this.orgContext.orgId());

  /** The assessment ended — P9 evidence is frozen and scoring possible. */
  readonly assessmentFinished = computed(() => {
    const status = this.workspace()?.assessment?.status;
    return status === 'COMPLETED' || status === 'EXPIRED';
  });

  // ------------------------------------------------------------------
  // Loading
  // ------------------------------------------------------------------

  /** Initial load: workspace + score + notes + timeline in parallel. */
  load(applicationId: string): void {
    this.applicationId = applicationId;
    const orgId = this.orgContext.orgId();
    if (!orgId) {
      this.error.set('No active organization.');
      this.loading.set(false);
      return;
    }
    this.loading.set(true);
    this.error.set(null);
    forkJoin({
      workspace: this.workspaceApi.workspace(orgId, applicationId),
      // The score endpoint 404s when no session exists yet — that is a
      // legitimate "no assessment" state, not an error.
      score: this.scoringApi.getScore(orgId, applicationId).pipe(catchError(() => of(null))),
      notes: this.workspaceApi.notes(orgId, applicationId).pipe(catchError(() => of(null))),
      timeline: this.workspaceApi
        .timeline(orgId, applicationId)
        .pipe(catchError(() => of(null))),
    }).subscribe({
      next: ({ workspace, score, notes, timeline }) => {
        this.workspace.set(workspace);
        this.score.set(score);
        this.notes.set(notes);
        this.timeline.set(timeline);
        this.loading.set(false);
      },
      error: (response: unknown) => {
        this.error.set(
          isApiError(response) && response.status === 404
            ? 'This application does not exist in your organization.'
            : 'The candidate workspace could not be loaded.',
        );
        this.loading.set(false);
      },
    });
    this.loadAiStatus(orgId);
    this.loadIntegrity(orgId);
  }

  /** AI availability probe — a 403/absence simply hides the AI affordances. */
  private loadAiStatus(orgId: string): void {
    this.aiApi.status(orgId).subscribe({
      next: (status) => this.aiStatus.set(status),
      error: () => this.aiStatus.set(null),
    });
  }

  private loadIntegrity(orgId: string): void {
    if (!this.applicationId) {
      return;
    }
    this.integrityError.set(false);
    this.integrityApi.sessionIntegrity(orgId, this.applicationId).subscribe({
      next: (view) => this.integrity.set(view),
      // 404/409 are legitimate states (no application / no session) — show
      // the card only when a session actually exists.
      error: () => this.integrityError.set(true),
    });
  }

  /** Re-fetch the integrity summary after an alert resolution. */
  reloadIntegrity(): void {
    const orgId = this.orgContext.orgId();
    if (orgId) {
      this.loadIntegrity(orgId);
    }
  }

  // ------------------------------------------------------------------
  // AI assistance (P12) — optional, labeled, never authoritative
  // ------------------------------------------------------------------

  /** Generates the AI-assisted summary of the current deterministic results. */
  generateAiSummary(): void {
    const orgId = this.orgContext.orgId();
    if (!orgId || !this.applicationId || this.busy()) {
      return;
    }
    this.busy.set('ai');
    this.aiSummaryError.set(null);
    this.aiApi.summary(orgId, this.applicationId).subscribe({
      next: (summary) => {
        this.busy.set(null);
        this.aiSummary.set(summary);
      },
      error: (response: unknown) => {
        this.busy.set(null);
        this.aiSummaryError.set(this.aiErrorMessage(response, 'summary'));
      },
    });
  }

  /** Requests the advisory AI suggestion for one QROC answer awaiting review. */
  generateQrocAssist(questionId: string): void {
    const orgId = this.orgContext.orgId();
    if (!orgId || !this.applicationId || this.qrocAssist()[questionId] === 'loading') {
      return;
    }
    this.qrocAssist.update((current) => ({ ...current, [questionId]: 'loading' }));
    this.aiApi.qrocAssist(orgId, this.applicationId, questionId).subscribe({
      next: (suggestion) =>
        this.qrocAssist.update((current) => ({ ...current, [questionId]: suggestion })),
      error: (response: unknown) => {
        this.qrocAssist.update((current) => ({ ...current, [questionId]: 'error' }));
        this.notifications.notify('error', this.aiErrorMessage(response, 'review suggestion'));
      },
    });
  }

  private aiErrorMessage(response: unknown, artifact: string): string {
    if (isApiError(response)) {
      switch (response.code) {
        case 'AI_DISABLED':
        case 'AI_UNAVAILABLE':
          return `AI ${artifact} unavailable. The deterministic evaluation remains available.`;
        case 'AI_OUTPUT_INVALID':
          return `The AI ${artifact} could not be validated and was discarded. The deterministic evaluation remains available.`;
        case 'RATE_LIMITED':
          return 'Too many AI requests — please try again later.';
        default:
          return response.message || `The AI ${artifact} could not be generated.`;
      }
    }
    return `The AI ${artifact} could not be generated.`;
  }

  /** Lazy evidence load — once, on the first drill-down. */
  loadEvidence(): void {
    const orgId = this.orgContext.orgId();
    if (!orgId || !this.applicationId || this.evidenceRequested) {
      return;
    }
    this.evidenceRequested = true;
    this.scoringApi.getEvidence(orgId, this.applicationId).subscribe({
      next: (evidence) => this.evidence.set(evidence),
      error: () => {
        // Non-fatal: the summary stays useful without the drill-down.
        this.evidenceRequested = false;
      },
    });
  }

  /** Silent refresh of the workspace + timeline after any write. */
  private refreshComposition(): void {
    const orgId = this.orgContext.orgId();
    if (!orgId || !this.applicationId) {
      return;
    }
    this.workspaceApi.workspace(orgId, this.applicationId).subscribe({
      next: (workspace) => this.workspace.set(workspace),
      error: () => undefined,
    });
    this.workspaceApi.timeline(orgId, this.applicationId).subscribe({
      next: (timeline) => this.timeline.set(timeline),
      error: () => undefined,
    });
  }

  // ------------------------------------------------------------------
  // Notes
  // ------------------------------------------------------------------

  addNote(body: string, done: (ok: boolean) => void): void {
    this.noteWrite(
      (orgId, applicationId) => this.workspaceApi.createNote(orgId, applicationId, body),
      'Note saved.',
      done,
    );
  }

  editNote(noteId: string, body: string, done: (ok: boolean) => void): void {
    this.noteWrite(
      (orgId, applicationId) => this.workspaceApi.editNote(orgId, applicationId, noteId, body),
      'Note updated.',
      done,
    );
  }

  deleteNote(noteId: string): void {
    const orgId = this.orgContext.orgId();
    if (!orgId || !this.applicationId || this.busy()) {
      return;
    }
    this.busy.set('note');
    this.workspaceApi.deleteNote(orgId, this.applicationId, noteId).subscribe({
      next: () => {
        this.busy.set(null);
        this.notifications.notify('success', 'Note deleted.');
        this.reloadNotes();
        this.refreshComposition();
      },
      error: (response: unknown) => {
        this.busy.set(null);
        this.notifications.notify('error', this.messageOf(response, 'The note could not be deleted.'));
      },
    });
  }

  private noteWrite(
    call: (orgId: string, applicationId: string) => ReturnType<WorkspaceApiService['createNote']>,
    successMessage: string,
    done: (ok: boolean) => void,
  ): void {
    const orgId = this.orgContext.orgId();
    if (!orgId || !this.applicationId || this.busy()) {
      done(false);
      return;
    }
    this.busy.set('note');
    call(orgId, this.applicationId).subscribe({
      next: () => {
        this.busy.set(null);
        this.notifications.notify('success', successMessage);
        this.reloadNotes();
        this.refreshComposition();
        done(true);
      },
      error: (response: unknown) => {
        this.busy.set(null);
        this.notifications.notify('error', this.messageOf(response, 'The note could not be saved.'));
        done(false);
      },
    });
  }

  private reloadNotes(): void {
    const orgId = this.orgContext.orgId();
    if (!orgId || !this.applicationId) {
      return;
    }
    this.workspaceApi.notes(orgId, this.applicationId).subscribe({
      next: (notes) => this.notes.set(notes),
      error: () => undefined,
    });
  }

  // ------------------------------------------------------------------
  // Decisions
  // ------------------------------------------------------------------

  loadDecisions(): void {
    const orgId = this.orgContext.orgId();
    if (!orgId || !this.applicationId) {
      return;
    }
    this.workspaceApi.decisions(orgId, this.applicationId).subscribe({
      next: (decisions) => this.decisions.set(decisions),
      error: () => undefined,
    });
  }

  decide(input: DecisionInput, done: (ok: boolean, message?: string) => void): void {
    const orgId = this.orgContext.orgId();
    if (!orgId || !this.applicationId || this.busy()) {
      done(false);
      return;
    }
    this.busy.set('decision');
    this.workspaceApi.decide(orgId, this.applicationId, input).subscribe({
      next: (decisions) => {
        this.busy.set(null);
        this.decisions.set(decisions);
        this.notifications.notify('success', 'Decision recorded.');
        this.refreshComposition();
        done(true);
      },
      error: (response: unknown) => {
        this.busy.set(null);
        done(false, this.decisionErrorMessage(response));
      },
    });
  }

  private decisionErrorMessage(response: unknown): string {
    if (!isApiError(response)) {
      return 'The decision could not be recorded. Check your connection and try again.';
    }
    switch (response.code) {
      case 'DECISION_BLOCKED':
        return 'Decision unavailable until required evaluations are completed.';
      case 'DECISION_CONFLICT':
        return response.message || 'The decision changed in the meantime — reload and retry.';
      case 'DECISION_REASON_REQUIRED':
        return 'Rejecting a candidate requires an explicit reason.';
      default:
        return response.message || 'The decision could not be recorded.';
    }
  }

  // ------------------------------------------------------------------
  // Stage movement (existing lifecycle, validated + audited server-side)
  // ------------------------------------------------------------------

  changeStatus(status: ApplicationStatus): void {
    const orgId = this.orgContext.orgId();
    if (!orgId || !this.applicationId || this.busy()) {
      return;
    }
    this.busy.set('status');
    this.applicationsApi.changeStatus(orgId, this.applicationId, status).subscribe({
      next: () => {
        this.busy.set(null);
        this.notifications.notify('success', 'Application moved.');
        this.refreshComposition();
      },
      error: (response: unknown) => {
        this.busy.set(null);
        this.notifications.notify(
          'error',
          this.messageOf(response, 'The application could not be moved.'),
        );
      },
    });
  }

  // ------------------------------------------------------------------
  // Manual review (P9 write paths, never bypassed)
  // ------------------------------------------------------------------

  /**
   * Saves the rubric through the P9 endpoint, then recalculates so the
   * evaluation takes effect, then refreshes score, evidence, workspace
   * and timeline (§15).
   */
  saveRubric(questionId: string, input: ManualEvaluationInput, done: (ok: boolean) => void): void {
    const orgId = this.orgContext.orgId();
    if (!orgId || !this.applicationId || this.busy()) {
      done(false);
      return;
    }
    const applicationId = this.applicationId;
    this.busy.set('rubric');
    this.scoringApi.submitManualEvaluation(orgId, applicationId, questionId, input).subscribe({
      next: () => {
        this.busy.set('recalculate');
        this.scoringApi.recalculate(orgId, applicationId, {}).subscribe({
          next: (score) => {
            this.busy.set(null);
            this.score.set(score);
            this.evidenceRequested = false;
            this.loadEvidence();
            this.refreshComposition();
            this.notifications.notify('success', 'Evaluation saved — score updated.');
            done(true);
          },
          error: (response: unknown) => {
            this.busy.set(null);
            this.notifications.notify(
              'error',
              this.messageOf(response, 'The evaluation was saved but the recalculation failed.'),
            );
            done(false);
          },
        });
      },
      error: (response: unknown) => {
        this.busy.set(null);
        this.notifications.notify(
          'error',
          this.messageOf(response, 'The evaluation could not be saved.'),
        );
        done(false);
      },
    });
  }

  private messageOf(response: unknown, fallback: string): string {
    return isApiError(response) && response.message ? response.message : fallback;
  }
}
