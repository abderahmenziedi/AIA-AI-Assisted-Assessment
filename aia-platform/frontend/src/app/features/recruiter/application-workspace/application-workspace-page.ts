import {
  ChangeDetectionStrategy,
  Component,
  OnInit,
  ViewChild,
  computed,
  inject,
  signal,
} from '@angular/core';
import { DatePipe, DecimalPipe } from '@angular/common';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { LiveInterviewApiService } from '../data/live-interview.api';
import { OrgContextService } from '../../../core/tenancy/org-context.service';
import { NotificationService } from '../../../core/services/notification.service';
import { ApiError, isApiError } from '../../../core/http/api-error.model';
import {
  APPLICATION_STATUS_BADGES,
  APPLICATION_STATUS_LABELS,
  ApplicationStatus,
} from '../data/candidate.models';
import { VERDICT_BADGES, VERDICT_LABELS } from '../data/scoring.models';
import {
  ASSESSMENT_STATUS_LABELS,
  DECISION_BADGES,
  DECISION_LABELS,
  SCORE_STATE_BADGES,
  SCORE_STATE_LABELS,
} from '../data/workspace.models';
import { AiSummaryCard } from './ai-summary-card';
import { ApplicationTimeline } from './application-timeline';
import { ApplicationWorkspaceStore } from './application-workspace.store';
import { DecisionPanel } from './decision-panel';
import { EvidenceExplorer } from './evidence-explorer';
import { IntegrityCard } from './integrity-card';
import { RecruiterNotes } from './recruiter-notes';

/** Allowed application status transitions (mirror of the backend map). */
const STATUS_TRANSITIONS: Record<ApplicationStatus, ApplicationStatus[]> = {
  APPLIED: ['WITHDRAWN'],
  INVITED: ['APPLIED', 'WITHDRAWN'],
  ACCEPTED: ['WITHDRAWN'],
  WITHDRAWN: ['APPLIED'],
};

/**
 * The candidate workspace (P10) — the canonical recruiter view of one
 * application. Header, summary, pipeline progress, skills, evidence,
 * review (notes + decision) and activity, all composed from existing
 * P3–P9 records. Less noise, more signal: every score has evidence and
 * every decision has context.
 */
@Component({
  selector: 'aia-application-workspace-page',
  changeDetection: ChangeDetectionStrategy.OnPush,
  providers: [ApplicationWorkspaceStore],
  imports: [
    DatePipe,
    DecimalPipe,
    RouterLink,
    AiSummaryCard,
    ApplicationTimeline,
    DecisionPanel,
    EvidenceExplorer,
    IntegrityCard,
    RecruiterNotes,
  ],
  templateUrl: './application-workspace-page.html',
  styleUrl: './application-workspace-page.scss',
})
export class ApplicationWorkspacePage implements OnInit {
  private readonly route = inject(ActivatedRoute);
  private readonly router = inject(Router);
  private readonly liveApi = inject(LiveInterviewApiService);
  private readonly orgContext = inject(OrgContextService);
  private readonly notification = inject(NotificationService);
  readonly store = inject(ApplicationWorkspaceStore);

  /** True while the live-interview request is in flight (prevents double creation). */
  readonly schedulingLive = signal(false);

  readonly canScheduleLiveInterview = computed(
    () => this.store.workspace()?.status === 'ACCEPTED',
  );

  /**
   * Opens the room that already exists for this application (409 case), so a
   * repeated click lands the recruiter in the room instead of an error.
   */
  private openExistingLiveRoom(
    orgId: string,
    applicationId: string,
    fallbackMessage = 'A live interview already exists for this application.',
  ): void {
    this.liveApi.listActive(orgId).subscribe({
      next: (rooms) => {
        const room = rooms.find((summary) => summary.applicationId === applicationId);
        if (room) {
          void this.router.navigate(['/recruiter/interviews', room.id, 'live']);
          return;
        }
        this.notification.notify('warning', fallbackMessage);
      },
      error: () => this.notification.notify('error', 'Could not open the existing live interview.'),
    });
  }

