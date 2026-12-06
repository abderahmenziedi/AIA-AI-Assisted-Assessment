import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';
import { ApiService } from '../../core/http/api.service';
import { SearchResponse } from './search.models';

/**
 * Global cross-entity search (roadmap gap B2): one org-scoped endpoint that
 * returns jobs, candidates, questions and skills as typed hits. Consumed by
 * the command palette; list pages keep their own narrower list endpoints.
 */
@Injectable({ providedIn: 'root' })
export class SearchApiService {
  private readonly api = inject(ApiService);

  search(orgId: string, query: string, limit = 8): Observable<SearchResponse> {
    return this.api.get<SearchResponse>(`/orgs/${orgId}/search`, { q: query, limit });
  }
}