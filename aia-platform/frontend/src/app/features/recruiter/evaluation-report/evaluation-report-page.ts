import { ChangeDetectionStrategy, Component, OnInit, inject, signal } from '@angular/core';
import { DatePipe, DecimalPipe } from '@angular/common';
import { ActivatedRoute, RouterLink } from '@angular/router';
import { forkJoin, of } from 'rxjs';
import { catchError } from 'rxjs/operators';
import { isApiError } from '../../../core/http/api-error.model';
import { OrgContextService } from '../../../core/tenancy/org-context.service';
import { AiApiService } from '../data/ai.api';
import { AiSummaryView } from '../data/ai.models';
import { ScoringApiService } from '../data/scoring.api';
import {
  QUESTION_SCORE_STATUS_LABELS,
  ScoreView,
  VERDICT_LABELS,
  Verdict,
} from '../data/scoring.models';
import { WorkspaceApiService } from '../data/workspace.api';
import {
  DECISION_LABELS,
  DecisionView,
  SCORE_STATE_LABELS,
  WorkspaceView,
} from '../data/workspace.models';

/**
 * Printable per-candidate evaluation report (P14). A chrome-free,
 * print-optimized composition of the existing workspace, scoring and AI
 * endpoints — nothing is recomputed or invented here. The report is
 * advisory: it restates the deterministic evaluation for sharing or
 * archiving (Print / Save as PDF via the browser).
 */
@Component({
  selector: 'aia-evaluation-report-page',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [DatePipe, DecimalPipe, RouterLink],
  templateUrl: './evaluation-report-page.html',
  styleUrl: './evaluation-report-page.scss',
})
export class EvaluationReportPage implements OnInit {
  private readonly route = inject(ActivatedRoute);
  private readonly orgContext = inject(OrgContextService);
  private readonly workspaceApi = inject(WorkspaceApiService);
  private readonly scoringApi = inject(ScoringApiService);
  private readonly aiApi = inject(AiApiService);

  readonly verdictLabels = VERDICT_LABELS;
  readonly stateLabels = SCORE_STATE_LABELS;
  readonly questionStatusLabels = QUESTION_SCORE_STATUS_LABELS;
  readonly decisionLabels = DECISION_LABELS;

  readonly loading = signal(true);
  readonly error = signal<string | null>(null);
  readonly workspace = signal<WorkspaceView | null>(null);
  readonly score = signal<ScoreView | null>(null);
  readonly decisions = signal<DecisionView[]>([]);
  readonly aiSummary = signal<AiSummaryView | null>(null);
  readonly generatedAt = signal<Date>(new Date());

  private applicationId: string | null = null;

  /** Effective verdict: a recruiter override supersedes the computed one. */
  effectiveVerdict(score: ScoreView): Verdict | null {
    return score.override?.verdict ?? score.verdict;
  }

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
    const applicationId = this.applicationId;
    this.loading.set(true);
    this.error.set(null);
    forkJoin({
      workspace: this.workspaceApi.workspace(orgId, applicationId),
      // The score endpoint 404s before any evaluation — a legitimate state.
      score: this.scoringApi.getScore(orgId, applicationId).pipe(catchError(() => of(null))),
      decisions: this.workspaceApi.decisions(orgId, applicationId).pipe(catchError(() => of([]))),
    }).subscribe({
      next: ({ workspace, score, decisions }) => {
        this.workspace.set(workspace);
        this.score.set(score);
        this.decisions.set(decisions);
        this.generatedAt.set(new Date());
        this.loading.set(false);
        this.loadAiSummary(orgId, applicationId, score);
      },
      error: (response: unknown) => {
        this.error.set(
          isApiError(response) && response.status === 404
            ? 'This application does not exist in your organization.'
            : 'The evaluation report could not be loaded.',
        );
        this.loading.set(false);
      },
    });
  }

  /** AI summary only when the org has the AI layer enabled — always labeled. */
  private loadAiSummary(orgId: string, applicationId: string, score: ScoreView | null): void {
    if (!score || score.state === 'NOT_STARTED') {
      return;
    }
    this.aiApi
      .status(orgId)
      .pipe(
        catchError(() => of(null)),
      )
      .subscribe({
        next: (status) => {
          if (!status?.enabled) {
            return;
          }
          this.aiApi
            .summary(orgId, applicationId)
            .pipe(catchError(() => of(null)))
            .subscribe({
              next: (summary) => this.aiSummary.set(summary),
            });
        },
      });
  }

  print(): void {
    window.print();
  }

  /** One-line score of a question: percent when scored, else its status. */
  questionScore(question: { percent: number | null; status: string }): string {
    return question.percent !== null
      ? `${question.percent}%`
      : (this.questionStatusLabels[
          question.status as keyof typeof this.questionStatusLabels
        ] ?? question.status);
  }
}
