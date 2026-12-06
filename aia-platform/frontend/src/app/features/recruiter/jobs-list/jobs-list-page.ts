import { ChangeDetectionStrategy, Component, OnInit, computed, inject, signal } from '@angular/core';
import { Router } from '@angular/router';
import { FormsModule } from '@angular/forms';
import { Subject, debounceTime, distinctUntilChanged } from 'rxjs';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { DatePipe } from '@angular/common';
import { OrgContextService } from '../../../core/tenancy/org-context.service';
import { JobsApiService } from '../data/jobs.api';
import { ApplicationsApiService } from '../data/applications.api';
import {
  JOB_STATUS_LABELS,
  JobListQuery,
  JobStatus,
  JobSummary,
  PageResponse,
} from '../data/job.models';

/**
 * Recruiter jobs list: paginated, searchable, filterable — the entry point
 * of the recruiter portal.
 */
@Component({
  selector: 'aia-jobs-list-page',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [FormsModule, DatePipe],
  templateUrl: './jobs-list-page.html',
  styleUrl: './jobs-list-page.scss',
})
export class JobsListPage implements OnInit {
  private readonly jobsApi = inject(JobsApiService);
  private readonly applicationsApi = inject(ApplicationsApiService);
  private readonly orgContext = inject(OrgContextService);
  private readonly router = inject(Router);

  private readonly searchInput$ = new Subject<string>();

  readonly statusLabels = JOB_STATUS_LABELS;
  readonly statusOptions: JobStatus[] = ['DRAFT', 'OPEN', 'PAUSED', 'CLOSED'];

  readonly loading = signal(true);
  readonly error = signal<string | null>(null);
  readonly page = signal<PageResponse<JobSummary> | null>(null);
  /** Real application counts per job id; null until loaded (renders "—"). */
  readonly candidateCounts = signal<Record<string, number> | null>(null);

  // Query state
  readonly search = signal('');
  readonly statusFilter = signal<JobStatus | ''>('');
  readonly showArchived = signal(false);
  readonly pageIndex = signal(0);
  readonly sort = signal<'createdAt' | 'title' | 'updatedAt'>('createdAt');
  readonly direction = signal<'asc' | 'desc'>('desc');

  readonly isEmpty = computed(() => !this.loading() && (this.page()?.items.length ?? 0) === 0);
  readonly isFiltered = computed(
    () => this.search() !== '' || this.statusFilter() !== '' || this.showArchived(),
  );

  constructor() {
    this.searchInput$
      .pipe(debounceTime(250), distinctUntilChanged(), takeUntilDestroyed())
      .subscribe((term) => {
        this.search.set(term);
        this.pageIndex.set(0);
        this.load();
      });
  }

  ngOnInit(): void {
    this.load();
  }

  load(): void {
    const orgId = this.orgContext.orgId();
    if (!orgId) {
      this.error.set('No active organization.');
      this.loading.set(false);
      return;
    }
    this.loading.set(true);
    this.error.set(null);
    const query: JobListQuery = {
      page: this.pageIndex(),
      size: 15,
      sort: this.sort(),
      direction: this.direction(),
      archived: this.showArchived(),
    };
    if (this.statusFilter()) {
      query.status = this.statusFilter() as JobStatus;
    }
    if (this.search()) {
      query.q = this.search();
    }
    this.jobsApi.list(orgId, query).subscribe({
      next: (page) => {
        this.page.set(page);
        this.loading.set(false);
        this.loadCandidateCounts(orgId, page.items);
      },
      error: () => {
        this.error.set('The job list could not be loaded.');
        this.loading.set(false);
      },
    });
  }

  /** Real counts arrive separately; jobs without applications count 0. */
  private loadCandidateCounts(orgId: string, jobs: JobSummary[]): void {
    this.candidateCounts.set(null);
    if (jobs.length === 0) {
      this.candidateCounts.set({});
      return;
    }
    this.applicationsApi.counts(orgId, jobs.map((job) => job.id)).subscribe({
      next: (counts) => {
        const byJob: Record<string, number> = {};
        for (const job of jobs) {
          byJob[job.id] = 0;
        }
        for (const entry of counts) {
          byJob[entry.jobId] = entry.count;
        }
        this.candidateCounts.set(byJob);
      },
      // Counts are an enrichment — the list stays usable ("—") on failure.
      error: () => this.candidateCounts.set(null),
    });
  }

  onSearchInput(term: string): void {
    this.searchInput$.next(term);
  }

  onStatusFilter(value: string): void {
    this.statusFilter.set(value as JobStatus | '');
    this.pageIndex.set(0);
    this.load();
  }

  toggleArchived(): void {
    this.showArchived.update((value) => !value);
    this.pageIndex.set(0);
    this.load();
  }

  sortBy(column: 'createdAt' | 'title' | 'updatedAt'): void {
    if (this.sort() === column) {
      this.direction.update((direction) => (direction === 'asc' ? 'desc' : 'asc'));
    } else {
      this.sort.set(column);
      this.direction.set(column === 'title' ? 'asc' : 'desc');
    }
    this.load();
  }

  goToPage(index: number): void {
    this.pageIndex.set(index);
    this.load();
  }

  openJob(job: JobSummary): void {
    void this.router.navigate(['/recruiter/jobs', job.id]);
  }

  newJob(): void {
    void this.router.navigate(['/recruiter/jobs/new']);
  }
}
