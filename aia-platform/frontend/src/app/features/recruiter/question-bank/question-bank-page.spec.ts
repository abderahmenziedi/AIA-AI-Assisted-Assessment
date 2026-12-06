import { ComponentFixture, TestBed, fakeAsync, tick } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { provideRouter } from '@angular/router';
import { environment } from '../../../../environments/environment';
import { OrgContextService } from '../../../core/tenancy/org-context.service';
import { PageResponse } from '../data/job.models';
import { QuestionSummary } from '../data/question.models';
import { QuestionBankPage } from './question-bank-page';

const BASE = environment.apiBaseUrl;
const ORG = '01HZZZZZZZZZZZZZZZZZZZZZZZ';

function pageOf(items: QuestionSummary[]): PageResponse<QuestionSummary> {
  return { items, page: 0, size: 20, totalItems: items.length, totalPages: 1 };
}

function question(overrides: Partial<QuestionSummary> = {}): QuestionSummary {
  return {
    id: '01QAAAAAAAAAAAAAAAAAAAAAAA',
    type: 'QCM',
    lifecycle: 'ACTIVE',
    antiCheatLevel: 'MEDIUM',
    title: 'Spring dependency injection',
    difficulty: 2,
    tags: ['java', 'spring'],
    skills: ['Spring Boot'],
    currentVersionNo: 1,
    draftVersionNo: null,
    versionCount: 1,
    createdAt: '2026-08-20T10:00:00',
    updatedAt: null,
    ...overrides,
  };
}

describe('QuestionBankPage', () => {
  let fixture: ComponentFixture<QuestionBankPage>;
  let httpMock: HttpTestingController;

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [QuestionBankPage],
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([]),
        { provide: OrgContextService, useValue: { orgId: () => ORG, activeOrg: () => null } },
      ],
    }).compileComponents();

    httpMock = TestBed.inject(HttpTestingController);
    fixture = TestBed.createComponent(QuestionBankPage);
  });

  afterEach(() => httpMock.verify());

  function element(): HTMLElement {
    return fixture.nativeElement as HTMLElement;
  }

  function flushSkills(): void {
    httpMock.expectOne((r) => r.url === `${BASE}/orgs/${ORG}/skills`).flush([]);
  }

  function initWith(items: QuestionSummary[]): void {
    fixture.detectChanges();
    httpMock.expectOne((r) => r.url === `${BASE}/orgs/${ORG}/questions`).flush(pageOf(items));
    flushSkills();
    fixture.detectChanges();
  }

  it('renders question rows with type, difficulty, skills and version status', () => {
    initWith([
      question(),
      question({
        id: '01QBBBBBBBBBBBBBBBBBBBBBBB',
        title: 'Fix the memory leak',
        type: 'DEBUG',
        lifecycle: 'DRAFT',
        difficulty: 3,
        currentVersionNo: null,
        draftVersionNo: 1,
        skills: [],
      }),
    ]);

    const rows = element().querySelectorAll('tbody tr');
    expect(rows.length).toBe(2);
    expect(rows[0].textContent).toContain('Spring dependency injection');
    expect(rows[0].textContent).toContain('Multiple choice');
    expect(rows[0].textContent).toContain('Intermediate');
    expect(rows[0].textContent).toContain('Spring Boot');
    expect(rows[0].textContent).toContain('v1 published');
    expect(rows[1].textContent).toContain('Debug task');
    expect(rows[1].textContent).toContain('Draft');
  });

  it('shows an empty state with a call to action when the bank is empty', () => {
    initWith([]);

    const empty = element().querySelector('.rc-empty');
    expect(empty?.textContent).toContain('Your question bank is empty');
    expect(empty?.querySelector('a')?.textContent).toContain('Create a question');
  });

  it('shows an error state with retry when the list fails', () => {
    fixture.detectChanges();
    httpMock
      .expectOne((r) => r.url === `${BASE}/orgs/${ORG}/questions`)
      .flush({ error: {} }, { status: 500, statusText: 'Server Error' });
    flushSkills();
    fixture.detectChanges();

    expect(element().textContent).toContain('could not be loaded');
    (element().querySelector('.rc-empty button') as HTMLButtonElement).click();
    httpMock
      .expectOne((r) => r.url === `${BASE}/orgs/${ORG}/questions`)
      .flush(pageOf([question()]));
    fixture.detectChanges();
    expect(element().querySelectorAll('tbody tr').length).toBe(1);
  });

  it('debounces search and resets to the first page', fakeAsync(() => {
    initWith([question()]);

    fixture.componentInstance.onSearchInput('spring');
    tick(320);

    const searched = httpMock.expectOne((r) => r.params.get('q') === 'spring');
    expect(searched.request.params.get('page')).toBe('0');
    searched.flush(pageOf([]));
    tick();
  }));

  it('filters by type, difficulty and status', () => {
    initWith([question()]);

    fixture.componentInstance.typeFilter.set('CODE');
    fixture.componentInstance.onFilterChange();
    httpMock.expectOne((r) => r.params.get('type') === 'CODE').flush(pageOf([]));

    fixture.componentInstance.difficultyFilter.set('3');
    fixture.componentInstance.onFilterChange();
    httpMock
      .expectOne((r) => r.params.get('difficulty') === '3' && r.params.get('type') === 'CODE')
      .flush(pageOf([]));

    fixture.componentInstance.statusFilter.set('ARCHIVED');
    fixture.componentInstance.onFilterChange();
    httpMock.expectOne((r) => r.params.get('status') === 'ARCHIVED').flush(pageOf([]));
    fixture.detectChanges();

    // A filtered empty result offers to clear the filters.
    expect(element().querySelector('.rc-empty')?.textContent).toContain('No matching questions');
  });

  it('paginates with previous/next controls', () => {
    fixture.detectChanges();
    httpMock
      .expectOne((r) => r.url === `${BASE}/orgs/${ORG}/questions`)
      .flush({ items: [question()], page: 0, size: 20, totalItems: 45, totalPages: 3 });
    flushSkills();
    fixture.detectChanges();

    expect(element().textContent).toContain('Page 1 of 3');
    const next = element().querySelectorAll('.qb-pagination .rc-btn')[1] as HTMLButtonElement;
    next.click();
    httpMock
      .expectOne((r) => r.params.get('page') === '1')
      .flush({ items: [question()], page: 1, size: 20, totalItems: 45, totalPages: 3 });
    fixture.detectChanges();
    expect(element().textContent).toContain('Page 2 of 3');
  });
});
