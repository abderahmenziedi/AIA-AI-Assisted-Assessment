import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { provideRouter } from '@angular/router';
import { signal } from '@angular/core';
import { environment } from '../../../../environments/environment';
import { apiErrorInterceptor } from '../../../core/interceptors/api-error.interceptor';
import { OrgContextService } from '../../../core/tenancy/org-context.service';
import { PageResponse } from '../data/job.models';
import { ApplicationView } from '../data/candidate.models';
import { ApplicationRowView, JobApplicationMetrics } from '../data/workspace.models';
import { JobCandidatesTab } from './candidates-tab';
import { JobWorkspaceStore } from './job-workspace.store';

const BASE = environment.apiBaseUrl;
const ORG = '01HZZZZZZZZZZZZZZZZZZZZZZZ';
const JOB = '01JOBAAAAAAAAAAAAAAAAAAAAA';
const APP = '01APPAAAAAAAAAAAAAAAAAAAAA';

function pageOf(items: ApplicationRowView[]): PageResponse<ApplicationRowView> {
  return { items, page: 0, size: 15, totalItems: items.length, totalPages: 1 };
}

function row(overrides: Partial<ApplicationRowView> = {}): ApplicationRowView {
  return {
    id: APP,
    candidateName: 'Jane Doe',
    candidateEmail: 'jane.doe@example.com',
    status: 'ACCEPTED',
    assessmentStatus: 'COMPLETED',
    lastActivityAt: '2026-08-19T11:00:00',
    scoreState: 'COMPLETED',
    scorePercent: 82.5,
    verdict: 'HIRE',
    decision: 'HIRE',
    createdAt: '2026-08-18T09:00:00',
    ...overrides,
  };
}

function metrics(overrides: Partial<JobApplicationMetrics> = {}): JobApplicationMetrics {
  return {
    applications: 4,
    completedAssessments: 2,
    manualReviews: 1,
    averageScorePercent: 74.3,
    hired: 1,
    rejected: 0,
    ...overrides,
  };
}

function applicationView(): ApplicationView {
  return {
    id: APP,
    candidate: { id: 'C1', fullName: 'Jane Doe', email: 'jane.doe@example.com' },
    job: { id: JOB, title: 'Backend Engineer' },
    status: 'APPLIED',
    source: 'RECRUITER',
    invitation: null,
    createdAt: '2026-08-18T09:00:00',
    updatedAt: null,
  };
}

