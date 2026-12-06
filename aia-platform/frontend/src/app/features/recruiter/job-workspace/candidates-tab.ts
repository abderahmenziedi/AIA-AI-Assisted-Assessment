import {
  ChangeDetectionStrategy,
  Component,
  computed,
  effect,
  inject,
  signal,
} from '@angular/core';
import { DatePipe, DecimalPipe } from '@angular/common';
import { FormsModule, ReactiveFormsModule, NonNullableFormBuilder, Validators } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { Subject, debounceTime, distinctUntilChanged } from 'rxjs';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { isApiError } from '../../../core/http/api-error.model';
import { NotificationService } from '../../../core/services/notification.service';
import { OrgContextService } from '../../../core/tenancy/org-context.service';
import { PageResponse } from '../data/job.models';
import { ApplicationsApiService } from '../data/applications.api';
import {
  APPLICATION_STATUS_BADGES,
  APPLICATION_STATUS_LABELS,
  ApplicationStatus,
  ApplicationView,
} from '../data/candidate.models';
import { VERDICT_BADGES, VERDICT_LABELS } from '../data/scoring.models';
import { WorkspaceApiService } from '../data/workspace.api';
import {
  ASSESSMENT_STATUS_LABELS,
  ApplicationRowView,
  DECISION_BADGES,
  DECISION_LABELS,
  DecisionType,
  JobApplicationMetrics,
  SCORE_STATE_LABELS,
  WorkspaceListQuery,
  WorkspaceListSort,
} from '../data/workspace.models';
import { InvitationPanel } from '../candidates/invitation-panel';
import { JobWorkspaceStore } from './job-workspace.store';

/** One selectable sort preset (maps to server-side sort + direction). */
interface SortOption {
  value: string;
  label: string;
  sort: WorkspaceListSort;
  direction: 'asc' | 'desc';
}

/**
 * Job workspace — Applications area (P10). The enriched, server-side
 * filtered and sorted list: candidate, stage, assessment, current score,
 * evaluation state and current decision, plus honest job metrics. Row
 * click opens the candidate workspace; "Manage" keeps the invitation
 * flow (the full application record is fetched lazily on expand).
 */
@Component({
  selector: 'aia-job-candidates-tab',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [DatePipe, DecimalPipe, FormsModule, ReactiveFormsModule, RouterLink, InvitationPanel],
  templateUrl: './candidates-tab.html',
  styleUrl: './candidates-tab.scss',
})
export class JobCandidatesTab {
  private readonly applicationsApi = inject(ApplicationsApiService);
  private readonly workspaceApi = inject(WorkspaceApiService);
  private readonly orgContext = inject(OrgContextService);
  private readonly notifications = inject(NotificationService);
  private readonly formBuilder = inject(NonNullableFormBuilder);
  readonly store = inject(JobWorkspaceStore);

  private readonly searchInput$ = new Subject<string>();

  readonly statusLabels = APPLICATION_STATUS_LABELS;
  readonly statusBadges = APPLICATION_STATUS_BADGES;
  readonly assessmentLabels = ASSESSMENT_STATUS_LABELS;
  readonly stateLabels = SCORE_STATE_LABELS;
  readonly verdictLabels = VERDICT_LABELS;
  readonly verdictBadges = VERDICT_BADGES;
  readonly decisionLabels = DECISION_LABELS;
  readonly decisionBadges = DECISION_BADGES;

  readonly statusOptions: ApplicationStatus[] = ['APPLIED', 'INVITED', 'ACCEPTED', 'WITHDRAWN'];
  readonly assessmentOptions: { value: string; label: string }[] = [
    { value: 'NONE', label: 'No assessment' },
    { value: 'READY', label: 'Ready to start' },
    { value: 'IN_PROGRESS', label: 'In progress' },
    { value: 'COMPLETED', label: 'Completed' },
    { value: 'EXPIRED', label: 'Expired' },
  ];
  readonly decisionOptions: { value: string; label: string }[] = [
    { value: 'NONE', label: 'No decision' },
    { value: 'HIRE', label: 'Hire' },
    { value: 'MAYBE', label: 'Maybe' },
    { value: 'NO_HIRE', label: 'No hire' },
  ];
  readonly sortOptions: SortOption[] = [
    { value: 'recent', label: 'Most recent', sort: 'createdAt', direction: 'desc' },
    { value: 'scoreDesc', label: 'Highest score', sort: 'score', direction: 'desc' },
    { value: 'scoreAsc', label: 'Lowest score', sort: 'score', direction: 'asc' },
    { value: 'activity', label: 'Recent activity', sort: 'lastActivity', direction: 'desc' },
    { value: 'completed', label: 'Recently completed', sort: 'completedAt', direction: 'desc' },
    { value: 'review', label: 'Manual review first', sort: 'reviewFirst', direction: 'asc' },
    { value: 'name', label: 'Candidate name', sort: 'candidateName', direction: 'asc' },
  ];

