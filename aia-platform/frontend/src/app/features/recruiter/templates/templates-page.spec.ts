import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { provideRouter } from '@angular/router';
import { environment } from '../../../../environments/environment';
import { apiErrorInterceptor } from '../../../core/interceptors/api-error.interceptor';
import { OrgContextService } from '../../../core/tenancy/org-context.service';
import { PipelineTemplate, PipelineTemplateDetail } from '../data/job.models';
import { TemplatesPage } from './templates-page';

const BASE = environment.apiBaseUrl;
const ORG = '01HZZZZZZZZZZZZZZZZZZZZZZZ';

function template(overrides: Partial<PipelineTemplate> = {}): PipelineTemplate {
  return {
    id: '01TPLAAAAAAAAAAAAAAAAAAAAA',
    name: 'Backend hiring flow',
    description: 'Screening, coding and system design',
    stepCount: 3,
    createdAt: '2026-08-01T10:00:00',
    ...overrides,
  };
}

function detail(): PipelineTemplateDetail {
  return {
    ...template(),
    steps: [
      { type: 'SCREENING', title: 'CV screen', durationSec: 900, config: null },
      { type: 'CODE', title: 'Coding task', durationSec: 5400, config: null },
      { type: 'SYSTEM_DESIGN', title: 'Architecture review', durationSec: null, config: null },
    ],
  };
}

