import { HttpClient, HttpHeaders } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';
import { environment } from '../../../../environments/environment';

/** Live interview status as the candidate may see it (no interviewer data). */
export type CandidateLiveStatus = 'SCHEDULED' | 'LOBBY' | 'LIVE' | 'PAUSED';

export interface CandidateLiveInterview {
  interviewId: string;
  status: CandidateLiveStatus;
  durationMinutes: number;
}

/**
 * Public candidate live-room entry. The invitation token travels in a header,
 * never in the URL query, and the backend answers 404 for anything it cannot
 * tie to an open interview.
 */
@Injectable({ providedIn: 'root' })
export class CandidateLiveApiService {
  private readonly http = inject(HttpClient);

  current(token: string): Observable<CandidateLiveInterview> {
    return this.http.get<CandidateLiveInterview>(
      `${environment.apiBaseUrl}/candidate/live-interviews/current`,
      { headers: new HttpHeaders({ 'X-Invitation-Token': token }) },
    );
  }

  /** Headers the STOMP CONNECT frame needs to authenticate this candidate. */
  static connectHeaders(token: string): Record<string, string> {
    return { 'X-Invitation-Token': token };
  }
}