  readonly loading = signal(true);
  readonly error = signal<string | null>(null);
  readonly page = signal<PageResponse<ApplicationRowView> | null>(null);
  readonly metrics = signal<JobApplicationMetrics | null>(null);

  readonly search = signal('');
  readonly statusFilter = signal<ApplicationStatus | ''>('');
  readonly assessmentFilter = signal('');
  readonly decisionFilter = signal('');
  readonly needsReview = signal(false);
  readonly sortKey = signal('recent');
  readonly pageIndex = signal(0);

  readonly addOpen = signal(false);
  readonly adding = signal(false);
  readonly addError = signal<string | null>(null);

  /** Application id whose invitation/actions row is expanded. */
  readonly expandedId = signal<string | null>(null);
  /** Full application record of the expanded row (lazy, for invitations). */
  readonly expandedApplication = signal<ApplicationView | null>(null);
  readonly statusBusy = signal(false);
  readonly confirmingWithdraw = signal<string | null>(null);

  readonly addForm = this.formBuilder.group({
    fullName: ['', [Validators.required, Validators.maxLength(160)]],
    email: ['', [Validators.required, Validators.email, Validators.maxLength(320)]],
    phone: ['', [Validators.maxLength(40)]],
  });

  readonly isEmpty = computed(() => !this.loading() && (this.page()?.items.length ?? 0) === 0);
  readonly isFiltered = computed(
    () =>
      this.search() !== '' ||
      this.statusFilter() !== '' ||
      this.assessmentFilter() !== '' ||
      this.decisionFilter() !== '' ||
      this.needsReview(),
  );

  private jobId: string | null = null;

  constructor() {
    this.searchInput$
      .pipe(debounceTime(250), distinctUntilChanged(), takeUntilDestroyed())
      .subscribe((term) => {
        this.search.set(term);
        this.pageIndex.set(0);
        this.load();
      });

    // The workspace shell fetches the job; list as soon as its id is known.
    effect(() => {
      const job = this.store.job();
      if (job && this.jobId !== job.id) {
        this.jobId = job.id;
        this.load();
        this.loadMetrics();
      } else if (!job && this.store.error()) {
        this.loading.set(false);
      }
    });
  }

  load(): void {
    const orgId = this.orgContext.orgId();
    if (!orgId || !this.jobId) {
      this.loading.set(false);
      return;
    }
    this.loading.set(true);
    this.error.set(null);
    const preset =
      this.sortOptions.find((option) => option.value === this.sortKey()) ?? this.sortOptions[0];
    const query: WorkspaceListQuery = {
      page: this.pageIndex(),
      size: 15,
      sort: preset.sort,
      direction: preset.direction,
    };
    if (this.statusFilter()) query.status = this.statusFilter() as ApplicationStatus;
    if (this.assessmentFilter()) {
      query.assessment = this.assessmentFilter() as WorkspaceListQuery['assessment'];
    }
    if (this.decisionFilter()) {
      query.decision = this.decisionFilter() as 'NONE' | DecisionType;
    }
    if (this.needsReview()) query.needsReview = true;
    if (this.search()) query.q = this.search();
    this.workspaceApi.list(orgId, this.jobId, query).subscribe({
      next: (page) => {
        this.page.set(page);
        this.loading.set(false);
      },
      error: () => {
        this.error.set('The candidate list could not be loaded.');
        this.loading.set(false);
      },
    });
  }

  loadMetrics(): void {
    const orgId = this.orgContext.orgId();
    if (!orgId || !this.jobId) {
      return;
    }
    this.workspaceApi.metrics(orgId, this.jobId).subscribe({
      next: (metrics) => this.metrics.set(metrics),
      error: () => undefined,
    });
  }

