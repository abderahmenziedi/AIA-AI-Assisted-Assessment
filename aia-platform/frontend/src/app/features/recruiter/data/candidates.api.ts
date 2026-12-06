import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';
import { ApiService } from '../../../core/http/api.service';
import { PageResponse } from './job.models';
import {
  CandidateDetail,
  CandidateListQuery,
  CandidateStats,
  CandidateSummary,
} from './candidate.models';

/**
 * Candidate reads — always addressed through the caller's organization.
 * Only candidates with at least one application in that organization are
 * visible; creation goes through the job application endpoint.
 */
@Injectable({ providedIn: 'root' })
export class CandidatesApiService {
  private readonly api = inject(ApiService);

  list(orgId: string, query: CandidateListQuery = {}): Observable<PageResponse<CandidateSummary>> {
    const params: Record<string, string | number | boolean> = {};
    if (query.page !== undefined) params['page'] = query.page;
    if (query.size !== undefined) params['size'] = query.size;
    if (query.sort) params['sort'] = query.sort;
    if (query.direction) params['direction'] = query.direction;
    if (query.q) params['q'] = query.q;
    return this.api.get<PageResponse<CandidateSummary>>(`/orgs/${orgId}/candidates`, params);
  }

  stats(orgId: string): Observable<CandidateStats> {
    return this.api.get<CandidateStats>(`/orgs/${orgId}/candidates/stats`);
  }

  get(orgId: string, candidateId: string): Observable<CandidateDetail> {
    return this.api.get<CandidateDetail>(`/orgs/${orgId}/candidates/${candidateId}`);
  }
}
