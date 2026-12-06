import { Injectable, computed, inject, signal } from '@angular/core';
import { forkJoin, of } from 'rxjs';
import { OrgContextService } from '../../../core/tenancy/org-context.service';
import { JobSummary } from '../data/job.models';
import { JobsApiService } from '../data/jobs.api';
import { AnalyticsApiService } from './analytics.api';
import {
  ActivityItem,
  AnalyticsFunnel,
  AnalyticsOverview,
  AnalyticsQuery,
  DateRangePreset,
  DecisionAnalytics,
  JobPerformanceRow,
  JobTableSort,
  ScoreAnalytics,
  SkillAnalytics,
} from './analytics.models';

/**
 * State of one analytics surface (dashboard or job analytics tab).
 * Filters (date preset / custom range / job) drive ONE composed reload;
 * every number on screen comes from the documented backend formulas.
 * Provided per page so dashboard and job tab never share stale state.
 */
@Injectable()
export class AnalyticsStore {
  private readonly analyticsApi = inject(AnalyticsApiService);
  private readonly jobsApi = inject(JobsApiService);
  private readonly orgContext = inject(OrgContextService);

  /** Job-scoped mode (job analytics tab): the job is fixed, no job table. */
  private fixedJobId: string | null = null;

  // ------------------------------------------------------------------
  // Filters
  // ------------------------------------------------------------------

  readonly preset = signal<DateRangePreset>('30d');
  readonly customFrom = signal<string | null>(null);
  readonly customTo = signal<string | null>(null);
  /** Job filter of the dashboard; null = all jobs. */
  readonly jobId = signal<string | null>(null);
  readonly jobSort = signal<JobTableSort>('applications');
  readonly jobDirection = signal<'asc' | 'desc'>('desc');

  /** The resolved [from, to] of the active preset (ISO dates). */
  readonly range = computed<{ from: string | null; to: string | null }>(() => {
    const today = isoDate(new Date());
    switch (this.preset()) {
      case 'today':
        return { from: today, to: today };
      case '7d':
        return { from: isoDate(daysAgo(6)), to: today };
      case '30d':
        return { from: isoDate(daysAgo(29)), to: today };
      case '90d':
        return { from: isoDate(daysAgo(89)), to: today };
      case 'year':
        return { from: `${new Date().getFullYear()}-01-01`, to: today };
      case 'custom':
        return { from: this.customFrom(), to: this.customTo() };
    }
  });

  readonly isDefaultFilters = computed(
    () => this.preset() === '30d' && this.jobId() === null,
  );

  // ------------------------------------------------------------------
  // Data
  // ------------------------------------------------------------------

  readonly loading = signal(true);
  readonly error = signal<string | null>(null);
  readonly overview = signal<AnalyticsOverview | null>(null);
  readonly funnel = signal<AnalyticsFunnel | null>(null);
  readonly scores = signal<ScoreAnalytics | null>(null);
  readonly decisions = signal<DecisionAnalytics | null>(null);
  readonly skills = signal<SkillAnalytics | null>(null);
  readonly activity = signal<ActivityItem[]>([]);
  readonly jobTable = signal<JobPerformanceRow[]>([]);
  /** Org jobs powering the dashboard's job filter dropdown. */
  readonly jobOptions = signal<JobSummary[]>([]);

  /** Organization truly empty: no application has EVER existed. */
  readonly emptyOrganization = computed(() => {
    const overview = this.overview();
    return overview !== null && !overview.hasAnyData;
  });

  /** Selected period holds no cohort (but the org has data elsewhere). */
  readonly emptyPeriod = computed(() => {
    const overview = this.overview();
    return overview !== null && overview.hasAnyData && overview.applications === 0;
  });

  // ------------------------------------------------------------------
  // Lifecycle
  // ------------------------------------------------------------------

