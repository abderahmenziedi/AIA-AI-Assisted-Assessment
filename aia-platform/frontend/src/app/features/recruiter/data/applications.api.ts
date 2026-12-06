import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';
import { ApiService } from '../../../core/http/api.service';
import { PageResponse } from './job.models';
import {
  ApplicationStatus,
  ApplicationView,
  CreateApplicationInput,
  JobApplicationCount,
  JobApplicationListQuery,
} from './candidate.models';

/**
 * Application endpoints. "Add candidate to this job" is the single
 * creation path: the backend reuses or creates the global candidate by
 * normalized email and creates the application in one call.
 */
@Injectable({ providedIn: 'root' })
export class ApplicationsApiService {
  private readonly api = inject(ApiService);

  create(orgId: string, jobId: string, input: CreateApplicationInput): Observable<ApplicationView> {
    return this.api.post<ApplicationView>(`/orgs/${orgId}/jobs/${jobId}/applications`, input);
  }

  listByJob(
    orgId: string,
    jobId: string,
    query: JobApplicationListQuery = {},
  ): Observable<PageResponse<ApplicationView>> {
    const params: Record<string, string | number | boolean> = {};
    if (query.page !== undefined) params['page'] = query.page;
    if (query.size !== undefined) params['size'] = query.size;
    if (query.sort) params['sort'] = query.sort;
    if (query.direction) params['direction'] = query.direction;
    if (query.status) params['status'] = query.status;
    if (query.invitation) params['invitation'] = query.invitation;
    if (query.q) params['q'] = query.q;
    return this.api.get<PageResponse<ApplicationView>>(
      `/orgs/${orgId}/jobs/${jobId}/applications`,
      params,
    );
  }

  counts(orgId: string, jobIds: string[]): Observable<JobApplicationCount[]> {
    return this.api.get<JobApplicationCount[]>(`/orgs/${orgId}/applications/counts`, {
      jobIds: jobIds.join(','),
    });
  }

  get(orgId: string, applicationId: string): Observable<ApplicationView> {
    return this.api.get<ApplicationView>(`/orgs/${orgId}/applications/${applicationId}`);
  }

  changeStatus(
    orgId: string,
    applicationId: string,
    status: ApplicationStatus,
  ): Observable<ApplicationView> {
    return this.api.patch<ApplicationView>(`/orgs/${orgId}/applications/${applicationId}`, {
      status,
    });
  }
}
