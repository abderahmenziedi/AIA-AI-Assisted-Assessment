import { ChangeDetectionStrategy, Component, OnInit, computed, inject, signal } from '@angular/core';
import { DatePipe, DecimalPipe } from '@angular/common';
import { ActivatedRoute, RouterLink } from '@angular/router';
import { of } from 'rxjs';
import { catchError } from 'rxjs/operators';
import { isApiError } from '../../../core/http/api-error.model';
import { OrgContextService } from '../../../core/tenancy/org-context.service';
import { ApplicationsApiService } from '../data/applications.api';
import { ApplicationView } from '../data/candidate.models';
import { ScoringApiService } from '../data/scoring.api';
import {
  EvidenceView,
  QUESTION_SCORE_STATUS_LABELS,
  QuestionEvidenceView,
  SCORING_METHOD_LABELS,
  ScoreView,
  VERDICT_BADGES,
  VERDICT_LABELS,
  Verdict,
} from '../data/scoring.models';

/** Local editing state of one rubric criterion. */
interface CriterionDraft {
  score: number | null;
  note: string;
}

/**
 * Recruiter evaluation view (phase P9): the immutable score result of one
 * application with its verdict, skill breakdown, per-question scores and
 * the concrete evidence behind every number — plus the write paths
 * (calculate, recalculate with explicit penalties, manual rubric review,
 * verdict override). Everything shown is traceable; nothing is invented
 * client-side.
 */
@Component({
  selector: 'aia-evaluation-page',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [DatePipe, DecimalPipe, RouterLink],
  templateUrl: './evaluation-page.html',
  styleUrl: './evaluation-page.scss',
})
export class EvaluationPage implements OnInit {
  private readonly route = inject(ActivatedRoute);
  private readonly orgContext = inject(OrgContextService);
  private readonly scoringApi = inject(ScoringApiService);
  private readonly applicationsApi = inject(ApplicationsApiService);

  readonly verdictLabels = VERDICT_LABELS;
  readonly verdictBadges = VERDICT_BADGES;
  readonly statusLabels = QUESTION_SCORE_STATUS_LABELS;
  readonly methodLabels = SCORING_METHOD_LABELS;

  readonly loading = signal(true);
  readonly error = signal<string | null>(null);
  readonly application = signal<ApplicationView | null>(null);
  readonly score = signal<ScoreView | null>(null);
  readonly evidence = signal<EvidenceView | null>(null);

  /** Which write operation is in flight (buttons disable together). */
  readonly busy = signal<'calculate' | 'recalculate' | 'override' | 'rubric' | null>(null);
  readonly actionError = signal<string | null>(null);

  /** Expanded question drill-down (public question id). */
  readonly expandedQuestionId = signal<string | null>(null);

  readonly overrideOpen = signal(false);
  readonly overrideVerdict = signal<Verdict>('HIRE');
  readonly overrideReason = signal('');

  readonly recalculateOpen = signal(false);
  readonly penaltyReason = signal('');
  readonly penaltyPoints = signal<string>('');

  /** Rubric drafts per question id → criterion id. */
  readonly rubricDrafts = signal<Record<string, Record<string, CriterionDraft>>>({});
  readonly rubricNotes = signal<Record<string, string>>({});

  private applicationId: string | null = null;

  readonly assignableVerdicts: Verdict[] = ['HIRE', 'MAYBE', 'NO_HIRE'];

  /** The session is finished — evidence is frozen, scoring is possible. */
  readonly scorable = computed(() => {
    const status = this.score()?.sessionStatus;
    return status === 'COMPLETED' || status === 'EXPIRED';
  });

  readonly pendingReviewCount = computed(
    () =>
      this.score()?.questions.filter((question) => question.status === 'MANUAL_REVIEW_REQUIRED')
        .length ?? 0,
  );

  ngOnInit(): void {
    this.applicationId = this.route.snapshot.paramMap.get('applicationId');
    this.load();
  }

