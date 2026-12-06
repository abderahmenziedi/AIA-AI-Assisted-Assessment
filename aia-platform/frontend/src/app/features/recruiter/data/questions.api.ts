import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';
import { ApiService } from '../../../core/http/api.service';
import { PageResponse } from './job.models';
import {
  AntiCheatLevel,
  CreateQuestionRequest,
  QuestionDetail,
  QuestionListQuery,
  QuestionSummary,
  VersionContentInput,
  VersionSummary,
  VersionView,
} from './question.models';

/** Question bank endpoints — always addressed through the caller's organization. */
@Injectable({ providedIn: 'root' })
export class QuestionsApiService {
  private readonly api = inject(ApiService);

  list(orgId: string, query: QuestionListQuery = {}): Observable<PageResponse<QuestionSummary>> {
    const params: Record<string, string | number> = {};
    if (query.page !== undefined) params['page'] = query.page;
    if (query.size !== undefined) params['size'] = query.size;
    if (query.sort) params['sort'] = query.sort;
    if (query.direction) params['direction'] = query.direction;
    if (query.type) params['type'] = query.type;
    if (query.status) params['status'] = query.status;
    if (query.q) params['q'] = query.q;
    if (query.difficulty !== undefined) params['difficulty'] = query.difficulty;
    if (query.skillId) params['skillId'] = query.skillId;
    if (query.tag) params['tag'] = query.tag;
    return this.api.get<PageResponse<QuestionSummary>>(`/orgs/${orgId}/questions`, params);
  }

  create(orgId: string, request: CreateQuestionRequest): Observable<QuestionDetail> {
    return this.api.post<QuestionDetail>(`/orgs/${orgId}/questions`, request);
  }

  get(orgId: string, questionId: string): Observable<QuestionDetail> {
    return this.api.get<QuestionDetail>(`/orgs/${orgId}/questions/${questionId}`);
  }

  updateHead(
    orgId: string,
    questionId: string,
    antiCheatLevel: AntiCheatLevel,
    tags: string[],
  ): Observable<QuestionDetail> {
    return this.api.patch<QuestionDetail>(`/orgs/${orgId}/questions/${questionId}`, {
      antiCheatLevel,
      tags,
    });
  }

  publish(orgId: string, questionId: string): Observable<QuestionDetail> {
    return this.api.post<QuestionDetail>(`/orgs/${orgId}/questions/${questionId}/publish`);
  }

  archive(orgId: string, questionId: string): Observable<QuestionDetail> {
    return this.api.post<QuestionDetail>(`/orgs/${orgId}/questions/${questionId}/archive`);
  }

  restore(orgId: string, questionId: string): Observable<QuestionDetail> {
    return this.api.post<QuestionDetail>(`/orgs/${orgId}/questions/${questionId}/restore`);
  }

  createVersion(orgId: string, questionId: string): Observable<QuestionDetail> {
    return this.api.post<QuestionDetail>(`/orgs/${orgId}/questions/${questionId}/versions`);
  }

  listVersions(orgId: string, questionId: string): Observable<VersionSummary[]> {
    return this.api.get<VersionSummary[]>(`/orgs/${orgId}/questions/${questionId}/versions`);
  }

  getVersion(orgId: string, questionId: string, versionNo: number): Observable<VersionView> {
    return this.api.get<VersionView>(
      `/orgs/${orgId}/questions/${questionId}/versions/${versionNo}`,
    );
  }

  updateVersion(
    orgId: string,
    questionId: string,
    versionNo: number,
    content: VersionContentInput,
  ): Observable<VersionView> {
    return this.api.patch<VersionView>(
      `/orgs/${orgId}/questions/${questionId}/versions/${versionNo}`,
      { content },
    );
  }

  publishVersion(
    orgId: string,
    questionId: string,
    versionNo: number,
  ): Observable<QuestionDetail> {
    return this.api.post<QuestionDetail>(
      `/orgs/${orgId}/questions/${questionId}/versions/${versionNo}/publish`,
    );
  }
}