describe('JobCandidatesTab', () => {
  let fixture: ComponentFixture<JobCandidatesTab>;
  let httpMock: HttpTestingController;

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [JobCandidatesTab],
      providers: [
        provideHttpClient(withInterceptors([apiErrorInterceptor])),
        provideHttpClientTesting(),
        provideRouter([]),
        { provide: OrgContextService, useValue: { orgId: () => ORG, activeOrg: () => null } },
        {
          provide: JobWorkspaceStore,
          useValue: { job: signal({ id: JOB, title: 'Backend Engineer' }), error: signal(null) },
        },
      ],
    }).compileComponents();

    httpMock = TestBed.inject(HttpTestingController);
    fixture = TestBed.createComponent(JobCandidatesTab);
  });

  afterEach(() => httpMock.verify());

  function element(): HTMLElement {
    return fixture.nativeElement as HTMLElement;
  }

  function listUrl(): string {
    return `${BASE}/orgs/${ORG}/jobs/${JOB}/applications/workspace`;
  }

  function flushInitial(items: ApplicationRowView[], jobMetrics = metrics()): void {
    fixture.detectChanges();
    httpMock.expectOne((r) => r.url === listUrl()).flush(pageOf(items));
    httpMock
      .expectOne(`${BASE}/orgs/${ORG}/jobs/${JOB}/applications/metrics`)
      .flush(jobMetrics);
    fixture.detectChanges();
  }

  it('lists enriched application rows: stage, assessment, score, evaluation, decision', () => {
    flushInitial([
      row(),
      row({
        id: '01APPBBBBBBBBBBBBBBBBBBBBB',
        candidateName: 'John Roe',
        status: 'INVITED',
        assessmentStatus: null,
        scoreState: null,
        scorePercent: null,
        verdict: null,
        decision: null,
      }),
    ]);

    const rows = element().querySelectorAll('tbody tr');
    expect(rows.length).toBe(2);
    expect(rows[0].textContent).toContain('Jane Doe');
    expect(rows[0].textContent).toContain('Accepted');
    expect(rows[0].textContent).toContain('Completed');
    expect(rows[0].textContent).toContain('82.5%');
    expect(rows[0].textContent).toContain('Evaluation complete');
    expect(rows[0].textContent).toContain('Hire');
    // Honest dashes when nothing exists yet — never a fake 0%.
    expect(rows[1].textContent).toContain('John Roe');
    expect(rows[1].textContent).toContain('—');
    expect(rows[1].textContent).not.toContain('0%');
  });

  it('shows honest job metrics', () => {
    flushInitial([row()]);

    const metricsList = element().querySelector('.cands__metrics');
    expect(metricsList?.textContent).toContain('Candidates');
    expect(metricsList?.textContent).toContain('4');
    expect(metricsList?.textContent).toContain('Manual reviews');
    expect(metricsList?.textContent).toContain('74.3%');
  });

  it('filters server-side: decision, assessment and manual review', () => {
    flushInitial([row()]);

    fixture.componentInstance.onDecisionFilter('HIRE');
    let request = httpMock.expectOne((r) => r.url === listUrl());
    expect(request.request.params.get('decision')).toBe('HIRE');
    request.flush(pageOf([row()]));

    fixture.componentInstance.onAssessmentFilter('COMPLETED');
    request = httpMock.expectOne((r) => r.url === listUrl());
    expect(request.request.params.get('assessment')).toBe('COMPLETED');
    request.flush(pageOf([row()]));

    fixture.componentInstance.onNeedsReview(true);
    request = httpMock.expectOne((r) => r.url === listUrl());
    expect(request.request.params.get('needsReview')).toBe('true');
    request.flush(pageOf([]));
  });

  it('sorts server-side with the sort presets', () => {
    flushInitial([row()]);

    fixture.componentInstance.onSort('scoreDesc');
    let request = httpMock.expectOne((r) => r.url === listUrl());
    expect(request.request.params.get('sort')).toBe('score');
    expect(request.request.params.get('direction')).toBe('desc');
    request.flush(pageOf([row()]));

    fixture.componentInstance.onSort('review');
    request = httpMock.expectOne((r) => r.url === listUrl());
    expect(request.request.params.get('sort')).toBe('reviewFirst');
    expect(request.request.params.get('direction')).toBe('asc');
    request.flush(pageOf([row()]));
  });

  it('links each candidate to the application workspace', () => {
    flushInitial([row()]);

    const link = element().querySelector('.cands__name') as HTMLAnchorElement;
    expect(link.getAttribute('href')).toContain(`/recruiter/applications/${APP}`);
  });

  it('shows the empty state with an add candidate call to action', () => {
    flushInitial([]);

    const empty = element().querySelector('.rc-empty');
    expect(empty?.textContent).toContain('No candidates yet');
    expect(empty?.textContent).toContain('No candidates have entered this pipeline yet.');
    expect(empty?.querySelector('button')?.textContent).toContain('Add candidate');
  });

  it('adds a candidate through the inline form and reloads list and metrics', () => {
    flushInitial([]);

    fixture.componentInstance.toggleAdd();
    fixture.detectChanges();
    expect(element().querySelector('.cands__add')).toBeTruthy();

    fixture.componentInstance.addForm.setValue({
      fullName: 'John Roe',
      email: 'John.Roe@Example.com',
      phone: '',
    });
    fixture.componentInstance.submitAdd();

    const create = httpMock.expectOne(`${BASE}/orgs/${ORG}/jobs/${JOB}/applications`);
    expect(create.request.method).toBe('POST');
    expect(create.request.body).toEqual({
      fullName: 'John Roe',
      email: 'John.Roe@Example.com',
      phone: null,
    });
    create.flush(applicationView());
    fixture.detectChanges();

    httpMock.expectOne((r) => r.url === listUrl()).flush(pageOf([row()]));
    httpMock.expectOne(`${BASE}/orgs/${ORG}/jobs/${JOB}/applications/metrics`).flush(metrics());
    fixture.detectChanges();
    expect(element().querySelectorAll('tbody tr').length).toBeGreaterThan(0);
  });

  it('surfaces the duplicate-application error from the backend', () => {
    flushInitial([]);

    fixture.componentInstance.toggleAdd();
    fixture.componentInstance.addForm.setValue({
      fullName: 'Jane Doe',
      email: 'jane.doe@example.com',
      phone: '',
    });
    fixture.componentInstance.submitAdd();

    httpMock.expectOne(`${BASE}/orgs/${ORG}/jobs/${JOB}/applications`).flush(
      { error: { code: 'APPLICATION_EXISTS', message: 'This candidate already applied to this job.' } },
      { status: 409, statusText: 'Conflict' },
    );
    fixture.detectChanges();

    expect(element().querySelector('.cands__add .rc-form-error')?.textContent).toContain(
      'already applied',
    );
  });

  it('fetches the full application lazily and offers the invitation flow on expand', () => {
    flushInitial([row({ status: 'APPLIED', assessmentStatus: null })]);

    fixture.componentInstance.toggleExpanded(APP);
    fixture.detectChanges();

    // The full record (with invitation state) is fetched on demand.
    httpMock.expectOne(`${BASE}/orgs/${ORG}/applications/${APP}`).flush(applicationView());
    fixture.detectChanges();

    const createButton = Array.from(element().querySelectorAll('button')).find((button) =>
      button.textContent?.includes('Create invitation'),
    );
    expect(createButton).toBeTruthy();
    createButton!.click();

    const create = httpMock.expectOne(`${BASE}/orgs/${ORG}/applications/${APP}/invitations`);
    expect(create.request.method).toBe('POST');
    create.flush({
      id: '01INVAAAAAAAAAAAAAAAAAAAAA',
      applicationId: APP,
      status: 'SENT',
      expiresAt: '2099-01-01T00:00:00',
      sentAt: '2026-08-22T10:00:00',
      openedAt: null,
      consumedAt: null,
      revokedAt: null,
      createdAt: '2026-08-22T10:00:00',
      invitationUrl: 'http://localhost:4200/candidate/invitations/raw-token',
    });
    fixture.detectChanges();

    // The panel emits `changed` → the tab reloads list, metrics and the row.
    httpMock.expectOne((r) => r.url === listUrl()).flush(pageOf([row({ status: 'INVITED' })]));
    httpMock.expectOne(`${BASE}/orgs/${ORG}/jobs/${JOB}/applications/metrics`).flush(metrics());
    httpMock
      .expectOne(`${BASE}/orgs/${ORG}/applications/${APP}`)
      .flush({ ...applicationView(), status: 'INVITED' });
    fixture.detectChanges();

    expect(element().textContent).toContain('Invitation created');
    expect(element().textContent).toContain('candidate/invitations/raw-token');
  });
});
