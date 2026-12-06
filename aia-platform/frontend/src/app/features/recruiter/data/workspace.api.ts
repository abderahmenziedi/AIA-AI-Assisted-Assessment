import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';
import { ApiService } from '../../../core/http/api.service';
import { PageResponse } from './job.models';
import {
  ApplicationRowView,
  DecisionInput,
  DecisionView,
  JobApplicationMetrics,
  NoteView,
  TimelineEvent,
  WorkspaceListQuery,
  WorkspaceView,
} from './workspace.models';

/**
 * Application workspace endpoints (phase P10): the composed workspace
 * read, the derived timeline, internal notes, the append-only decision
 * flow and the enriched job application list. Score details keep using
 * the P9 ScoringApiService — nothing is duplicated.
 */
@Injectable({ providedIn: 'root' })
export class WorkspaceApiService {
  private readonly api = inject(ApiService);

  workspace(orgId: string, applicationId: string): Observable<WorkspaceView> {
    return this.api.get<WorkspaceView>(`/orgs/${orgId}/applications/${applicationId}/workspace`);
  }

  timeline(orgId: string, applicationId: string): Observable<TimelineEvent[]> {
    return this.api.get<TimelineEvent[]>(
      `/orgs/${orgId}/applications/${applicationId}/timeline`,
    );
  }

  // ------------------------------------------------------------------
  // Notes
  // ------------------------------------------------------------------

  notes(orgId: string, applicationId: string): Observable<NoteView[]> {
    return this.api.get<NoteView[]>(`/orgs/${orgId}/applications/${applicationId}/notes`);
  }

  createNote(orgId: string, applicationId: string, body: string): Observable<NoteView> {
    return this.api.post<NoteView>(`/orgs/${orgId}/applications/${applicationId}/notes`, {
      body,
    });
  }

  editNote(
    orgId: string,
    applicationId: string,
    noteId: string,
    body: string,
  ): Observable<NoteView> {
    return this.api.patch<NoteView>(
      `/orgs/${orgId}/applications/${applicationId}/notes/${noteId}`,
      { body },
    );
  }

  deleteNote(orgId: string, applicationId: string, noteId: string): Observable<void> {
    return this.api.delete<void>(
      `/orgs/${orgId}/applications/${applicationId}/notes/${noteId}`,
    );
  }

  // ------------------------------------------------------------------
  // Decisions
  // ------------------------------------------------------------------

  decisions(orgId: string, applicationId: string): Observable<DecisionView[]> {
    return this.api.get<DecisionView[]>(
      `/orgs/${orgId}/applications/${applicationId}/decisions`,
    );
  }

  decide(
    orgId: string,
    applicationId: string,
    input: DecisionInput,
  ): Observable<DecisionView[]> {
    return this.api.post<DecisionView[]>(
      `/orgs/${orgId}/applications/${applicationId}/decision`,
      input,
    );
  }

  // ------------------------------------------------------------------
  // Job workspace applications area
  // ------------------------------------------------------------------

  metrics(orgId: string, jobId: string): Observable<JobApplicationMetrics> {
    return this.api.get<JobApplicationMetrics>(
      `/orgs/${orgId}/jobs/${jobId}/applications/metrics`,
    );
  }

  list(
    orgId: string,
    jobId: string,
    query: WorkspaceListQuery = {},
  ): Observable<PageResponse<ApplicationRowView>> {
    const params: Record<string, string | number | boolean> = {};
    if (query.page !== undefined) params['page'] = query.page;
    if (query.size !== undefined) params['size'] = query.size;
    if (query.sort) params['sort'] = query.sort;
    if (query.direction) params['direction'] = query.direction;
    if (query.status) params['status'] = query.status;
    if (query.q) params['q'] = query.q;
    if (query.assessment) params['assessment'] = query.assessment;
    if (query.decision) params['decision'] = query.decision;
    if (query.needsReview) params['needsReview'] = true;
    if (query.minScore !== undefined) params['minScore'] = query.minScore;
    if (query.maxScore !== undefined) params['maxScore'] = query.maxScore;
    return this.api.get<PageResponse<ApplicationRowView>>(
      `/orgs/${orgId}/jobs/${jobId}/applications/workspace`,
      params,
    );
  }
}