  load(): void {
    const orgId = this.orgContext.orgId();
    if (!orgId || !this.applicationId) {
      this.error.set('No active organization.');
      this.loading.set(false);
      return;
    }
    this.loading.set(true);
    this.error.set(null);
    // The score row does not exist until the first calculation — a
    // legitimate state, not an error. So the application (must exist) and
    // the score (may 404) load independently: a missing application is the
    // only 404 that surfaces the "does not exist" message, and the score
    // request never rejects anymore (no console 404 noise).
    this.applicationsApi.get(orgId, this.applicationId).subscribe({
      next: (application) => {
        this.application.set(application);
        this.loadScore(orgId, this.applicationId!);
      },
      error: (response: unknown) => {
        this.error.set(
          isApiError(response) && response.status === 404
            ? 'This application does not exist in your organization.'
            : 'The evaluation could not be loaded.',
        );
        this.loading.set(false);
      },
    });
  }

  /** A missing score row means "not evaluated yet" — rendered, never an error. */
  private loadScore(orgId: string, applicationId: string): void {
    this.scoringApi
      .getScore(orgId, applicationId)
      .pipe(catchError(() => of(this.notStartedScore())))
      .subscribe({
        next: (score) => {
          this.applyScore(score);
          this.loading.set(false);
          if (score.state !== 'NOT_STARTED') {
            this.loadEvidence();
          }
        },
        error: () => {
          this.error.set('The evaluation could not be loaded.');
          this.loading.set(false);
        },
      });
  }

  /**
   * Synthesized until the first calculation: the template's NOT_STARTED
   * branch expects the scorer's session status. Unknown here (no score row),
   * so COMPLETED unlocks the "Calculate score" action and any other status
   * keeps the honest "assessment in progress" state.
   */
  private notStartedScore(): ScoreView {
    return {
      state: 'NOT_STARTED',
      resultId: null,
      sessionStatus: 'COMPLETED',
      scoringConfigVersion: null,
      verdict: null,
      override: null,
      totals: null,
      thresholds: null,
      penalties: [],
      skills: [],
      questions: [],
      history: [],
      calculatedAt: null,
    };
  }

  private loadEvidence(): void {
    const orgId = this.orgContext.orgId();
    if (!orgId || !this.applicationId) {
      return;
    }
    this.scoringApi.getEvidence(orgId, this.applicationId).subscribe({
      next: (evidence) => this.evidence.set(evidence),
      error: () => {
        // Non-fatal: the summary stays useful without the drill-down.
      },
    });
  }

  private applyScore(score: ScoreView): void {
    this.score.set(score);
  }

  // ------------------------------------------------------------------
  // Calculate / recalculate
  // ------------------------------------------------------------------

  calculate(): void {
    this.runAction('calculate', (orgId, applicationId) =>
      this.scoringApi.calculate(orgId, applicationId),
    );
  }

  recalculate(): void {
    const penalties = this.buildPenalties();
    if (penalties === undefined) {
      return; // validation message already set
    }
    this.runAction('recalculate', (orgId, applicationId) =>
      this.scoringApi.recalculate(orgId, applicationId, penalties.length ? { penalties } : {}),
    );
    this.recalculateOpen.set(false);
    this.penaltyReason.set('');
    this.penaltyPoints.set('');
  }

  private buildPenalties(): { reason: string; points: number }[] | undefined {
    const reason = this.penaltyReason().trim();
    const pointsRaw = this.penaltyPoints().trim();
    if (!reason && !pointsRaw) {
      return [];
    }
    const points = Number(pointsRaw);
    if (!reason || !Number.isFinite(points) || points <= 0 || points > 100) {
      this.actionError.set('A penalty needs a reason and points between 0 and 100.');
      return undefined;
    }
    return [{ reason, points }];
  }

  // ------------------------------------------------------------------
  // Verdict override
  // ------------------------------------------------------------------

