import { ComponentFixture, TestBed, fakeAsync, tick } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { provideRouter } from '@angular/router';
import { environment } from '../../../../environments/environment';
import { OrgContextService } from '../../../core/tenancy/org-context.service';
import { PageResponse } from '../data/job.models';
import { CandidateSummary } from '../data/candidate.models';
import { CandidatesListPage } from './candidates-list-page';

const BASE = environment.apiBaseUrl;
const ORG = '01HZZZZZZZZZZZZZZZZZZZZZZZ';

function pageOf(items: CandidateSummary[]): PageResponse<CandidateSummary> {
  return { items, page: 0, size: 15, totalItems: items.length, totalPages: 1 };
}

function candidate(overrides: Partial<CandidateSummary> = {}): CandidateSummary {
  return {
    id: '01CANDAAAAAAAAAAAAAAAAAAAA',
    fullName: 'Jane Doe',
    email: 'jane.doe@example.com',
    applicationCount: 2,
    lastActivityAt: '2026-08-21T10:00:00',
    createdAt: '2026-08-20T10:00:00',
    ...overrides,
  };
}

describe('CandidatesListPage', () => {
  let fixture: ComponentFixture<CandidatesListPage>;
  let httpMock: HttpTestingController;

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [CandidatesListPage],
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([]),
        { provide: OrgContextService, useValue: { orgId: () => ORG, activeOrg: () => null } },
      ],
    }).compileComponents();

    httpMock = TestBed.inject(HttpTestingController);
    fixture = TestBed.createComponent(CandidatesListPage);
  });

  afterEach(() => httpMock.verify());

  function element(): HTMLElement {
    return fixture.nativeElement as HTMLElement;
  }

  it('shows skeletons while loading, then renders candidate rows', () => {
    fixture.detectChanges();
    expect(element().querySelector('.cdl__skeletons')).toBeTruthy();

    httpMock
      .expectOne((r) => r.url === `${BASE}/orgs/${ORG}/candidates`)
      .flush(pageOf([candidate(), candidate({ id: '01CANDBBBBBBBBBBBBBBBBBBBB', fullName: 'John Roe', lastActivityAt: null })]));
    fixture.detectChanges();

    const rows = element().querySelectorAll('tbody tr');
    expect(rows.length).toBe(2);
    expect(rows[0].textContent).toContain('Jane Doe');
    expect(rows[0].textContent).toContain('jane.doe@example.com');
    expect(rows[0].textContent).toContain('2');
    expect(rows[1].textContent).toContain('—');
  });

  it('shows the empty state when no candidates exist', () => {
    fixture.detectChanges();
    httpMock.expectOne((r) => r.url === `${BASE}/orgs/${ORG}/candidates`).flush(pageOf([]));
    fixture.detectChanges();

    const empty = element().querySelector('.rc-empty');
    expect(empty?.textContent).toContain('No candidates yet');
  });

  it('debounces the name/email search and resets to the first page', fakeAsync(() => {
    fixture.detectChanges();
    httpMock
      .expectOne((r) => r.url === `${BASE}/orgs/${ORG}/candidates`)
      .flush(pageOf([candidate()]));
    fixture.detectChanges();

    fixture.componentInstance.onSearchInput('jane');
    tick(250);

    const searched = httpMock.expectOne((r) => r.params.get('q') === 'jane');
    expect(searched.request.params.get('page')).toBe('0');
    searched.flush(pageOf([]));
    tick();
    fixture.detectChanges();
    expect(element().querySelector('.rc-empty')?.textContent).toContain('No matching candidates');
  }));

  it('shows an error state with retry when the request fails', () => {
    fixture.detectChanges();
    httpMock
      .expectOne((r) => r.url === `${BASE}/orgs/${ORG}/candidates`)
      .flush({ error: {} }, { status: 500, statusText: 'Server Error' });
    fixture.detectChanges();

    expect(element().querySelector('.rc-form-error')?.textContent).toContain('could not be loaded');

    (element().querySelector('.rc-form-error button') as HTMLButtonElement).click();
    httpMock
      .expectOne((r) => r.url === `${BASE}/orgs/${ORG}/candidates`)
      .flush(pageOf([candidate()]));
    fixture.detectChanges();
    expect(element().querySelectorAll('tbody tr').length).toBe(1);
  });
});
