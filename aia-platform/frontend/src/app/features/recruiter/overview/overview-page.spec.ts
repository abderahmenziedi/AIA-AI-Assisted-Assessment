import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { provideRouter } from '@angular/router';
import { environment } from '../../../../environments/environment';
import { apiErrorInterceptor } from '../../../core/interceptors/api-error.interceptor';
import { AuthService } from '../../../core/auth/auth.service';
import { OrgContextService } from '../../../core/tenancy/org-context.service';
import { PageResponse, JobSummary } from '../data/job.models';
import { QuestionSummary } from '../data/question.models';
import { OverviewPage } from './overview-page';

const BASE = environment.apiBaseUrl;
const ORG = '01HZZZZZZZZZZZZZZZZZZZZZZZ';

function jobsPage(items: JobSummary[], totalItems: number): PageResponse<JobSummary> {
  return { items, page: 0, size: 5, totalItems, totalPages: 1 };
}

function job(overrides: Partial<JobSummary> = {}): JobSummary {
  return {
    id: '01JBAAAAAAAAAAAAAAAAAAAAAA',
    title: 'Senior Backend Engineer',
    status: 'OPEN',
    archived: false,
    seniorityLevel: 'SENIOR',
    location: null,
    pipelineState: 'ACTIVE',
    createdAt: '2026-08-20T10:00:00',
    updatedAt: '2026-08-21T10:00:00',
    ...overrides,
  };
}

function question(overrides: Partial<QuestionSummary> = {}): QuestionSummary {
  return {
    id: '01QSAAAAAAAAAAAAAAAAAAAAAA',
    type: 'QCM',
    lifecycle: 'ACTIVE',
    antiCheatLevel: 'LOW',
    title: 'HTTP status semantics',
    difficulty: 2,
    tags: [],
    skills: [],
    currentVersionNo: 1,
    draftVersionNo: null,
    versionCount: 1,
    createdAt: '2026-08-20T10:00:00',
    updatedAt: null,
    ...overrides,
  };
}

describe('OverviewPage', () => {
  let fixture: ComponentFixture<OverviewPage>;
  let httpMock: HttpTestingController;

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [OverviewPage],
      providers: [
        provideHttpClient(withInterceptors([apiErrorInterceptor])),
        provideHttpClientTesting(),
        provideRouter([]),
        {
          provide: OrgContextService,
          useValue: { orgId: () => ORG, activeOrg: () => ({ id: ORG, name: 'Acadelys' }) },
        },
        {
          provide: AuthService,
          useValue: { currentUser: () => ({ fullName: 'Wael Benali' }) },
        },
      ],
    }).compileComponents();

    httpMock = TestBed.inject(HttpTestingController);
    fixture = TestBed.createComponent(OverviewPage);
  });

  afterEach(() => httpMock.verify());

  function element(): HTMLElement {
    return fixture.nativeElement as HTMLElement;
  }

  function flushAll(options?: {
    recent?: PageResponse<JobSummary>;
    open?: PageResponse<JobSummary>;
    questions?: PageResponse<QuestionSummary>;
    skills?: unknown[];
    candidateStats?: { candidates: number; pendingInvitations: number; acceptedApplications: number };
  }): void {
    fixture.detectChanges();
    httpMock
      .expectOne(
        (r) => r.url === `${BASE}/orgs/${ORG}/jobs` && r.params.get('size') === '5',
      )
      .flush(options?.recent ?? jobsPage([job()], 3));
    httpMock
      .expectOne(
        (r) => r.url === `${BASE}/orgs/${ORG}/jobs` && r.params.get('status') === 'OPEN',
      )
      .flush(options?.open ?? jobsPage([], 2));
    httpMock
      .expectOne((r) => r.url === `${BASE}/orgs/${ORG}/questions`)
      .flush(
        options?.questions ?? {
          items: [question()],
          page: 0,
          size: 5,
          totalItems: 7,
          totalPages: 2,
        },
      );
    httpMock.expectOne((r) => r.url === `${BASE}/orgs/${ORG}/skills`).flush(options?.skills ?? [{}, {}]);
    httpMock
      .expectOne((r) => r.url === `${BASE}/orgs/${ORG}/candidates/stats`)
      .flush(
        options?.candidateStats ?? {
          candidates: 4,
          pendingInvitations: 1,
          acceptedApplications: 2,
        },
      );
    fixture.detectChanges();
  }

  it('greets the user and shows real workspace counts', () => {
    flushAll();

    expect(element().querySelector('.rc-page__title')?.textContent).toContain('Wael');
    const stats = element().querySelectorAll('.ov-stat__value');
    // Open jobs, total jobs, questions, skills, candidates, invitations, accepted.
    expect(Array.from(stats).map((stat) => stat.textContent?.trim())).toEqual([
      '2',
      '3',
      '7',
      '2',
      '4',
      '1',
      '2',
    ]);
  });

  it('lists recently updated jobs and questions with links', () => {
    flushAll();

    const rows = element().querySelectorAll<HTMLAnchorElement>('.ov-list__row');
    expect(rows.length).toBe(2);
    expect(rows[0].textContent).toContain('Senior Backend Engineer');
    expect(rows[0].getAttribute('href')).toContain('/recruiter/jobs/01JB');
    expect(rows[1].textContent).toContain('HTTP status semantics');
    // Type chips use the shared QUESTION_TYPE_LABELS mapping, like the rest of the app.
    expect(rows[1].querySelector('.rc-tag')?.textContent).toContain('Multiple choice');
  });

  it('shows the onboarding empty state for a brand-new workspace', () => {
    flushAll({
      recent: jobsPage([], 0),
      open: jobsPage([], 0),
      questions: { items: [], page: 0, size: 5, totalItems: 0, totalPages: 0 },
      skills: [],
      candidateStats: { candidates: 0, pendingInvitations: 0, acceptedApplications: 0 },
    });

    expect(element().querySelector('.rc-empty h3')?.textContent).toContain(
      'Welcome to your workspace',
    );
    expect(element().querySelectorAll('.ov-stat').length).toBe(0);
  });

  it('shows a human-readable error state with retry', () => {
    fixture.detectChanges();
    httpMock
      .expectOne((r) => r.url === `${BASE}/orgs/${ORG}/jobs` && r.params.get('size') === '5')
      .flush({ error: { code: 'INTERNAL' } }, { status: 500, statusText: 'Server Error' });
    // forkJoin fails fast; remaining requests are cancelled by unsubscription.
    httpMock
      .expectOne((r) => r.url === `${BASE}/orgs/${ORG}/jobs` && r.params.get('status') === 'OPEN');
    httpMock.expectOne((r) => r.url === `${BASE}/orgs/${ORG}/questions`);
    httpMock.expectOne((r) => r.url === `${BASE}/orgs/${ORG}/skills`);
    httpMock.expectOne((r) => r.url === `${BASE}/orgs/${ORG}/candidates/stats`);
    fixture.detectChanges();

    const error = element().querySelector('.rc-form-error');
    expect(error?.textContent).toContain('Unable to load your overview');
    expect(error?.querySelector('button')?.textContent).toContain('Retry');
  });
});
