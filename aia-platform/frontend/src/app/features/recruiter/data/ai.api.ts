import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';
import { ApiService } from '../../../core/http/api.service';
import {
  AiStatusView,
  AiSummaryView,
  QrocAssistView,
  QuestionVariantView,
} from './ai.models';

/**
 * AI assistance endpoints (phase P12): optional, audited interpretation
 * aids over deterministic results. The frontend never calls the LLM
 * provider directly — everything goes through the backend, which owns the
 * key, the prompt minimization and the output validation.
 */
@Injectable({ providedIn: 'root' })
export class AiApiService {
  private readonly api = inject(ApiService);

  status(orgId: string): Observable<AiStatusView> {
    return this.api.get<AiStatusView>(`/orgs/${orgId}/ai/status`);
  }

  summary(orgId: string, applicationId: string): Observable<AiSummaryView> {
    return this.api.post<AiSummaryView>(
      `/orgs/${orgId}/applications/${applicationId}/ai-summary`,
      {},
    );
  }

  qrocAssist(orgId: string, applicationId: string, questionId: string): Observable<QrocAssistView> {
    return this.api.post<QrocAssistView>(
      `/orgs/${orgId}/applications/${applicationId}/ai-qroc-assist/${questionId}`,
      {},
    );
  }

  /**
   * AI-generated variant of one question (B5): the backend persists a new
   * standalone DRAFT head linked to the source and returns it with its
   * provenance. The recruiter reviews, edits and publishes it like any
   * hand-written question.
   */
  generateVariant(orgId: string, questionId: string): Observable<QuestionVariantView> {
    return this.api.post<QuestionVariantView>(
      `/orgs/${orgId}/questions/${questionId}/variants`,
      {},
    );
  }
}
