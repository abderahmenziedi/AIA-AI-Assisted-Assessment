import { DecimalPipe } from '@angular/common';
import {
  ChangeDetectionStrategy,
  Component,
  DestroyRef,
  inject,
  signal,
} from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { RouterLink } from '@angular/router';
import { isApiError } from '../../../core/http/api-error.model';
import { CandidateResult, CandidateResultApi } from '../data/candidate-result.api';
import { invitationTokenFrom } from './invitation-token';

/**
 * Candidate portal. A candidate has no account: they open the link from
 * their invitation email (or paste it here) and see where their assessment
 * stands. Once the evaluation is complete they see aggregate percentages per
 * skill. The invitation token is the only credential, and nothing here shows
 * a verdict, a score rationale or reviewer material.
 */
@Component({
  selector: 'aia-candidate-portal-page',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [DecimalPipe, RouterLink],
  templateUrl: './candidate-portal-page.html',
  styleUrl: './candidate-portal-page.scss',
})
export class CandidatePortalPage {
  private readonly resultApi = inject(CandidateResultApi);
  private readonly destroyRef = inject(DestroyRef);

  readonly linkInput = signal('');
  readonly loading = signal(false);
  readonly error = signal<string | null>(null);
  readonly result = signal<CandidateResult | null>(null);
  /** Token of the last successful lookup, used to build the assessment link. */
  readonly token = signal<string | null>(null);

  /**
   * Handles the lookup form. The default submit is cancelled so the token is
   * never written into the address bar or the browser history.
   */
  onSubmit(event: Event): void {
    event.preventDefault();
    const token = invitationTokenFrom(this.linkInput());
    if (!token) {
      this.error.set('Paste the link from your invitation email, or the code it contains.');
      this.result.set(null);
      return;
    }
    this.loading.set(true);
    this.error.set(null);
    this.result.set(null);
    this.resultApi
      .result(token)
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: (result) => {
          this.token.set(token);
          this.result.set(result);
          this.loading.set(false);
        },
        error: (error: unknown) => {
          this.loading.set(false);
          this.error.set(this.messageFor(error));
        },
      });
  }

  /** Clamps a skill percentage to 0..100 for its progress bar. */
  barWidth(percent: number | null): number {
    if (percent === null || Number.isNaN(percent)) {
      return 0;
    }
    return Math.max(0, Math.min(100, percent));
  }

  private messageFor(error: unknown): string {
    if (isApiError(error)) {
      if (error.status === 404) {
        return 'We could not find an assessment for this link. Check the link, or ask the recruiter to send a new invitation.';
      }
      if (error.status === 429) {
        return 'Too many attempts. Wait a few minutes, then try again.';
      }
    }
    return 'Your result could not be loaded right now. Try again in a moment.';
  }
}
