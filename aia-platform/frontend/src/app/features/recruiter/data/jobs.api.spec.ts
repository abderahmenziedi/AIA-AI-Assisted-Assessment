import { TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { environment } from '../../../../environments/environment';
import { JobsApiService } from './jobs.api';
import { PipelinesApiService } from './pipelines.api';

const BASE = environment.apiBaseUrl;
const ORG = '01HZZZZZZZZZZZZZZZZZZZZZZZ';

describe('JobsApiService / PipelinesApiService', () => {
  let jobsApi: JobsApiService;
  let pipelinesApi: PipelinesApiService;
  let httpMock: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting()],
    });
    jobsApi = TestBed.inject(JobsApiService);
    pipelinesApi = TestBed.inject(PipelinesApiService);
    httpMock = TestBed.inject(HttpTestingController);
  });

  afterEach(() => httpMock.verify());

  it('builds the paginated, filtered job list request', () => {
    jobsApi
      .list(ORG, { page: 2, size: 15, sort: 'title', direction: 'asc', status: 'OPEN', q: 'back' })
      .subscribe();

    const request = httpMock.expectOne(
      (r) => r.url === `${BASE}/orgs/${ORG}/jobs` && r.method === 'GET',
    );
    expect(request.request.params.get('page')).toBe('2');
    expect(request.request.params.get('size')).toBe('15');
    expect(request.request.params.get('sort')).toBe('title');
    expect(request.request.params.get('direction')).toBe('asc');
    expect(request.request.params.get('status')).toBe('OPEN');
    expect(request.request.params.get('q')).toBe('back');
    request.flush({ items: [], page: 2, size: 15, totalItems: 0, totalPages: 0 });
  });

  it('creates jobs and never sends organization or creator identifiers in the body', () => {
    jobsApi
      .create(ORG, {
        title: 'Backend Engineer',
        description: null,
        seniorityLevel: 'SENIOR',
        location: null,
        stack: ['Java'],
        salaryRange: null,
      })
      .subscribe();

    const request = httpMock.expectOne(`${BASE}/orgs/${ORG}/jobs`);
    expect(request.request.method).toBe('POST');
    expect(request.request.body.title).toBe('Backend Engineer');
    // Server-side context only — the client cannot claim these.
    expect('orgId' in request.request.body).toBeFalse();
    expect('createdBy' in request.request.body).toBeFalse();
    request.flush({});
  });

  it('drives the controlled status transition endpoint', () => {
    jobsApi.changeStatus(ORG, 'JOB1', 'OPEN').subscribe();
    const request = httpMock.expectOne(`${BASE}/orgs/${ORG}/jobs/JOB1/status`);
    expect(request.request.method).toBe('POST');
    expect(request.request.body).toEqual({ status: 'OPEN' });
    request.flush({});
  });

  it('saves pipeline drafts with the ordered step list', () => {
    pipelinesApi
      .saveDraft(ORG, 'JOB1', 'PIPE1', [
        { type: 'SCREENING', title: 'Screening', durationSec: 900 },
        { type: 'CODE', title: 'Take-home', durationSec: 5400 },
      ])
      .subscribe();

    const request = httpMock.expectOne(`${BASE}/orgs/${ORG}/jobs/JOB1/pipelines/PIPE1/draft`);
    expect(request.request.method).toBe('PUT');
    expect(request.request.body.steps.length).toBe(2);
    expect(request.request.body.steps[0].type).toBe('SCREENING');
    request.flush({});
  });

  it('activates a version through the dedicated endpoint', () => {
    pipelinesApi.activate(ORG, 'JOB1', 'PIPE1', 3).subscribe();
    const request = httpMock.expectOne(
      `${BASE}/orgs/${ORG}/jobs/JOB1/pipelines/PIPE1/versions/3/activate`,
    );
    expect(request.request.method).toBe('POST');
    request.flush({});
  });
});
