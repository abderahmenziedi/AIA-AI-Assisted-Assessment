import { ChangeDetectionStrategy, Component, OnInit, inject, signal } from '@angular/core';
import { DatePipe } from '@angular/common';
import { Router } from '@angular/router';
import { interval } from 'rxjs';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { OrgContextService } from '../../../core/tenancy/org-context.service';
import { LiveInterviewApiService } from '../../recruiter/data/live-interview.api';
import { LiveInterviewStatus, LiveInterviewSummary } from '../../recruiter/data/live-interview.models';

export const LIVE_INTERVIEW_STATUS_LABELS: Record<LiveInterviewStatus, string> = {
  SCHEDULED: 'Scheduled',
  LOBBY: 'Lobby open',
  LIVE: 'Live',
  PAUSED: 'Paused',
  COMPLETED: 'Completed',
  CANCELLED: 'Cancelled',
  EXPIRED: 'Expired',
};

/**
 * Interviewer portal live-interviews list (B1): the active interviews of the
 * current organization, refreshed periodically so interviewers can jump
 * straight into a running room.
 */
@Component({
  selector: 'aia-live-interviews-list-page',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [DatePipe],
  templateUrl: './live-interviews-list-page.html',
  styleUrl: './live-interviews-list-page.scss',
})
export class LiveInterviewsListPage implements OnInit {
  private readonly api = inject(LiveInterviewApiService);
  private readonly orgContext = inject(OrgContextService);
  private readonly router = inject(Router);

  readonly statusLabels = LIVE_INTERVIEW_STATUS_LABELS;

  readonly loading = signal(true);
  readonly error = signal<string | null>(null);
  readonly interviews = signal<LiveInterviewSummary[]>([]);

  constructor() {
    // Keep the list fresh while the interviewer is looking at it.
    interval(30_000)
      .pipe(takeUntilDestroyed())
      .subscribe(() => this.load());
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
    this.api.listActive(orgId).subscribe({
      next: (items) => {
        this.interviews.set(items);
        this.loading.set(false);
      },
      error: () => {
        this.error.set('The live interviews could not be loaded.');
        this.loading.set(false);
      },
    });
  }

  openRoom(interview: LiveInterviewSummary): void {
    void this.router.navigate(['/interviewer/interviews', interview.id, 'live']);
  }
}