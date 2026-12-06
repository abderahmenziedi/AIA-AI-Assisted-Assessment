import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { ActivatedRoute, provideRouter } from '@angular/router';
import { environment } from '../../../../environments/environment';
import { OrgContextService } from '../../../core/tenancy/org-context.service';
import { Job } from '../data/job.models';
import { JobWorkspacePage } from './job-workspace-page';

const BASE = environment.apiBaseUrl;
const ORG = '01HZZZZZZZZZZZZZZZZZZZZZZZ';
const JOB_ID = '01JOBAAAAAAAAAAAAAAAAAAAAA';

function job(overrides: Partial<Job> = {}): Job {
  return {
    id: JOB_ID,
    title: 'Backend Engineer',
    description: null,
    seniorityLevel: null,
    location: null,
    stack: [],
    salaryRange: null,
    status: 'DRAFT',
    archived: false,
    archivedAt: null,
    pipelineState: 'NONE',
    createdAt: '2026-08-20T10:00:00',
    updatedAt: null,
    ...overrides,
  };
}

describe('JobWorkspacePage', () => {
  let fixture: ComponentFixture<JobWorkspacePage>;
  let httpMock: HttpTestingController;

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [JobWorkspacePage],
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([]),
        { provide: OrgContextService, useValue: { orgId: () => ORG, activeOrg: () => null } },
        {
          provide: ActivatedRoute,
          useValue: { snapshot: { paramMap: new Map([['jobId', JOB_ID]]) } },
        },
      ],
    }).compileComponents();

    httpMock = TestBed.inject(HttpTestingController);
    fixture = TestBed.createComponent(JobWorkspacePage);
  });

  afterEach(() => httpMock.verify());

  function element(): HTMLElement {
    return fixture.nativeElement as HTMLElement;
  }

  it('loads the job and renders header, status badge and all workspace tabs', () => {
    fixture.detectChanges();
    httpMock.expectOne(`${BASE}/orgs/${ORG}/jobs/${JOB_ID}`).flush(job());
    fixture.detectChanges();

    expect(element().querySelector('.rc-page__title')?.textContent).toContain('Backend Engineer');
    expect(element().querySelector('.rc-badge')?.textContent).toContain('Draft');
    const tabs = Array.from(element().querySelectorAll('.workspace__tab')).map(
      (tab) => tab.textContent?.trim(),
    );
    expect(tabs).toEqual(['Overview', 'Pipeline', 'Candidates', 'Analytics', 'Settings']);
  });

  it('offers only the legal status transitions (DRAFT → OPEN)', () => {
    fixture.detectChanges();
    httpMock.expectOne(`${BASE}/orgs/${ORG}/jobs/${JOB_ID}`).flush(job());
    fixture.detectChanges();

    const actions = Array.from(element().querySelectorAll('.workspace__actions button')).map(
      (button) => button.textContent?.trim(),
    );
    expect(actions).toEqual(['Open job']);
  });

  it('applies a status transition through the API', () => {
    fixture.detectChanges();
    httpMock.expectOne(`${BASE}/orgs/${ORG}/jobs/${JOB_ID}`).flush(job());
    fixture.detectChanges();

    (element().querySelector('.workspace__actions button') as HTMLButtonElement).click();
    const request = httpMock.expectOne(`${BASE}/orgs/${ORG}/jobs/${JOB_ID}/status`);
    expect(request.request.body).toEqual({ status: 'OPEN' });
    request.flush(job({ status: 'OPEN' }));
    fixture.detectChanges();

    expect(element().querySelector('.rc-badge')?.textContent).toContain('Open');
    const actions = Array.from(element().querySelectorAll('.workspace__actions button')).map(
      (button) => button.textContent?.trim(),
    );
    expect(actions).toEqual(['Pause', 'Close']);
  });

  it('shows a designed not-found state and no status actions for missing jobs', () => {
    fixture.detectChanges();
    httpMock
      .expectOne(`${BASE}/orgs/${ORG}/jobs/${JOB_ID}`)
      .flush({ error: {} }, { status: 404, statusText: 'Not Found' });
    fixture.detectChanges();

    expect(element().textContent).toContain('does not exist in your organization');
    expect(element().querySelectorAll('.workspace__actions button').length).toBe(0);
  });

  it('hides transitions for archived jobs', () => {
    fixture.detectChanges();
    httpMock
      .expectOne(`${BASE}/orgs/${ORG}/jobs/${JOB_ID}`)
      .flush(job({ archived: true, archivedAt: '2026-08-21T09:00:00', status: 'CLOSED' }));
    fixture.detectChanges();

    expect(element().querySelector('.rc-badge--archived')?.textContent).toContain('Archived');
    expect(element().querySelectorAll('.workspace__actions button').length).toBe(0);
  });
});
