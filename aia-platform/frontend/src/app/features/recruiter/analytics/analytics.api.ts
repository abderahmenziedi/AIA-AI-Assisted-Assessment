import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';
import { ApiService } from '../../../core/http/api.service';
import {
  ActivityItem,
  AnalyticsFunnel,
  AnalyticsOverview,
  AnalyticsQuery,
  DecisionAnalytics,
  JobPerformanceRow,
  JobTableSort,
  ScoreAnalytics,
  SkillAnalytics,
} from './analytics.models';

/**
 * Recruiter analytics endpoints (phase P11). Read-only aggregations —
 * every number is produced by a documented backend formula; the client
 * never aggregates raw datasets itself.
 */
@Injectable({ providedIn: 'root' })
export class AnalyticsApiService {
  private readonly api = inject(ApiService);

  overview(orgId: string, query: AnalyticsQuery = {}): Observable<AnalyticsOverview> {
    return this.api.get<AnalyticsOverview>(`/orgs/${orgId}/analytics/overview`, params(query));
  }

  funnel(orgId: string, query: AnalyticsQuery = {}): Observable<AnalyticsFunnel> {
    return this.api.get<AnalyticsFunnel>(`/orgs/${orgId}/analytics/funnel`, params(query));
  }

  scores(orgId: string, query: AnalyticsQuery = {}): Observable<ScoreAnalytics> {
    return this.api.get<ScoreAnalytics>(`/orgs/${orgId}/analytics/scores`, params(query));
  }

  decisions(orgId: string, query: AnalyticsQuery = {}): Observable<DecisionAnalytics> {
    return this.api.get<DecisionAnalytics>(`/orgs/${orgId}/analytics/decisions`, params(query));
  }

  skills(orgId: string, query: AnalyticsQuery = {}): Observable<SkillAnalytics> {
    return this.api.get<SkillAnalytics>(`/orgs/${orgId}/analytics/skills`, params(query));
  }

  activity(orgId: string, query: AnalyticsQuery = {}): Observable<ActivityItem[]> {
    return this.api.get<ActivityItem[]>(`/orgs/${orgId}/analytics/activity`, params(query));
  }

  jobs(
    orgId: string,
    query: AnalyticsQuery = {},
    sort: JobTableSort = 'applications',
    direction: 'asc' | 'desc' = 'desc',
  ): Observable<JobPerformanceRow[]> {
    return this.api.get<JobPerformanceRow[]>(`/orgs/${orgId}/analytics/jobs`, {
      ...params(query),
      sort,
      direction,
    });
  }
}

function params(query: AnalyticsQuery): Record<string, string> {
  const result: Record<string, string> = {};
  if (query.from) result['from'] = query.from;
  if (query.to) result['to'] = query.to;
  if (query.jobId) result['jobId'] = query.jobId;
  return result;
}
