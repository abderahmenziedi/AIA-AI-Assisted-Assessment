import { ChangeDetectionStrategy, Component, input, output } from '@angular/core';
import { DecimalPipe } from '@angular/common';
import { Router } from '@angular/router';
import { inject } from '@angular/core';
import { JobPerformanceRow, JobTableSort } from '../analytics.models';

/**
 * Job performance table (P11 §25/§26): one row per non-archived job with
 * cohort aggregates. Column headers sort server-side; a row opens that
 * job's analytics tab.
 */
@Component({
  selector: 'aia-job-performance-table',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [DecimalPipe],
  templateUrl: './job-performance-table.html',
  styleUrl: './job-performance-table.scss',
})
export class JobPerformanceTable {
  private readonly router = inject(Router);

  readonly rows = input.required<JobPerformanceRow[]>();
  readonly sort = input.required<JobTableSort>();
  readonly direction = input.required<'asc' | 'desc'>();
  readonly sortChange = output<JobTableSort>();

  protected readonly columns: { key: JobTableSort; label: string }[] = [
    { key: 'applications', label: 'Applications' },
    { key: 'completion', label: 'Completion' },
    { key: 'score', label: 'Avg score' },
    { key: 'hires', label: 'Hire' },
  ];

  protected open(row: JobPerformanceRow): void {
    void this.router.navigate(['/recruiter/jobs', row.id, 'analytics']);
  }

  protected ariaSort(key: JobTableSort): 'ascending' | 'descending' | 'none' {
    if (this.sort() !== key) {
      return 'none';
    }
    return this.direction() === 'asc' ? 'ascending' : 'descending';
  }
}
