import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';
import { ApiService } from '../../../core/http/api.service';
import {
  EvidenceView,
  ManualEvaluationInput,
  OverrideInput,
  RecalculateInput,
  RubricEvaluationView,
  ScoreView,
} from './scoring.models';

/**
 * Recruiter scoring endpoints (phase P9). Reads return the latest
 * immutable score result; calculate/recalculate create NEW results and
 * never mutate history; the manual rubric evaluation and the verdict
 * override are separately-permissioned write paths.
 */
@Injectable({ providedIn: 'root' })
export class ScoringApiService {
  private readonly api = inject(ApiService);

  getScore(orgId: string, applicationId: string): Observable<ScoreView> {
    return this.api.get<ScoreView>(this.base(orgId, applicationId) + '/score');
  }

  calculate(orgId: string, applicationId: string): Observable<ScoreView> {
    return this.api.post<ScoreView>(this.base(orgId, applicationId) + '/score');
  }

  recalculate(
    orgId: string,
    applicationId: string,
    input: RecalculateInput = {},
  ): Observable<ScoreView> {
    return this.api.post<ScoreView>(this.base(orgId, applicationId) + '/score/recalculate', input);
  }

  getEvidence(orgId: string, applicationId: string): Observable<EvidenceView> {
    return this.api.get<EvidenceView>(this.base(orgId, applicationId) + '/score/evidence');
  }

  submitManualEvaluation(
    orgId: string,
    applicationId: string,
    questionId: string,
    input: ManualEvaluationInput,
  ): Observable<RubricEvaluationView> {
    return this.api.put<RubricEvaluationView>(
      `${this.base(orgId, applicationId)}/questions/${questionId}/manual-evaluation`,
      input,
    );
  }

  override(orgId: string, applicationId: string, input: OverrideInput): Observable<ScoreView> {
    return this.api.post<ScoreView>(this.base(orgId, applicationId) + '/score/override', input);
  }

  private base(orgId: string, applicationId: string): string {
    return `/orgs/${orgId}/applications/${applicationId}`;
  }
}
