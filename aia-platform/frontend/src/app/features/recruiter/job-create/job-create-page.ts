import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { Router, RouterLink } from '@angular/router';
import { HttpErrorResponse } from '@angular/common/http';
import { OrgContextService } from '../../../core/tenancy/org-context.service';
import { JobsApiService } from '../data/jobs.api';
import { JobInput } from '../data/job.models';
import { JobForm } from '../job-form/job-form';

/** "New job" page: create in DRAFT, then continue in the job workspace. */
@Component({
  selector: 'aia-job-create-page',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [JobForm, RouterLink],
  template: `
    <div class="rc-page rc-page--narrow">
      <header class="rc-page__header">
        <div>
          <a routerLink="/recruiter/jobs" class="job-create__back">← Jobs</a>
          <h1 class="rc-page__title">New job</h1>
          <p class="rc-page__subtitle">
            The job starts as a draft — open it when the pipeline is ready.
          </p>
        </div>
      </header>
      <div class="rc-panel job-create__panel">
        <aia-job-form
          submitLabel="Create job"
          [busy]="busy()"
          [serverError]="error()"
          (save)="create($event)"
        />
      </div>
    </div>
  `,
  styleUrl: './job-create-page.scss',
})
export class JobCreatePage {
  private readonly jobsApi = inject(JobsApiService);
  private readonly orgContext = inject(OrgContextService);
  private readonly router = inject(Router);

  readonly busy = signal(false);
  readonly error = signal<string | null>(null);

  create(input: JobInput): void {
    const orgId = this.orgContext.orgId();
    if (!orgId) {
      this.error.set('No active organization.');
      return;
    }
    this.busy.set(true);
    this.error.set(null);
    this.jobsApi.create(orgId, input).subscribe({
      next: (job) => {
        void this.router.navigate(['/recruiter/jobs', job.id]);
      },
      error: (response: HttpErrorResponse) => {
        this.busy.set(false);
        this.error.set(
          response.status === 422
            ? 'Some fields are invalid. Please review the form.'
            : 'The job could not be created. Please try again.',
        );
      },
    });
  }
}
