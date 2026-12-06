import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { HttpErrorResponse } from '@angular/common/http';
import { NotificationService } from '../../../core/services/notification.service';
import { JobsApiService } from '../data/jobs.api';
import { JobInput } from '../data/job.models';
import { JobForm } from '../job-form/job-form';
import { JobWorkspaceStore } from './job-workspace.store';

/** Job settings: edit content, archive / restore. */
@Component({
  selector: 'aia-job-settings-tab',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [JobForm],
  template: `
    @if (store.job(); as job) {
      @if (job.archived) {
        <div class="rc-notice settings__archived-notice" role="status">
          This job is archived and read-only. Restore it to make changes.
        </div>
      } @else {
        <div class="rc-panel settings__panel">
          <aia-job-form
            [initial]="job"
            submitLabel="Save changes"
            [busy]="saving()"
            [serverError]="error()"
            (save)="save($event)"
          />
        </div>
      }

      <div class="rc-panel settings__danger">
        <div>
          <h2 class="settings__danger-title">
            {{ job.archived ? 'Restore this job' : 'Archive this job' }}
          </h2>
          <p class="settings__danger-text">
            @if (job.archived) {
              The job resumes in its previous status and becomes editable again.
            } @else {
              Archived jobs are read-only and hidden from the default list. Only draft or closed
              jobs can be archived.
            }
          </p>
        </div>
        @if (job.archived) {
          <button
            type="button"
            class="rc-btn"
            id="restore-job"
            [disabled]="store.mutating()"
            (click)="restore()"
          >
            Restore job
          </button>
        } @else {
          @if (confirmingArchive()) {
            <span class="settings__confirm">
              <span>Archive “{{ job.title }}”?</span>
              <button
                type="button"
                class="rc-btn rc-btn--danger"
                id="confirm-archive"
                [disabled]="store.mutating()"
                (click)="archive()"
              >
                Archive
              </button>
              <button type="button" class="rc-btn rc-btn--ghost" (click)="confirmingArchive.set(false)">
                Cancel
              </button>
            </span>
          } @else {
            <button
              type="button"
              class="rc-btn rc-btn--danger"
              id="archive-job"
              (click)="confirmingArchive.set(true)"
            >
              Archive job
            </button>
          }
        }
      </div>
    }
  `,
  styleUrl: './settings-tab.scss',
})
export class JobSettingsTab {
  readonly store = inject(JobWorkspaceStore);
  private readonly jobsApi = inject(JobsApiService);
  private readonly notifications = inject(NotificationService);

  readonly saving = signal(false);
  readonly error = signal<string | null>(null);
  readonly confirmingArchive = signal(false);

  save(input: JobInput): void {
    const orgId = this.store.orgId();
    const job = this.store.job();
    if (!orgId || !job) {
      return;
    }
    this.saving.set(true);
    this.error.set(null);
    this.jobsApi.update(orgId, job.id, input).subscribe({
      next: (updated) => {
        this.store.apply(updated);
        this.saving.set(false);
        this.notifications.notify('success', 'Job updated.');
      },
      error: (response: HttpErrorResponse) => {
        this.saving.set(false);
        this.error.set(
          response.status === 422
            ? 'Some fields are invalid. Please review the form.'
            : 'The job could not be updated.',
        );
      },
    });
  }

  archive(): void {
    this.confirmingArchive.set(false);
    this.store.archive((message) => this.notifications.notify('error', message));
  }

  restore(): void {
    this.store.restore((message) => this.notifications.notify('error', message));
  }
}