  submitOverride(): void {
    const reason = this.overrideReason().trim();
    if (!reason) {
      this.actionError.set('An override requires an explicit reason.');
      return;
    }
    this.runAction('override', (orgId, applicationId) =>
      this.scoringApi.override(orgId, applicationId, {
        verdict: this.overrideVerdict(),
        reason,
      }),
    );
    this.overrideOpen.set(false);
    this.overrideReason.set('');
  }

  private runAction(
    kind: 'calculate' | 'recalculate' | 'override',
    call: (orgId: string, applicationId: string) => ReturnType<ScoringApiService['getScore']>,
  ): void {
    const orgId = this.orgContext.orgId();
    if (!orgId || !this.applicationId || this.busy()) {
      return;
    }
    this.busy.set(kind);
    this.actionError.set(null);
    call(orgId, this.applicationId).subscribe({
      next: (score) => {
        this.busy.set(null);
        this.applyScore(score);
        this.loadEvidence();
      },
      error: (response: unknown) => {
        this.busy.set(null);
        this.actionError.set(this.actionErrorMessage(response));
      },
    });
  }

  private actionErrorMessage(response: unknown): string {
    if (!isApiError(response)) {
      return 'The operation failed. Check your connection and try again.';
    }
    switch (response.code) {
      case 'SESSION_NOT_SCORABLE':
        return 'The assessment is still in progress — scores are calculated on frozen evidence only.';
      case 'SCORE_ALREADY_EXISTS':
        return 'A score already exists. Use recalculation to create a new version.';
      case 'OVERRIDE_ALREADY_EXISTS':
        return 'This result is already overridden. Recalculate to start fresh.';
      case 'FORBIDDEN':
        return 'You do not have the permission for this operation.';
      default:
        return response.message || 'The operation failed.';
    }
  }

  // ------------------------------------------------------------------
  // Drill-down + rubric review
  // ------------------------------------------------------------------

  evidenceFor(questionId: string): QuestionEvidenceView | null {
    return (
      this.evidence()?.questions.find((question) => question.questionId === questionId) ?? null
    );
  }

  toggleQuestion(questionId: string): void {
    const next = this.expandedQuestionId() === questionId ? null : questionId;
    this.expandedQuestionId.set(next);
    if (next) {
      this.initRubricDraft(next);
    }
  }

  /** Prefills the rubric editor from the saved evaluation (if any). */
  private initRubricDraft(questionId: string): void {
    const detail = this.evidenceFor(questionId);
    if (!detail?.reviewable || !detail.rubric || this.rubricDrafts()[questionId]) {
      return;
    }
    const saved = new Map(
      (detail.manualEvaluation?.criteria ?? []).map((criterion) => [criterion.id, criterion]),
    );
    const draft: Record<string, CriterionDraft> = {};
    for (const criterion of detail.rubric) {
      const existing = saved.get(criterion.id);
      draft[criterion.id] = {
        score: existing ? existing.score : null,
        note: existing?.note ?? '',
      };
    }
    this.rubricDrafts.update((drafts) => ({ ...drafts, [questionId]: draft }));
    this.rubricNotes.update((notes) => ({
      ...notes,
      [questionId]: detail.manualEvaluation?.overallNote ?? '',
    }));
  }

  criterionDraft(questionId: string, criterionId: string): CriterionDraft {
    return this.rubricDrafts()[questionId]?.[criterionId] ?? { score: null, note: '' };
  }

  onCriterionScore(questionId: string, criterionId: string, event: Event): void {
    const value = (event.target as HTMLInputElement).value;
    const score = value === '' ? null : Number(value);
    this.patchCriterion(questionId, criterionId, { score });
  }

  onCriterionNote(questionId: string, criterionId: string, event: Event): void {
    this.patchCriterion(questionId, criterionId, {
      note: (event.target as HTMLInputElement).value,
    });
  }

  overallNoteFor(questionId: string): string {
    return this.rubricNotes()[questionId] ?? '';
  }

