import { ChangeDetectionStrategy, Component, OnInit, computed, inject, signal } from '@angular/core';
import { ActivatedRoute, RouterLink, RouterLinkActive, RouterOutlet } from '@angular/router';
import { NotificationService } from '../../../core/services/notification.service';
import {
  JOB_STATUS_LABELS,
  JOB_STATUS_TRANSITIONS,
  JobStatus,
} from '../data/job.models';
import { JobWorkspaceStore } from './job-workspace.store';

/**
 * Job workspace shell: header (title, status, controlled transitions) and
 * navigation to the workspace areas — overview, pipeline, the enriched
 * candidates list (P10) and the job-scoped analytics tab (P11).
 */
@Component({
  selector: 'aia-job-workspace-page',
  changeDetection: ChangeDetectionStrategy.OnPush,
  providers: [JobWorkspaceStore],
  imports: [RouterLink, RouterLinkActive, RouterOutlet],
  templateUrl: './job-workspace-page.html',
  styleUrl: './job-workspace-page.scss',
})
export class JobWorkspacePage implements OnInit {
  private readonly route = inject(ActivatedRoute);
  private readonly notifications = inject(NotificationService);
  readonly store = inject(JobWorkspaceStore);

  readonly statusLabels = JOB_STATUS_LABELS;
  readonly actionBusy = signal(false);

  readonly transitions = computed<JobStatus[]>(() => {
    const job = this.store.job();
    return job && !job.archived ? JOB_STATUS_TRANSITIONS[job.status] : [];
  });

  readonly tabs = [
    { path: 'overview', label: 'Overview' },
    { path: 'pipeline', label: 'Pipeline' },
    { path: 'candidates', label: 'Candidates' },
    { path: 'analytics', label: 'Analytics' },
    { path: 'settings', label: 'Settings' },
  ];

  ngOnInit(): void {
    const jobId = this.route.snapshot.paramMap.get('jobId');
    if (jobId) {
      this.store.load(jobId);
    }
  }

  transitionLabel(target: JobStatus): string {
    const current = this.store.job()?.status;
    if (target === 'OPEN') {
      return current === 'DRAFT' ? 'Open job' : current === 'CLOSED' ? 'Reopen' : 'Resume';
    }
    if (target === 'PAUSED') {
      return 'Pause';
    }
    return 'Close';
  }

  changeStatus(target: JobStatus): void {
    this.store.changeStatus(target, (message) => this.notifications.notify('error', message));
  }
}
