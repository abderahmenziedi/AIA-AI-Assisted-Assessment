import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';
import { ApiService } from '../../../core/http/api.service';

/** One skill outcome the candidate may see (aggregate percentage only). */
export interface CandidateSkillResult {
  name: string;
  percent: number | null;
}

/**
 * Candidate-safe result. PENDING until the evaluation is complete; AVAILABLE
 * then carries the overall and per-skill percentages. Verdicts, answer keys,
 * hidden tests and reviewer notes are never part of this shape.
 */
export interface CandidateResult {
  status: 'PENDING' | 'AVAILABLE';
  overallPercent: number | null;
  skills: CandidateSkillResult[] | null;
}

/**
 * Candidate result lookup. The invitation token is the only credential: the
 * candidate holds no account, so this call is public.
 */
@Injectable({ providedIn: 'root' })
export class CandidateResultApi {
  private readonly api = inject(ApiService);

  result(token: string): Observable<CandidateResult> {
    return this.api.get<CandidateResult>(
      `/candidate/sessions/${encodeURIComponent(token)}/result`,
    );
  }
}