  onOverallNote(questionId: string, event: Event): void {
    const value = (event.target as HTMLTextAreaElement).value;
    this.rubricNotes.update((notes) => ({ ...notes, [questionId]: value }));
  }

  private patchCriterion(
    questionId: string,
    criterionId: string,
    patch: Partial<CriterionDraft>,
  ): void {
    this.rubricDrafts.update((drafts) => ({
      ...drafts,
      [questionId]: {
        ...drafts[questionId],
        [criterionId]: { ...this.criterionDraft(questionId, criterionId), ...patch },
      },
    }));
  }

  rubricComplete(question: QuestionEvidenceView): boolean {
    if (!question.rubric) {
      return false;
    }
    return question.rubric.every((criterion) => {
      const draft = this.criterionDraft(question.questionId, criterion.id);
      return draft.score !== null && draft.score >= 0 && draft.score <= criterion.maxScore;
    });
  }

  submitRubric(question: QuestionEvidenceView): void {
    const orgId = this.orgContext.orgId();
    if (!orgId || !this.applicationId || !question.rubric || this.busy()) {
      return;
    }
    this.busy.set('rubric');
    this.actionError.set(null);
    const criteria = question.rubric.map((criterion) => {
      const draft = this.criterionDraft(question.questionId, criterion.id);
      return {
        id: criterion.id,
        score: draft.score ?? 0,
        note: draft.note.trim() || null,
      };
    });
    const overallNote = (this.rubricNotes()[question.questionId] ?? '').trim() || null;
    this.scoringApi
      .submitManualEvaluation(orgId, this.applicationId, question.questionId, {
        criteria,
        overallNote,
      })
      .subscribe({
        next: () => {
          // The evaluation only affects the score through recalculation —
          // refresh the evidence so the saved review is visible.
          this.busy.set(null);
          this.loadEvidence();
        },
        error: (response: unknown) => {
          this.busy.set(null);
          this.actionError.set(this.actionErrorMessage(response));
        },
      });
  }

  // ------------------------------------------------------------------
  // Presentation helpers
  // ------------------------------------------------------------------

  overrideVerdictChanged(event: Event): void {
    this.overrideVerdict.set((event.target as HTMLSelectElement).value as Verdict);
  }

  overrideReasonChanged(event: Event): void {
    this.overrideReason.set((event.target as HTMLTextAreaElement).value);
  }

  penaltyReasonChanged(event: Event): void {
    this.penaltyReason.set((event.target as HTMLInputElement).value);
  }

  penaltyPointsChanged(event: Event): void {
    this.penaltyPoints.set((event.target as HTMLInputElement).value);
  }

  /** Width (0–100) of a percent progress bar. */
  barWidth(percent: number | null): number {
    if (percent === null) {
      return 0;
    }
    return Math.max(0, Math.min(100, percent));
  }

  /** Answer payload preview lines for the evidence panel. */
  answerPreview(question: QuestionEvidenceView): string[] {
    const payload = question.answer?.payload;
    if (!payload) {
      return [];
    }
    if (Array.isArray(payload['selectedOptionIds'])) {
      const options = new Map(
        (question.qcmOptions ?? []).map((option) => [option.id, option.text]),
      );
      return (payload['selectedOptionIds'] as string[]).map(
        (id) => options.get(id) ?? `Option ${id}`,
      );
    }
    if (typeof payload['text'] === 'string') {
      return [payload['text'] as string];
    }
    if (typeof payload['code'] === 'string') {
      return [payload['code'] as string];
    }
    return [];
  }

  isCodeAnswer(question: QuestionEvidenceView): boolean {
    return typeof question.answer?.payload?.['code'] === 'string';
  }

  detailEntries(question: QuestionEvidenceView): { key: string; value: string }[] {
    return Object.entries(question.detail ?? {})
      .filter(([, value]) => typeof value !== 'object' || value === null)
      .map(([key, value]) => ({ key, value: String(value) }));
  }
}
