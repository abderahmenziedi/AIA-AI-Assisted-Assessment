import { ComponentFixture, TestBed, fakeAsync, tick } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { provideRouter } from '@angular/router';
import { environment } from '../../../../environments/environment';
import { OrgContextService } from '../../../core/tenancy/org-context.service';
import { JobSummary, PageResponse } from '../data/job.models';
import { JobsListPage } from './jobs-list-page';

const BASE = environment.apiBaseUrl;
const ORG = '01HZZZZZZZZZZZZZZZZZZZZZZZ';

function pageOf(items: JobSummary[]): PageResponse<JobSummary> {
  return { items, page: 0, size: 15, totalItems: items.length, totalPages: 1 };
}

function jobSummary(overrides: Partial<JobSummary> = {}): JobSummary {
  return {
    id: '01JOBAAAAAAAAAAAAAAAAAAAAA',
    title: 'Backend Engineer',
    status: 'OPEN',
    archived: false,
    seniorityLevel: 'SENIOR',
    location: 'Paris',
    pipelineState: 'ACTIVE',
    createdAt: '2026-08-20T10:00:00',
    updatedAt: null,
    ...overrides,
  };
}

describe('JobsListPage', () => {
  let fixture: ComponentFixture<JobsListPage>;
  let httpMock: HttpTestingController;

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [JobsListPage],
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([]),
        { provide: OrgContextService, useValue: { orgId: () => ORG, activeOrg: () => null } },
      ],
    }).compileComponents();

    httpMock = TestBed.inject(HttpTestingController);
    fixture = TestBed.createComponent(JobsListPage);
  });

  afterEach(() => httpMock.verify());

  function element(): HTMLElement {
    return fixture.nativeElement as HTMLElement;
  }

  it('shows skeletons while loading, then renders the job rows with real candidate counts', () => {
    fixture.detectChanges();
    expect(element().querySelector('.jobs__skeletons')).toBeTruthy();

    httpMock
      .expectOne((r) => r.url === `${BASE}/orgs/${ORG}/jobs`)
      .flush(pageOf([jobSummary(), jobSummary({ id: '01JOBBBBBBBBBBBBBBBBBBBBBB', title: 'Data Engineer', pipelineState: 'NONE' })]));
    fixture.detectChanges();

    const rows = element().querySelectorAll('tbody tr');
    expect(rows.length).toBe(2);
    expect(rows[0].textContent).toContain('Backend Engineer');
    expect(rows[0].textContent).toContain('Active');
    // Counts are still loading — honest placeholder until real data lands.
    expect(rows[0].textContent).toContain('—');

    httpMock
      .expectOne((r) => r.url === `${BASE}/orgs/${ORG}/applications/counts`)
      .flush([{ jobId: '01JOBAAAAAAAAAAAAAAAAAAAAA', count: 12 }]);
    fixture.detectChanges();

    const refreshed = element().querySelectorAll('tbody tr');
    expect(refreshed[0].textContent).toContain('12');
    // Jobs absent from the counts response have zero applications.
    expect(refreshed[1].textContent).toContain('0');
  });

  it('shows the empty state with a call to action when no jobs exist', () => {
    fixture.detectChanges();
    httpMock.expectOne((r) => r.url === `${BASE}/orgs/${ORG}/jobs`).flush(pageOf([]));
    fixture.detectChanges();

    const empty = element().querySelector('.rc-empty');
    expect(empty?.textContent).toContain('No jobs yet');
    expect(empty?.querySelector('button')?.textContent).toContain('Create a job');
  });

  it('shows an error state with retry when the request fails', () => {
    fixture.detectChanges();
    httpMock
      .expectOne((r) => r.url === `${BASE}/orgs/${ORG}/jobs`)
      .flush({ error: {} }, { status: 500, statusText: 'Server Error' });
    fixture.detectChanges();

    expect(element().querySelector('.rc-form-error')?.textContent).toContain(
      'could not be loaded',
    );

    // Retry issues a fresh request.
    (element().querySelector('.rc-form-error button') as HTMLButtonElement).click();
    httpMock.expectOne((r) => r.url === `${BASE}/orgs/${ORG}/jobs`).flush(pageOf([jobSummary()]));
    httpMock.expectOne((r) => r.url === `${BASE}/orgs/${ORG}/applications/counts`).flush([]);
    fixture.detectChanges();
    expect(element().querySelectorAll('tbody tr').length).toBe(1);
  });

  it('debounces the title search and resets to the first page', fakeAsync(() => {
    fixture.detectChanges();
    httpMock.expectOne((r) => r.url === `${BASE}/orgs/${ORG}/jobs`).flush(pageOf([jobSummary()]));
    httpMock.expectOne((r) => r.url === `${BASE}/orgs/${ORG}/applications/counts`).flush([]);
    fixture.detectChanges();

    fixture.componentInstance.onSearchInput('backend');
    tick(250);

    const searched = httpMock.expectOne((r) => r.params.get('q') === 'backend');
    expect(searched.request.params.get('page')).toBe('0');
    searched.flush(pageOf([]));
    tick();
  }));

  it('filters by status', () => {
    fixture.detectChanges();
    httpMock.expectOne((r) => r.url === `${BASE}/orgs/${ORG}/jobs`).flush(pageOf([jobSummary()]));
    httpMock.expectOne((r) => r.url === `${BASE}/orgs/${ORG}/applications/counts`).flush([]);

    fixture.componentInstance.onStatusFilter('OPEN');
    httpMock.expectOne((r) => r.params.get('status') === 'OPEN').flush(pageOf([]));
  });
});
