import { ChangeDetectionStrategy, Component, OnInit, inject, signal } from '@angular/core';
import { DatePipe } from '@angular/common';
import { ActivatedRoute, RouterLink } from '@angular/router';
import { OrgContextService } from '../../../core/tenancy/org-context.service';
import { CandidatesApiService } from '../data/candidates.api';
import {
  APPLICATION_STATUS_BADGES,
  APPLICATION_STATUS_LABELS,
  CandidateDetail,
  INVITATION_STATUS_BADGES,
  INVITATION_STATUS_LABELS,
} from '../data/candidate.models';
import { InvitationPanel } from './invitation-panel';

/**
 * Candidate detail: identity plus every application in the active
 * organization, each with its invitation controls and links into the
 * application workspace and evaluation views.
 */
@Component({
  selector: 'aia-candidate-detail-page',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [DatePipe, RouterLink, InvitationPanel],
  templateUrl: './candidate-detail-page.html',
  styleUrl: './candidate-detail-page.scss',
})
export class CandidateDetailPage implements OnInit {
  private readonly route = inject(ActivatedRoute);
  private readonly candidatesApi = inject(CandidatesApiService);
  private readonly orgContext = inject(OrgContextService);

  readonly statusLabels = APPLICATION_STATUS_LABELS;
  readonly statusBadges = APPLICATION_STATUS_BADGES;
  readonly invitationLabels = INVITATION_STATUS_LABELS;
  readonly invitationBadges = INVITATION_STATUS_BADGES;

  readonly loading = signal(true);
  readonly error = signal<string | null>(null);
  readonly candidate = signal<CandidateDetail | null>(null);

  private candidateId: string | null = null;

  ngOnInit(): void {
    this.candidateId = this.route.snapshot.paramMap.get('candidateId');
    this.load();
  }

  load(): void {
    const orgId = this.orgContext.orgId();
    if (!orgId || !this.candidateId) {
      this.error.set('No active organization.');
      this.loading.set(false);
      return;
    }
    this.loading.set(true);
    this.error.set(null);
    this.candidatesApi.get(orgId, this.candidateId).subscribe({
      next: (candidate) => {
        this.candidate.set(candidate);
        this.loading.set(false);
      },
      error: (response: { status?: number }) => {
        this.error.set(
          response?.status === 404
            ? 'This candidate does not exist in your organization.'
            : 'The candidate could not be loaded.',
        );
        this.loading.set(false);
      },
    });
  }
}
