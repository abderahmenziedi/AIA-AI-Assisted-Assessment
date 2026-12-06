import { ChangeDetectionStrategy, Component, OnInit, computed, inject, signal } from '@angular/core';
import { DatePipe } from '@angular/common';
import { ActivatedRoute, Router } from '@angular/router';
import { isApiError } from '../../../core/http/api-error.model';
import { CandidateLiveApiService, CandidateLiveInterview } from '../data/candidate-live.api';
import {
  AcceptResult,
  PublicInvitation,
  PublicInvitationApiService,
} from '../data/public-invitation.api';

type PageState =
  | 'loading'
  | 'active'
  | 'expired'
  | 'revoked'
  | 'used'
  | 'invalid'
  | 'network-error'
  | 'accepted';

/**
 * Public invitation landing (candidate UX, mobile-first): who invited,
 * for which role, what to expect, until when — nothing more. The raw
 * token lives only in the URL; unknown tokens get a neutral "not
 * available" state without existence hints.
 */
@Component({
  selector: 'aia-candidate-invitation-page',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [DatePipe],
  templateUrl: './invitation-page.html',
  styleUrl: './invitation-page.scss',
})
export class CandidateInvitationPage implements OnInit {
  private readonly route = inject(ActivatedRoute);
  private readonly router = inject(Router);
  private readonly publicApi = inject(PublicInvitationApiService);
  private readonly liveApi = inject(CandidateLiveApiService);

  readonly state = signal<PageState>('loading');
  readonly invitation = signal<PublicInvitation | null>(null);
  readonly acceptResult = signal<AcceptResult | null>(null);
  readonly accepting = signal(false);
  /** The open live-interview room for this invitation, if any (null when none). */
  readonly liveRoom = signal<CandidateLiveInterview | null>(null);

  readonly durationMinutes = computed(() => {
    const seconds = this.invitation()?.assessment?.totalDurationSec;
    return seconds ? Math.max(1, Math.round(seconds / 60)) : null;
  });

  private token = '';

  ngOnInit(): void {
    this.token = this.route.snapshot.paramMap.get('token') ?? '';
    this.load();
  }

  load(): void {
    if (!this.token) {
      this.state.set('invalid');
      return;
    }
    this.state.set('loading');
    this.publicApi.resolve(this.token).subscribe({
      next: (invitation) => {
        this.invitation.set(invitation);
        const next = this.stateFor(invitation.status);
        this.state.set(next);
        if (next === 'accepted' || next === 'used') {
          this.refreshLiveRoom();
        }
      },
      error: (error: unknown) => {
        if (isApiError(error)) {
          this.state.set(error.status === 404 ? 'invalid' : 'network-error');
        } else {
          this.state.set('network-error');
        }
      },
    });
  }

  accept(): void {
    if (this.accepting()) {
      return;
    }
    this.accepting.set(true);
    this.publicApi.accept(this.token).subscribe({
      next: (result) => {
        this.accepting.set(false);
        this.acceptResult.set(result);
        this.state.set('accepted');
        this.refreshLiveRoom();
      },
      error: (error: unknown) => {
        this.accepting.set(false);
        if (!isApiError(error)) {
          this.state.set('network-error');
          return;
        }
        switch (error.code) {
          case 'INVITATION_EXPIRED':
            this.state.set('expired');
            break;
          case 'INVITATION_REVOKED':
            this.state.set('revoked');
            break;
          case 'INVITATION_ALREADY_USED':
            this.state.set('used');
            break;
          default:
            this.state.set(error.status === 404 ? 'invalid' : 'network-error');
        }
      },
    });
  }

  /** Looks up the live room for this invitation; a 404 simply means there is none. */
  refreshLiveRoom(): void {
    this.liveApi.current(this.token).subscribe({
      next: (room) => this.liveRoom.set(room),
      error: () => this.liveRoom.set(null),
    });
  }

  /** Hands over to the waiting room, which joins with the same token. */
  joinLiveRoom(): void {
    void this.router.navigate(['/candidate/live', this.token]);
  }

  /** Same-token handoff into the assessment runtime (P7). */
  goToAssessment(): void {
    void this.router.navigate(['/candidate/sessions', this.token]);
  }

  private stateFor(status: PublicInvitation['status']): PageState {
    switch (status) {
      case 'EXPIRED':
        return 'expired';
      case 'REVOKED':
        return 'revoked';
      case 'CONSUMED':
        return 'used';
      default:
        return 'active';
    }
  }
}
