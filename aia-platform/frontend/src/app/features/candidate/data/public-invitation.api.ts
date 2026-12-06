import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';
import { ApiService } from '../../../core/http/api.service';
import { InvitationStatus } from '../../recruiter/data/candidate.models';

/**
 * Public, candidate-facing invitation view — deliberately minimal: who
 * invited, for which role, what to expect and until when. No internal
 * ids, no recruiter data.
 */
export interface PublicInvitation {
  status: InvitationStatus;
  organizationName: string;
  jobTitle: string;
  candidateName: string;
  expiresAt: string;
  assessment: { stepCount: number; totalDurationSec: number | null } | null;
}

export interface AcceptResult {
  jobTitle: string;
  organizationName: string;
  /** True when the assessment session was created and can be started now. */
  assessmentReady: boolean;
}

/**
 * Unauthenticated invitation endpoints: possession of the single-use raw
 * token IS the credential. The token travels only in the URL path and is
 * never persisted client-side.
 */
@Injectable({ providedIn: 'root' })
export class PublicInvitationApiService {
  private readonly api = inject(ApiService);

  resolve(token: string): Observable<PublicInvitation> {
    return this.api.get<PublicInvitation>(`/candidate/invitations/${encodeURIComponent(token)}`);
  }

  accept(token: string): Observable<AcceptResult> {
    return this.api.post<AcceptResult>(
      `/candidate/invitations/${encodeURIComponent(token)}/accept`,
    );
  }
}
