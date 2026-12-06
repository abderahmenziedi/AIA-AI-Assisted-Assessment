import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';
import { ApiService } from '../../../core/http/api.service';
import { AuditEntry } from './audit.models';

/** Organization audit trail (AUDIT_READ: owners and admins). */
@Injectable({ providedIn: 'root' })
export class AuditApiService {
  private readonly api = inject(ApiService);

  /** Newest first. The server clamps the limit to 1..200. */
  recent(orgId: string, limit = 50): Observable<AuditEntry[]> {
    return this.api.get<AuditEntry[]>(`/orgs/${orgId}/audit-logs`, { limit });
  }
}
