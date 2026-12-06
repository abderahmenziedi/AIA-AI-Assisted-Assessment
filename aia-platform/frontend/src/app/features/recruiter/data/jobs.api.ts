import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';
import { ApiService } from '../../../core/http/api.service';
import { Job, JobInput, JobListQuery, JobStatus, JobSummary, PageResponse } from './job.models';

/** Job endpoints — always addressed through the caller's organization. */
@Injectable({ providedIn: 'root' })
export class JobsApiService {
  private readonly api = inject(ApiService);

  list(orgId: string, query: JobListQuery = {}): Observable<PageResponse<JobSummary>> {
    const params: Record<string, string | number | boolean> = {};
    if (query.page !== undefined) params['page'] = query.page;
    if (query.size !== undefined) params['size'] = query.size;
    if (query.sort) params['sort'] = query.sort;
    if (query.direction) params['direction'] = query.direction;
    if (query.status) params['status'] = query.status;
    if (query.q) params['q'] = query.q;
    if (query.archived !== undefined) params['archived'] = query.archived;
    return this.api.get<PageResponse<JobSummary>>(`/orgs/${orgId}/jobs`, params);
  }

  create(orgId: string, input: JobInput): Observable<Job> {
    return this.api.post<Job>(`/orgs/${orgId}/jobs`, input);
  }

  get(orgId: string, jobId: string): Observable<Job> {
    return this.api.get<Job>(`/orgs/${orgId}/jobs/${jobId}`);
  }

  update(orgId: string, jobId: string, input: JobInput): Observable<Job> {
    return this.api.patch<Job>(`/orgs/${orgId}/jobs/${jobId}`, input);
  }

  changeStatus(orgId: string, jobId: string, status: JobStatus): Observable<Job> {
    return this.api.post<Job>(`/orgs/${orgId}/jobs/${jobId}/status`, { status });
  }

  archive(orgId: string, jobId: string): Observable<Job> {
    return this.api.post<Job>(`/orgs/${orgId}/jobs/${jobId}/archive`);
  }

  restore(orgId: string, jobId: string): Observable<Job> {
    return this.api.post<Job>(`/orgs/${orgId}/jobs/${jobId}/restore`);
  }
}
