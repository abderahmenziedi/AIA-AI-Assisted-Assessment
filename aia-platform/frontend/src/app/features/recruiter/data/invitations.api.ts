import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';
import { ApiService } from '../../../core/http/api.service';
import { InvitationView } from './candidate.models';

/**
 * Recruiter-side invitation lifecycle. The invitation URL (carrying the
 * raw token) appears exactly once — in the direct response of create and
 * resend; list reads never contain token material.
 */
@Injectable({ providedIn: 'root' })
export class InvitationsApiService {
  private readonly api = inject(ApiService);

  create(orgId: string, applicationId: string, expiresInDays?: number): Observable<InvitationView> {
    return this.api.post<InvitationView>(
      `/orgs/${orgId}/applications/${applicationId}/invitations`,
      expiresInDays ? { expiresInDays } : {},
    );
  }

  listByApplication(orgId: string, applicationId: string): Observable<InvitationView[]> {
    return this.api.get<InvitationView[]>(
      `/orgs/${orgId}/applications/${applicationId}/invitations`,
    );
  }

  resend(orgId: string, invitationId: string, expiresInDays?: number): Observable<InvitationView> {
    return this.api.post<InvitationView>(
      `/orgs/${orgId}/invitations/${invitationId}/resend`,
      expiresInDays ? { expiresInDays } : {},
    );
  }

  revoke(orgId: string, invitationId: string): Observable<InvitationView> {
    return this.api.post<InvitationView>(`/orgs/${orgId}/invitations/${invitationId}/revoke`);
  }
}
