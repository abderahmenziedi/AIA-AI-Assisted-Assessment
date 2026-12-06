import { Injectable, computed, inject, signal } from '@angular/core';
import { isApiError } from '../../../core/http/api-error.model';
import { OrgContextService } from '../../../core/tenancy/org-context.service';
import { JobsApiService } from '../data/jobs.api';
import { Job, JobStatus } from '../data/job.models';

/**
 * Shared state of one job workspace (provided at the workspace route, so
 * all tabs see the same job without refetching).
 */
@Injectable()
export class JobWorkspaceStore {
  private readonly jobsApi = inject(JobsApiService);
  private readonly orgContext = inject(OrgContextService);

  readonly job = signal<Job | null>(null);
  readonly loading = signal(true);
  readonly error = signal<string | null>(null);
  readonly mutating = signal(false);

  readonly orgId = computed(() => this.orgContext.orgId());

  load(jobId: string): void {
    const orgId = this.orgContext.orgId();
    if (!orgId) {
      this.error.set('No active organization.');
      this.loading.set(false);
      return;
    }
    this.loading.set(true);
    this.error.set(null);
    this.jobsApi.get(orgId, jobId).subscribe({
      next: (job) => {
        this.job.set(job);
        this.loading.set(false);
      },
      error: (response) => {
        this.error.set(
          response?.status === 404
            ? 'This job does not exist in your organization.'
            : 'The job could not be loaded.',
        );
        this.loading.set(false);
      },
    });
  }

  changeStatus(status: JobStatus, onError: (message: string) => void): void {
    this.mutate((orgId, jobId) => this.jobsApi.changeStatus(orgId, jobId, status), onError);
  }

  archive(onError: (message: string) => void): void {
    this.mutate((orgId, jobId) => this.jobsApi.archive(orgId, jobId), onError);
  }

  restore(onError: (message: string) => void): void {
    this.mutate((orgId, jobId) => this.jobsApi.restore(orgId, jobId), onError);
  }

  /** Applies a fresh job returned by any mutation (e.g. content update). */
  apply(job: Job): void {
    this.job.set(job);
  }

  private mutate(
    call: (orgId: string, jobId: string) => ReturnType<JobsApiService['archive']>,
    onError: (message: string) => void,
  ): void {
    const orgId = this.orgContext.orgId();
    const job = this.job();
    if (!orgId || !job || this.mutating()) {
      return;
    }
    this.mutating.set(true);
    call(orgId, job.id).subscribe({
      next: (updated) => {
        this.job.set(updated);
        this.mutating.set(false);
      },
      error: (error: unknown) => {
        this.mutating.set(false);
        onError(
          isApiError(error) ? error.message : 'The action failed. Reload the page and try again.',
        );
      },
    });
  }
}
