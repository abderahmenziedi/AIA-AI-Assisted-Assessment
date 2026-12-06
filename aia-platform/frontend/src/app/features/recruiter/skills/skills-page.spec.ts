import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { environment } from '../../../../environments/environment';
import { apiErrorInterceptor } from '../../../core/interceptors/api-error.interceptor';
import { OrgContextService } from '../../../core/tenancy/org-context.service';
import { Skill } from '../data/question.models';
import { SkillsPage } from './skills-page';

const BASE = environment.apiBaseUrl;
const ORG = '01HZZZZZZZZZZZZZZZZZZZZZZZ';
const SKILLS_URL = `${BASE}/orgs/${ORG}/skills`;

function skill(overrides: Partial<Skill> = {}): Skill {
  return {
    id: '01SKAAAAAAAAAAAAAAAAAAAAAA',
    name: 'Java',
    slug: 'java',
    category: 'Backend',
    description: null,
    archived: false,
    createdAt: '2026-08-20T10:00:00',
    updatedAt: null,
    ...overrides,
  };
}

describe('SkillsPage', () => {
  let fixture: ComponentFixture<SkillsPage>;
  let component: SkillsPage;
  let httpMock: HttpTestingController;

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [SkillsPage],
      providers: [
        provideHttpClient(withInterceptors([apiErrorInterceptor])),
        provideHttpClientTesting(),
        { provide: OrgContextService, useValue: { orgId: () => ORG, activeOrg: () => null } },
      ],
    }).compileComponents();

    httpMock = TestBed.inject(HttpTestingController);
    fixture = TestBed.createComponent(SkillsPage);
    component = fixture.componentInstance;
  });

  afterEach(() => httpMock.verify());

  function element(): HTMLElement {
    return fixture.nativeElement as HTMLElement;
  }

  function initWith(skills: Skill[]): void {
    fixture.detectChanges();
    httpMock.expectOne((r) => r.url === SKILLS_URL).flush(skills);
    fixture.detectChanges();
  }

  it('lists skills and hides archived ones by default', () => {
    initWith([
      skill(),
      skill({ id: '01SKBBBBBBBBBBBBBBBBBBBBBB', name: 'COBOL', archived: true }),
    ]);

    const rows = element().querySelectorAll('tbody tr');
    expect(rows.length).toBe(1);
    expect(rows[0].textContent).toContain('Java');

    component.showArchived.set(true);
    fixture.detectChanges();
    expect(element().querySelectorAll('tbody tr').length).toBe(2);
  });

  it('creates a skill through the inline form', () => {
    initWith([]);
    expect(element().querySelector('.rc-empty')?.textContent).toContain('No skills yet');

    component.openCreate();
    component.name.set('Spring Boot');
    component.category.set('Backend');
    component.submit();

    const create = httpMock.expectOne(SKILLS_URL);
    expect(create.request.method).toBe('POST');
    expect(create.request.body).toEqual({
      name: 'Spring Boot',
      category: 'Backend',
      description: null,
    });
    create.flush(skill({ name: 'Spring Boot', slug: 'spring-boot' }));
    // The page reloads the list after a save.
    httpMock.expectOne((r) => r.url === SKILLS_URL).flush([skill({ name: 'Spring Boot' })]);
    fixture.detectChanges();

    expect(element().querySelectorAll('tbody tr').length).toBe(1);
  });

  it('surfaces duplicate-name conflicts inside the form', () => {
    initWith([skill()]);

    component.openCreate();
    component.name.set('Java');
    component.submit();
    httpMock
      .expectOne(SKILLS_URL)
      .flush({ error: { code: 'CONFLICT' } }, { status: 409, statusText: 'Conflict' });
    fixture.detectChanges();

    expect(element().querySelector('.rc-form-error')?.textContent).toContain('already exists');
    // The form stays open so the user can correct the name.
    expect(component.formOpen()).toBeTrue();
  });

  it('archives and restores a skill', () => {
    initWith([skill()]);

    component.archive(skill());
    httpMock
      .expectOne(`${SKILLS_URL}/${skill().id}/archive`)
      .flush(skill({ archived: true }));
    httpMock.expectOne((r) => r.url === SKILLS_URL).flush([skill({ archived: true })]);
    fixture.detectChanges();

    component.showArchived.set(true);
    fixture.detectChanges();
    expect(element().textContent).toContain('Archived');

    component.restore(skill({ archived: true }));
    httpMock.expectOne(`${SKILLS_URL}/${skill().id}/restore`).flush(skill());
    httpMock.expectOne((r) => r.url === SKILLS_URL).flush([skill()]);
  });

  it('filters skills client-side by search text', () => {
    initWith([skill(), skill({ id: '01SKCCCCCCCCCCCCCCCCCCCCCC', name: 'Angular', category: 'Frontend' })]);

    component.search.set('ang');
    fixture.detectChanges();
    const rows = element().querySelectorAll('tbody tr');
    expect(rows.length).toBe(1);
    expect(rows[0].textContent).toContain('Angular');
  });
});
