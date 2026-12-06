import { TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { environment } from '../../../../environments/environment';
import { CandidatesApiService } from './candidates.api';
import { ApplicationsApiService } from './applications.api';
import { InvitationsApiService } from './invitations.api';

const BASE = environment.apiBaseUrl;
const ORG = '01HZZZZZZZZZZZZZZZZZZZZZZZ';

describe('Candidates / Applications / Invitations API services', () => {
  let candidatesApi: CandidatesApiService;
  let applicationsApi: ApplicationsApiService;
  let invitationsApi: InvitationsApiService;
  let httpMock: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting()],
    });
    candidatesApi = TestBed.inject(CandidatesApiService);
    applicationsApi = TestBed.inject(ApplicationsApiService);
    invitationsApi = TestBed.inject(InvitationsApiService);
    httpMock = TestBed.inject(HttpTestingController);
  });

  afterEach(() => httpMock.verify());

  it('builds the paginated candidate search request', () => {
    candidatesApi
      .list(ORG, { page: 1, size: 15, sort: 'fullName', direction: 'asc', q: 'doe' })
      .subscribe();

    const request = httpMock.expectOne(
      (r) => r.url === `${BASE}/orgs/${ORG}/candidates` && r.method === 'GET',
    );
    expect(request.request.params.get('page')).toBe('1');
    expect(request.request.params.get('sort')).toBe('fullName');
    expect(request.request.params.get('q')).toBe('doe');
    request.flush({ items: [], page: 1, size: 15, totalItems: 0, totalPages: 0 });
  });

  it('adds a candidate to a job through the single application creation path', () => {
    applicationsApi
      .create(ORG, 'JOB1', { email: 'jane@example.com', fullName: 'Jane Doe', phone: null })
      .subscribe();

    const request = httpMock.expectOne(`${BASE}/orgs/${ORG}/jobs/JOB1/applications`);
    expect(request.request.method).toBe('POST');
    expect(request.request.body.email).toBe('jane@example.com');
    // Server-side context only — the client cannot claim these.
    expect('orgId' in request.request.body).toBeFalse();
    expect('candidateId' in request.request.body).toBeFalse();
    request.flush({});
  });

  it('filters the job candidate list by status, invitation state and search', () => {
    applicationsApi
      .listByJob(ORG, 'JOB1', { status: 'INVITED', invitation: 'ACTIVE', q: 'jane' })
      .subscribe();

    const request = httpMock.expectOne(
      (r) => r.url === `${BASE}/orgs/${ORG}/jobs/JOB1/applications`,
    );
    expect(request.request.params.get('status')).toBe('INVITED');
    expect(request.request.params.get('invitation')).toBe('ACTIVE');
    expect(request.request.params.get('q')).toBe('jane');
    request.flush({ items: [], page: 0, size: 20, totalItems: 0, totalPages: 0 });
  });

  it('requests real application counts for a set of jobs', () => {
    applicationsApi.counts(ORG, ['JOB1', 'JOB2']).subscribe();

    const request = httpMock.expectOne((r) => r.url === `${BASE}/orgs/${ORG}/applications/counts`);
    expect(request.request.params.get('jobIds')).toBe('JOB1,JOB2');
    request.flush([]);
  });

  it('creates an invitation with a configurable expiration', () => {
    invitationsApi.create(ORG, 'APP1', 14).subscribe();

    const request = httpMock.expectOne(`${BASE}/orgs/${ORG}/applications/APP1/invitations`);
    expect(request.request.method).toBe('POST');
    expect(request.request.body).toEqual({ expiresInDays: 14 });
    // The URL with the raw token exists only in this direct response.
    request.flush({ id: 'INV1', invitationUrl: 'http://localhost:4200/candidate/invitations/x' });
  });

  it('drives resend and revoke through their dedicated endpoints', () => {
    invitationsApi.resend(ORG, 'INV1').subscribe();
    httpMock.expectOne(`${BASE}/orgs/${ORG}/invitations/INV1/resend`).flush({});

    invitationsApi.revoke(ORG, 'INV1').subscribe();
    const revoke = httpMock.expectOne(`${BASE}/orgs/${ORG}/invitations/INV1/revoke`);
    expect(revoke.request.method).toBe('POST');
    revoke.flush({});
  });
});
