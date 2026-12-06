import { ChangeDetectionStrategy, Component, OnInit, inject, signal } from '@angular/core';
import { NotificationService } from '../../../core/services/notification.service';
import { OrgContextService } from '../../../core/tenancy/org-context.service';
import { JobSummary } from '../data/job.models';
import { JobsApiService } from '../data/jobs.api';
import { ReportsApiService, filenameFromContentDisposition } from '../data/reports.api';

/** Columns of the applications CSV export, in file order (backend contract). */
const EXPORT_COLUMNS = [
  ['applicationId', 'Public id of the application'],
  ['candidateFullName', 'Candidate display name'],
  ['candidateEmail', 'Candidate email'],
  ['jobTitle', 'Job the application belongs to'],
  ['applicationStatus', 'Current stage (applied, invited, accepted, withdrawn)'],
  ['createdAt', 'When the application was created (UTC)'],
  ['submittedAt', 'When the assessment was submitted (UTC), if completed'],
  ['scorePercent', 'Latest score result, 0–100 — empty when not evaluated'],
  ['verdict', 'Verdict of the latest score result (override-aware)'],
  ['decision', 'Latest recorded decision, if any'],
  ['decidedAt', 'When that decision was recorded (UTC)'],
  ['decidedBy', 'Who recorded that decision'],
] as const;

/**
 * Reports (P14): the applications CSV export. Filters (job, creation date
 * range) map one-to-one onto the export endpoint query; the response is a
 * streamed file, saved through an object URL with the server-provided
 * filename. Scores and decisions in the file are the LATEST records —
 * the export is a snapshot, not a history.
 */
@Component({
  selector: 'aia-reports-page',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [],
  templateUrl: './reports-page.html',
  styleUrl: './reports-page.scss',
})
export class ReportsPage implements OnInit {
  private readonly reportsApi = inject(ReportsApiService);
  private readonly jobsApi = inject(JobsApiService);
  private readonly orgContext = inject(OrgContextService);
  private readonly notifications = inject(NotificationService);

  readonly columns = EXPORT_COLUMNS;

  readonly jobs = signal<JobSummary[]>([]);
  readonly jobsFailed = signal(false);

  readonly jobId = signal('');
  readonly from = signal('');
  readonly to = signal('');
  readonly exporting = signal(false);
  readonly exportingPdf = signal(false);
  readonly formError = signal<string | null>(null);

  ngOnInit(): void {
    const orgId = this.orgContext.orgId();
    if (!orgId) {
      return;
    }
    this.jobsApi.list(orgId, { size: 100, sort: 'title', direction: 'asc' }).subscribe({
      next: (page) => this.jobs.set(page.items),
      // Non-fatal: the export still works across all jobs.
      error: () => this.jobsFailed.set(true),
    });
  }

  onJob(value: string): void {
    this.jobId.set(value);
    this.formError.set(null);
  }

  onFrom(value: string): void {
    this.from.set(value);
    this.formError.set(null);
  }

  onTo(value: string): void {
    this.to.set(value);
    this.formError.set(null);
  }

  exportCsv(): void {
    const orgId = this.orgContext.orgId();
    if (!orgId || this.exporting()) {
      return;
    }
    const from = this.from();
    const to = this.to();
    if (from && to && from > to) {
      this.formError.set('The “from” date must be on or before the “to” date.');
      return;
    }
    this.exporting.set(true);
    this.formError.set(null);
    this.reportsApi
      .exportApplications(orgId, {
        jobId: this.jobId() || null,
        from: from || null,
        to: to || null,
      })
      .subscribe({
        next: (response) => {
          this.exporting.set(false);
          const blob = response.body;
          if (!blob) {
            this.notifications.notify('error', 'The export arrived empty — please try again.');
            return;
          }
          const filename =
            filenameFromContentDisposition(
              response.headers.get('Content-Disposition'),
            ) ?? this.defaultFilename();
          this.download(blob, filename);
          this.notifications.notify('success', `Export downloaded as ${filename}.`);
        },
        error: () => {
          this.exporting.set(false);
          this.notifications.notify(
            'error',
            'The export could not be generated. Check your connection and try again.',
          );
        },
      });
  }

  exportPdf(): void {
    const orgId = this.orgContext.orgId();
    if (!orgId || this.exportingPdf()) {
      return;
    }
    const from = this.from();
    const to = this.to();
    if (from && to && from > to) {
      this.formError.set('The “from” date must be on or before the “to” date.');
      return;
    }
    this.exportingPdf.set(true);
    this.formError.set(null);
    this.reportsApi
      .exportApplicationsPdf(orgId, {
        jobId: this.jobId() || null,
        from: from || null,
        to: to || null,
      })
      .subscribe({
        next: (response) => {
          this.exportingPdf.set(false);
          const blob = response.body;
          if (!blob) {
            this.notifications.notify('error', 'The PDF export arrived empty — please try again.');
            return;
          }
          const filename =
            filenameFromContentDisposition(
              response.headers.get('Content-Disposition'),
            ) ?? this.defaultPdfFilename();
          this.download(blob, filename);
          this.notifications.notify('success', `PDF report downloaded as ${filename}.`);
        },
        error: () => {
          this.exportingPdf.set(false);
          this.notifications.notify(
            'error',
            'The PDF report could not be generated. Check your connection and try again.',
          );
        },
      });
  }

  private download(blob: Blob, filename: string): void {
    const url = URL.createObjectURL(blob);
    const anchor = document.createElement('a');
    anchor.href = url;
    anchor.download = filename;
    anchor.rel = 'noopener';
    anchor.click();
    URL.revokeObjectURL(url);
  }

  private defaultFilename(): string {
    const today = new Date();
    const iso = `${today.getFullYear()}-${String(today.getMonth() + 1).padStart(2, '0')}-${String(
      today.getDate(),
    ).padStart(2, '0')}`;
    return `applications-export-${iso}.csv`;
  }

  private defaultPdfFilename(): string {
    const today = new Date();
    const iso = `${today.getFullYear()}-${String(today.getMonth() + 1).padStart(2, '0')}-${String(
      today.getDate(),
    ).padStart(2, '0')}`;
    return `applications-report-${iso}.pdf`;
  }
}
