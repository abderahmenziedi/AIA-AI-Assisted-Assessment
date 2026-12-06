import { HttpClient, HttpParams, HttpResponse } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';
import { environment } from '../../../../environments/environment';

/** Filters of the applications CSV export (ISO dates, yyyy-MM-dd). */
export interface ApplicationsExportQuery {
  jobId?: string | null;
  from?: string | null;
  to?: string | null;
}

/**
 * Reporting endpoints (P14). The export is a file download, so it goes
 * through HttpClient directly with `responseType: 'blob'` — the shared
 * ApiService wrapper only speaks JSON.
 */
@Injectable({ providedIn: 'root' })
export class ReportsApiService {
  private readonly http = inject(HttpClient);
  private readonly baseUrl = environment.apiBaseUrl;

  /** GET the applications export as a CSV attachment (blob + headers). */
  exportApplications(
    orgId: string,
    query: ApplicationsExportQuery = {},
  ): Observable<HttpResponse<Blob>> {
    let params = new HttpParams();
    if (query.jobId) params = params.set('jobId', query.jobId);
    if (query.from) params = params.set('from', query.from);
    if (query.to) params = params.set('to', query.to);
    return this.http.get(`${this.baseUrl}/orgs/${orgId}/reports/applications/export`, {
      params,
      responseType: 'blob',
      observe: 'response',
    });
  }

  /** GET the applications export as a PDF attachment (blob + headers). */
  exportApplicationsPdf(
    orgId: string,
    query: ApplicationsExportQuery = {},
  ): Observable<HttpResponse<Blob>> {
    let params = new HttpParams();
    if (query.jobId) params = params.set('jobId', query.jobId);
    if (query.from) params = params.set('from', query.from);
    if (query.to) params = params.set('to', query.to);
    return this.http.get(`${this.baseUrl}/orgs/${orgId}/reports/applications/pdf`, {
      params,
      responseType: 'blob',
      observe: 'response',
    });
  }
}

/** Filename from a Content-Disposition attachment header, if present. */
export function filenameFromContentDisposition(header: string | null): string | null {
  if (!header) {
    return null;
  }
  const match = /filename\*?=(?:UTF-8'')?"?([^";]+)"?/i.exec(header);
  return match ? match[1].trim() : null;
}