describe('TemplatesPage', () => {
  let fixture: ComponentFixture<TemplatesPage>;
  let httpMock: HttpTestingController;

  async function setup(): Promise<void> {
    await TestBed.configureTestingModule({
      imports: [TemplatesPage],
      providers: [
        provideHttpClient(withInterceptors([apiErrorInterceptor])),
        provideHttpClientTesting(),
        provideRouter([]),
        { provide: OrgContextService, useValue: { orgId: () => ORG, activeOrg: () => null } },
      ],
    }).compileComponents();

    httpMock = TestBed.inject(HttpTestingController);
    fixture = TestBed.createComponent(TemplatesPage);
  }

  afterEach(() => httpMock.verify());

  function element(): HTMLElement {
    return fixture.nativeElement as HTMLElement;
  }

  function listUrl(): string {
    return `${BASE}/orgs/${ORG}/pipeline-templates`;
  }

  function flushList(body: PipelineTemplate[] = [template()]): void {
    fixture.detectChanges();
    httpMock.expectOne(listUrl()).flush(body);
    fixture.detectChanges();
  }

  it('shows a skeleton while loading — never a blank screen', async () => {
    await setup();
    fixture.detectChanges();
    expect(element().querySelectorAll('.rc-skeleton').length).toBeGreaterThan(0);
    httpMock.expectOne(listUrl()).flush([]);
  });

  it('renders the template list with name, description, step count and date', async () => {
    await setup();
    flushList();

    const text = element().textContent ?? '';
    expect(text).toContain('Backend hiring flow');
    expect(text).toContain('Screening, coding and system design');
    expect(text).toContain('3');
    expect(text).toContain('Aug 1, 2026');
    expect(element().querySelectorAll('.tpl-row').length).toBe(1);
  });

  it('shows the empty state pointing at the pipeline builder', async () => {
    await setup();
    flushList([]);

    expect(element().textContent).toContain('No templates yet');
    expect(element().textContent).toContain('Save one from a pipeline');
    const action = element().querySelector<HTMLAnchorElement>('a.rc-btn--primary');
    expect(action?.getAttribute('href')).toBe('/recruiter/jobs');
  });

  it('shows a recoverable error state when the list fails', async () => {
    await setup();
    fixture.detectChanges();
    httpMock
      .expectOne(listUrl())
      .flush({ message: 'boom' }, { status: 500, statusText: 'Server Error' });
    fixture.detectChanges();

    expect(element().textContent).toContain('Something went wrong');
    const retry = Array.from(element().querySelectorAll<HTMLButtonElement>('button')).find(
      (button) => button.textContent?.trim() === 'Try again',
    );
    expect(retry).toBeDefined();

    retry!.click();
    fixture.detectChanges();
    httpMock.expectOne(listUrl()).flush([template()]);
    fixture.detectChanges();
    expect(element().textContent).toContain('Backend hiring flow');
  });

  it('expanding a row lazily loads and renders the ordered steps', async () => {
    await setup();
    flushList();

    const row = element().querySelector<HTMLElement>('.tpl-row');
    row!.click();
    fixture.detectChanges();

    httpMock.expectOne(`${listUrl()}/${template().id}`).flush(detail());
    fixture.detectChanges();

    const steps = element().querySelectorAll('.tpl-step');
    expect(steps.length).toBe(3);
    const text = element().textContent ?? '';
    expect(text).toContain('CV screen');
    expect(text).toContain('15 min');
    expect(text).toContain('Coding task');
    expect(text).toContain('90 min');
    expect(text).toContain('No time limit');
    expect(text).toContain('System design');
  });

  it('collapses the row when toggled again', async () => {
    await setup();
    flushList();

    const row = element().querySelector<HTMLElement>('.tpl-row');
    row!.click();
    fixture.detectChanges();
    httpMock.expectOne(`${listUrl()}/${template().id}`).flush(detail());
    fixture.detectChanges();

    row!.click();
    fixture.detectChanges();
    expect(element().querySelector('.tpl-detail-row')).toBeNull();
  });

  it('deletes a template after an inline confirmation', async () => {
    await setup();
    flushList();

    const deleteButton = Array.from(
      element().querySelectorAll<HTMLButtonElement>('button'),
    ).find((button) => button.textContent?.trim() === 'Delete');
    deleteButton!.click();
    fixture.detectChanges();

    const confirm = Array.from(element().querySelectorAll<HTMLButtonElement>('button')).find(
      (button) => button.textContent?.trim() === 'Confirm delete',
    );
    expect(confirm).toBeDefined();
    confirm!.click();
    fixture.detectChanges();

    const request = httpMock.expectOne(`${listUrl()}/${template().id}`);
    expect(request.request.method).toBe('DELETE');
    request.flush(null, { status: 204, statusText: 'No Content' });
    fixture.detectChanges();

    expect(element().querySelectorAll('.tpl-row').length).toBe(0);
    expect(element().textContent).toContain('No templates yet');
  });

  it('keeps the template when the deletion is cancelled', async () => {
    await setup();
    flushList();

    const deleteButton = Array.from(
      element().querySelectorAll<HTMLButtonElement>('button'),
    ).find((button) => button.textContent?.trim() === 'Delete');
    deleteButton!.click();
    fixture.detectChanges();

    const cancel = Array.from(element().querySelectorAll<HTMLButtonElement>('button')).find(
      (button) => button.textContent?.trim() === 'Cancel',
    );
    cancel!.click();
    fixture.detectChanges();

    expect(element().querySelectorAll('.tpl-row').length).toBe(1);
    httpMock.expectNone(`${listUrl()}/${template().id}`);
  });

  it('keeps the list intact when the deletion fails', async () => {
    await setup();
    flushList();

    const deleteButton = Array.from(
      element().querySelectorAll<HTMLButtonElement>('button'),
    ).find((button) => button.textContent?.trim() === 'Delete');
    deleteButton!.click();
    fixture.detectChanges();
    const confirm = Array.from(element().querySelectorAll<HTMLButtonElement>('button')).find(
      (button) => button.textContent?.trim() === 'Confirm delete',
    );
    confirm!.click();
    fixture.detectChanges();

    httpMock
      .expectOne(`${listUrl()}/${template().id}`)
      .flush({ message: 'boom' }, { status: 500, statusText: 'Server Error' });
    fixture.detectChanges();

    expect(element().querySelectorAll('.tpl-row').length).toBe(1);
  });
});