  /** Dashboard mode; loads the job filter options once. */
  init(): void {
    const orgId = this.orgContext.orgId();
    if (orgId) {
      this.jobsApi
        .list(orgId, { size: 100, sort: 'updatedAt', direction: 'desc' })
        .subscribe({ next: (page) => this.jobOptions.set(page.items), error: () => undefined });
    }
    this.load();
  }

  /** Job analytics tab mode: everything scoped to one job. */
  initForJob(jobId: string): void {
    this.fixedJobId = jobId;
    this.load();
  }

  /** One composed reload of every visible dataset. */
  load(): void {
    const orgId = this.orgContext.orgId();
    if (!orgId) {
      return;
    }
    const query: AnalyticsQuery = {};
    const { from, to } = this.range();
    if (from) query.from = from;
    if (to) query.to = to;
    const jobId = this.fixedJobId ?? this.jobId();
    if (jobId) query.jobId = jobId;

    this.loading.set(true);
    this.error.set(null);
    forkJoin({
      overview: this.analyticsApi.overview(orgId, query),
      funnel: this.analyticsApi.funnel(orgId, query),
      scores: this.analyticsApi.scores(orgId, query),
      decisions: this.analyticsApi.decisions(orgId, query),
      skills: this.analyticsApi.skills(orgId, query),
      activity: this.analyticsApi.activity(orgId, query),
      jobs: this.fixedJobId
        ? of<JobPerformanceRow[]>([])
        : this.analyticsApi.jobs(orgId, query, this.jobSort(), this.jobDirection()),
    }).subscribe({
      next: (data) => {
        this.overview.set(data.overview);
        this.funnel.set(data.funnel);
        this.scores.set(data.scores);
        this.decisions.set(data.decisions);
        this.skills.set(data.skills);
        this.activity.set(data.activity);
        this.jobTable.set(data.jobs);
        this.loading.set(false);
      },
      error: () => {
        this.error.set('Unable to load analytics. Your data is safe — try again.');
        this.loading.set(false);
      },
    });
  }

  // ------------------------------------------------------------------
  // Filter actions
  // ------------------------------------------------------------------

  setPreset(preset: DateRangePreset): void {
    this.preset.set(preset);
    if (preset !== 'custom') {
      this.customFrom.set(null);
      this.customTo.set(null);
      this.load();
    }
  }

  setCustomRange(from: string | null, to: string | null): void {
    this.customFrom.set(from);
    this.customTo.set(to);
    if (from && to && from <= to) {
      this.load();
    }
  }

  setJob(jobId: string | null): void {
    this.jobId.set(jobId);
    this.load();
  }

  sortJobs(sort: JobTableSort): void {
    if (this.jobSort() === sort) {
      this.jobDirection.set(this.jobDirection() === 'desc' ? 'asc' : 'desc');
    } else {
      this.jobSort.set(sort);
      this.jobDirection.set('desc');
    }
    this.reloadJobTable();
  }

  reset(): void {
    this.preset.set('30d');
    this.customFrom.set(null);
    this.customTo.set(null);
    this.jobId.set(null);
    this.jobSort.set('applications');
    this.jobDirection.set('desc');
    this.load();
  }

  /** Sorting only re-fetches the table, not the whole dashboard. */
  private reloadJobTable(): void {
    const orgId = this.orgContext.orgId();
    if (!orgId || this.fixedJobId) {
      return;
    }
    const query: AnalyticsQuery = {};
    const { from, to } = this.range();
    if (from) query.from = from;
    if (to) query.to = to;
    this.analyticsApi
      .jobs(orgId, query, this.jobSort(), this.jobDirection())
      .subscribe({ next: (rows) => this.jobTable.set(rows), error: () => undefined });
  }
}

function isoDate(date: Date): string {
  const year = date.getFullYear();
  const month = String(date.getMonth() + 1).padStart(2, '0');
  const day = String(date.getDate()).padStart(2, '0');
  return `${year}-${month}-${day}`;
}

function daysAgo(days: number): Date {
  const date = new Date();
  date.setDate(date.getDate() - days);
  return date;
}