  /** Reload keeping the expanded row (invitation panel emits after changes). */
  reload(): void {
    this.load();
    this.loadMetrics();
    const expandedId = this.expandedId();
    if (expandedId) {
      this.fetchExpanded(expandedId);
    }
  }

  onSearchInput(term: string): void {
    this.searchInput$.next(term);
  }

  onStatusFilter(value: string): void {
    this.statusFilter.set(value as ApplicationStatus | '');
    this.resetAndLoad();
  }

  onAssessmentFilter(value: string): void {
    this.assessmentFilter.set(value);
    this.resetAndLoad();
  }

  onDecisionFilter(value: string): void {
    this.decisionFilter.set(value);
    this.resetAndLoad();
  }

  onNeedsReview(checked: boolean): void {
    this.needsReview.set(checked);
    this.resetAndLoad();
  }

  onSort(value: string): void {
    this.sortKey.set(value);
    this.resetAndLoad();
  }

  private resetAndLoad(): void {
    this.pageIndex.set(0);
    this.load();
  }

  goToPage(index: number): void {
    this.pageIndex.set(index);
    this.load();
  }

  toggleAdd(): void {
    this.addOpen.update((open) => !open);
    this.addError.set(null);
    if (!this.addOpen()) {
      this.addForm.reset();
    }
  }

  submitAdd(): void {
    if (this.addForm.invalid) {
      this.addForm.markAllAsTouched();
      return;
    }
    const orgId = this.orgContext.orgId();
    if (!orgId || !this.jobId || this.adding()) {
      return;
    }
    this.adding.set(true);
    this.addError.set(null);
    const value = this.addForm.getRawValue();
    this.applicationsApi
      .create(orgId, this.jobId, {
        fullName: value.fullName.trim(),
        email: value.email.trim(),
        phone: value.phone.trim() || null,
      })
      .subscribe({
        next: (application) => {
          this.adding.set(false);
          this.addOpen.set(false);
          this.addForm.reset();
          this.notifications.notify(
            'success',
            `${application.candidate.fullName} was added to this job.`,
          );
          this.pageIndex.set(0);
          this.expandedId.set(application.id);
          this.expandedApplication.set(application);
          this.load();
          this.loadMetrics();
        },
        error: (error: unknown) => {
          this.adding.set(false);
          this.addError.set(
            isApiError(error) ? error.message : 'The candidate could not be added.',
          );
        },
      });
  }

  toggleExpanded(applicationId: string): void {
    const next = this.expandedId() === applicationId ? null : applicationId;
    this.expandedId.set(next);
    this.expandedApplication.set(null);
    this.confirmingWithdraw.set(null);
    if (next) {
      this.fetchExpanded(next);
    }
  }

  private fetchExpanded(applicationId: string): void {
    const orgId = this.orgContext.orgId();
    if (!orgId) {
      return;
    }
    this.applicationsApi.get(orgId, applicationId).subscribe({
      next: (application) => {
        if (this.expandedId() === application.id) {
          this.expandedApplication.set(application);
        }
      },
      error: () => undefined,
    });
  }

  withdraw(application: ApplicationView): void {
    this.changeStatus(application, 'WITHDRAWN', 'Application withdrawn.');
  }

  reopen(application: ApplicationView): void {
    this.changeStatus(application, 'APPLIED', 'Application reopened.');
  }

  private changeStatus(
    application: ApplicationView,
    status: ApplicationStatus,
    successMessage: string,
  ): void {
    const orgId = this.orgContext.orgId();
    if (!orgId || this.statusBusy()) {
      return;
    }
    this.statusBusy.set(true);
    this.applicationsApi.changeStatus(orgId, application.id, status).subscribe({
      next: () => {
        this.statusBusy.set(false);
        this.confirmingWithdraw.set(null);
        this.notifications.notify('success', successMessage);
        this.reload();
      },
      error: (error: unknown) => {
        this.statusBusy.set(false);
        this.confirmingWithdraw.set(null);
        this.notifications.notify(
          'error',
          isApiError(error) ? error.message : 'The status change failed.',
        );
      },
    });
  }
}
