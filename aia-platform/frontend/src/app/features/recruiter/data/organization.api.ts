import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';
import { ApiService } from '../../../core/http/api.service';
import { MemberView, OrganizationView } from './organization.models';

/** Organization settings endpoints — members read and the rename write. */
@Injectable({ providedIn: 'root' })
export class OrganizationApiService {
  private readonly api = inject(ApiService);

  members(orgId: string): Observable<MemberView[]> {
    return this.api.get<MemberView[]>(`/orgs/${orgId}/members`);
  }

  /** Requires ORGANIZATION_MANAGE (OWNER/ADMIN) — callers handle 403. */
  rename(orgId: string, name: string): Observable<OrganizationView> {
    return this.api.patch<OrganizationView>(`/orgs/${orgId}`, { name });
  }
}
