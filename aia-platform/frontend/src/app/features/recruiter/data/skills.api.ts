import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';
import { ApiService } from '../../../core/http/api.service';
import { Skill, SkillInput } from './question.models';

/** Skill taxonomy endpoints — always addressed through the caller's organization. */
@Injectable({ providedIn: 'root' })
export class SkillsApiService {
  private readonly api = inject(ApiService);

  list(orgId: string, q?: string, includeArchived = false): Observable<Skill[]> {
    const params: Record<string, string | boolean> = {};
    if (q) params['q'] = q;
    if (includeArchived) params['includeArchived'] = true;
    return this.api.get<Skill[]>(`/orgs/${orgId}/skills`, params);
  }

  create(orgId: string, input: SkillInput): Observable<Skill> {
    return this.api.post<Skill>(`/orgs/${orgId}/skills`, input);
  }

  update(orgId: string, skillId: string, input: SkillInput): Observable<Skill> {
    return this.api.patch<Skill>(`/orgs/${orgId}/skills/${skillId}`, input);
  }

  archive(orgId: string, skillId: string): Observable<Skill> {
    return this.api.post<Skill>(`/orgs/${orgId}/skills/${skillId}/archive`);
  }

  restore(orgId: string, skillId: string): Observable<Skill> {
    return this.api.post<Skill>(`/orgs/${orgId}/skills/${skillId}/restore`);
  }
}
