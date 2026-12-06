import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';
import { ApiService } from '../../../core/http/api.service';
import {
  IntegrityAlertView,
  IntegrityResolutionInput,
  SessionIntegrityView,
} from './integrity.models';

/**
 * Integrity review endpoints (phase P15): per-session integrity summaries
 * and the alert resolution workflow. Requires the INTEGRITY_REVIEW
 * permission; everything is tenant-scoped by the org path segment.
 */
@Injectable({ providedIn: 'root' })
export class IntegrityApiService {
  private readonly api = inject(ApiService);

  sessionIntegrity(orgId: string, applicationId: string): Observable<SessionIntegrityView> {
    return this.api.get<SessionIntegrityView>(
      `/orgs/${orgId}/applications/${applicationId}/integrity`,
    );
  }

  resolve(
    orgId: string,
    alertId: string,
    input: IntegrityResolutionInput,
  ): Observable<IntegrityAlertView> {
    return this.api.post<IntegrityAlertView>(
      `/orgs/${orgId}/integrity-alerts/${alertId}/resolve`,
      input,
    );
  }
}