  /**
   * Creates the live interview for this application and opens its room.
   * The backend allows one active interview per application, so a second
   * click is answered with a conflict that we surface as a message.
   */
  scheduleLiveInterview(): void {
    const orgId = this.orgContext.orgId();
    const applicationId = this.route.snapshot.paramMap.get('applicationId');
    if (!orgId || !applicationId || this.schedulingLive()) return;

    this.schedulingLive.set(true);
    this.liveApi
      .create(orgId, { applicationId, durationMinutes: 60 })
      .subscribe({
        next: (interview) => {
          this.schedulingLive.set(false);
          this.notification.notify('success', 'Live interview scheduled. Open the lobby when ready.');
          void this.router.navigate(['/recruiter/interviews', interview.id, 'live']);
        },
        error: (error: ApiError) => {
          this.schedulingLive.set(false);
          if (error?.status === 409) {
            this.openExistingLiveRoom(
              orgId,
              applicationId,
              isApiError(error) ? error.message : undefined,
            );
            return;
          }
          this.notification.notify(
            'error',
            isApiError(error) ? error.message : 'Could not schedule the live interview.',
          );
        },
      });
  }

  readonly statusLabels = APPLICATION_STATUS_LABELS;
  readonly statusBadges = APPLICATION_STATUS_BADGES;
  readonly assessmentLabels = ASSESSMENT_STATUS_LABELS;
  readonly verdictLabels = VERDICT_LABELS;
  readonly verdictBadges = VERDICT_BADGES;
  readonly decisionLabels = DECISION_LABELS;
  readonly decisionBadges = DECISION_BADGES;
  readonly stateLabels = SCORE_STATE_LABELS;
  readonly stateBadges = SCORE_STATE_BADGES;

  readonly moveOpen = signal(false);

  @ViewChild(RecruiterNotes) notesPanel?: RecruiterNotes;
  @ViewChild(EvidenceExplorer) evidenceExplorer?: EvidenceExplorer;

  readonly moveTargets = computed<ApplicationStatus[]>(() => {
    const status = this.store.workspace()?.status;
    return status ? STATUS_TRANSITIONS[status] : [];
  });

  /** Current pipeline stage label: the active step, else a status word. */
  readonly currentStage = computed<string>(() => {
    const workspace = this.store.workspace();
    if (!workspace) {
      return '';
    }
    const steps = workspace.assessment?.steps ?? [];
    const active = steps.find(
      (step) => step.status === 'IN_PROGRESS' || step.status === 'AVAILABLE',
    );
    if (active) {
      return active.title;
    }
    if (workspace.assessment?.status === 'COMPLETED') {
      return 'Assessment completed';
    }
    if (workspace.assessment?.status === 'EXPIRED') {
      return 'Assessment expired';
    }
    return this.statusLabels[workspace.status];
  });

  ngOnInit(): void {
    const applicationId = this.route.snapshot.paramMap.get('applicationId');
    if (applicationId) {
      this.store.load(applicationId);
    }
  }

  reload(): void {
    const applicationId = this.route.snapshot.paramMap.get('applicationId');
    if (applicationId) {
      this.store.load(applicationId);
    }
  }

  move(status: ApplicationStatus): void {
    this.moveOpen.set(false);
    this.store.changeStatus(status);
  }

  focusNotes(): void {
    document.getElementById('ws-review')?.scrollIntoView({ block: 'start' });
    this.notesPanel?.focusComposer();
  }

  openSkill(name: string): void {
    this.evidenceExplorer?.store.loadEvidence();
    if (this.evidenceExplorer && this.evidenceExplorer.skillFilter() !== name) {
      this.evidenceExplorer.toggleSkill(name);
    }
    document.getElementById('ws-evidence')?.scrollIntoView({ block: 'start' });
  }

  barWidth(percent: number | null): number {
    return percent === null ? 0 : Math.max(0, Math.min(100, percent));
  }

  stepLabel(status: string): string {
    switch (status) {
      case 'LOCKED':
        return 'Locked';
      case 'AVAILABLE':
        return 'Available';
      case 'IN_PROGRESS':
        return 'In progress';
      case 'COMPLETED':
        return 'Completed';
      case 'EXPIRED':
        return 'Expired';
      default:
        return status;
    }
  }
}
