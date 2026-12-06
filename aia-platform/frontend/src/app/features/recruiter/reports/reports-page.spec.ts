import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { provideRouter } from '@angular/router';
import { environment } from '../../../../environments/environment';
import { apiErrorInterceptor } from '../../../core/interceptors/api-error.interceptor';
import { NotificationService } from '../../../core/services/notification.service';
import { OrgContextService } from '../../../core/tenancy/org-context.service';
import { ReportsPage } from './reports-page';

const BASE = environment.apiBaseUrl;
const ORG = '01HZZZZZZZZZZZZZZZZZZZZZZZ';
const JOB = '01JOBAAAAAAAAAAAAAAAAAAAAA';

describe('ReportsPage', () => {
  let fixture: ComponentFixture<ReportsPage>;
  let httpMock: HttpTestingController;
  let notifications: NotificationService;

  async function setup(): Promise<void> {
    await TestBed.configureTestingModule({
      imports: [ReportsPage],
      providers: [
        provideHttpClient(withInterceptors([apiErrorInterceptor])),
        provideHttpClientTesting(),
        provideRouter([]),
        { provide: OrgContextService, useValue: { orgId: () => ORG, activeOrg: () => null } },
      ],
    }).compileComponents();

    httpMock = TestBed.inject(HttpTestingController);
    notifications = TestBed.inject(NotificationService);
    fixture = TestBed.createComponent(ReportsPage);
  }

  afterEach(() => httpMock.verify());

  function element(): HTMLElement {
    return fixture.nativeElement as HTMLElement;
  }

  function exportUrl(): string {
    return `${BASE}/orgs/${ORG}/reports/applications/export`;
  }

  function pdfUrl(): string {
    return `${BASE}/orgs/${ORG}/reports/applications/pdf`;
  }

  function flushJobs(): void {
    fixture.detectChanges();
    httpMock
      .expectOne((r) => r.url === `${BASE}/orgs/${ORG}/jobs`)
      .flush({
        items: [{ id: JOB, title: 'Backend Engineer' }],
        page: 0,
        size: 100,
        totalItems: 1,
        totalPages: 1,
      });
    fixture.detectChanges();
  }

  function exportButton(): HTMLButtonElement {
    return Array.from(element().querySelectorAll<HTMLButtonElement>('button')).find((button) =>
      button.textContent?.includes('Export CSV'),
    )!;
  }

  function pdfButton(): HTMLButtonElement {
    return Array.from(element().querySelectorAll<HTMLButtonElement>('button')).find((button) =>
      button.textContent?.includes('Export PDF'),
    )!;
  }

  it('renders the export panel with job filter, date range and the columns documentation', async () => {
    await setup();
    flushJobs();

    const text = element().textContent ?? '';
    expect(text).toContain('Applications export');
    expect(text).toContain('What the export contains');
    expect(text).toContain('candidateFullName');
    expect(text).toContain('decidedBy');
    const jobSelect = element().querySelector<HTMLSelectElement>('select');
    expect(jobSelect?.textContent).toContain('All jobs');
    expect(jobSelect?.textContent).toContain('Backend Engineer');
    expect(element().querySelectorAll('input[type="date"]').length).toBe(2);
  });

  it('exports the CSV with the selected filters and downloads the file', async () => {
    await setup();
    flushJobs();

    const createUrl = spyOn(URL, 'createObjectURL').and.returnValue('blob:fake');
    const revoke = spyOn(URL, 'revokeObjectURL');
    const click = spyOn(HTMLAnchorElement.prototype, 'click');

    const jobSelect = element().querySelector<HTMLSelectElement>('select')!;
    jobSelect.value = JOB;
    jobSelect.dispatchEvent(new Event('change'));
    const dates = element().querySelectorAll<HTMLInputElement>('input[type="date"]');
    dates[0].value = '2026-08-01';
    dates[0].dispatchEvent(new Event('change'));
    dates[1].value = '2026-08-30';
    dates[1].dispatchEvent(new Event('change'));
    fixture.detectChanges();

    exportButton().click();
    fixture.detectChanges();

    const request = httpMock.expectOne((r) => r.url === exportUrl());
    expect(request.request.params.get('jobId')).toBe(JOB);
    expect(request.request.params.get('from')).toBe('2026-08-01');
    expect(request.request.params.get('to')).toBe('2026-08-30');
    expect(request.request.responseType).toBe('blob');
    request.flush(new Blob(['a,b\n1,2'], { type: 'text/csv' }), {
      headers: { 'Content-Disposition': 'attachment; filename="applications-august.csv"' },
    });
    fixture.detectChanges();

    expect(createUrl).toHaveBeenCalled();
    expect(click).toHaveBeenCalled();
    expect(revoke).toHaveBeenCalledWith('blob:fake');
    expect(
      notifications.notifications().some((n) => n.message.includes('applications-august.csv')),
    ).toBeTrue();
    expect(exportButton().disabled).toBeFalse();
  });

  it('falls back to a default filename when no Content-Disposition is present', async () => {
    await setup();
    flushJobs();

    spyOn(URL, 'createObjectURL').and.returnValue('blob:fake');
    spyOn(URL, 'revokeObjectURL');
    spyOn(HTMLAnchorElement.prototype, 'click');

    exportButton().click();
    fixture.detectChanges();
    httpMock.expectOne(exportUrl()).flush(new Blob(['a'], { type: 'text/csv' }));
    fixture.detectChanges();

    expect(
      notifications.notifications().some((n) => n.message.includes('applications-export-')),
    ).toBeTrue();
  });

  it('shows a loading state on the button while exporting', async () => {
    await setup();
    flushJobs();

    exportButton().click();
    fixture.detectChanges();

    const button = Array.from(element().querySelectorAll<HTMLButtonElement>('button')).find(
      (candidate) => candidate.textContent?.includes('Exporting…'),
    );
    expect(button).toBeDefined();
    expect(button!.disabled).toBeTrue();

    httpMock.expectOne(exportUrl()).flush(new Blob(['a'], { type: 'text/csv' }));
  });

  it('notifies an error when the export fails', async () => {
    await setup();
    flushJobs();

    exportButton().click();
    fixture.detectChanges();
    httpMock
      .expectOne(exportUrl())
      .flush(new Blob(['nope']), { status: 500, statusText: 'Server Error' });
    fixture.detectChanges();

    expect(
      notifications.notifications().some((n) => n.kind === 'error' && n.message.includes('export')),
    ).toBeTrue();
    expect(exportButton().disabled).toBeFalse();
  });

  it('rejects an inverted date range before any request', async () => {
    await setup();
    flushJobs();

    const dates = element().querySelectorAll<HTMLInputElement>('input[type="date"]');
    dates[0].value = '2026-08-30';
    dates[0].dispatchEvent(new Event('change'));
    dates[1].value = '2026-08-01';
    dates[1].dispatchEvent(new Event('change'));
    fixture.detectChanges();

    exportButton().click();
    fixture.detectChanges();

    expect(element().textContent).toContain('must be on or before');
    httpMock.expectNone(exportUrl());
  });

  it('keeps the export usable when the job list fails to load', async () => {
    await setup();
    fixture.detectChanges();
    httpMock
      .expectOne((r) => r.url === `${BASE}/orgs/${ORG}/jobs`)
      .flush({ message: 'boom' }, { status: 500, statusText: 'Server Error' });
    fixture.detectChanges();

    expect(element().textContent).toContain('The job list could not be loaded');
    expect(exportButton().disabled).toBeFalse();
  });

  it('exports the PDF with the shared filters and downloads the file', async () => {
    await setup();
    flushJobs();

    const createUrl = spyOn(URL, 'createObjectURL').and.returnValue('blob:fake');
    const revoke = spyOn(URL, 'revokeObjectURL');
    const click = spyOn(HTMLAnchorElement.prototype, 'click');

    const jobSelect = element().querySelector<HTMLSelectElement>('select')!;
    jobSelect.value = JOB;
    jobSelect.dispatchEvent(new Event('change'));
    const dates = element().querySelectorAll<HTMLInputElement>('input[type="date"]');
    dates[0].value = '2026-08-01';
    dates[0].dispatchEvent(new Event('change'));
    dates[1].value = '2026-08-30';
    dates[1].dispatchEvent(new Event('change'));
    fixture.detectChanges();

    pdfButton().click();
    fixture.detectChanges();

    const request = httpMock.expectOne((r) => r.url === pdfUrl());
    expect(request.request.params.get('jobId')).toBe(JOB);
    expect(request.request.params.get('from')).toBe('2026-08-01');
    expect(request.request.params.get('to')).toBe('2026-08-30');
    expect(request.request.responseType).toBe('blob');
    request.flush(new Blob(['%PDF-fake'], { type: 'application/pdf' }), {
      headers: { 'Content-Disposition': 'attachment; filename="applications-report.pdf"' },
    });
    fixture.detectChanges();

    expect(createUrl).toHaveBeenCalled();
    expect(click).toHaveBeenCalled();
    expect(revoke).toHaveBeenCalledWith('blob:fake');
    expect(
      notifications.notifications().some((n) => n.message.includes('applications-report.pdf')),
    ).toBeTrue();
    expect(pdfButton().disabled).toBeFalse();
  });

  it('notifies an error when the PDF export fails and re-enables the button', async () => {
    await setup();
    flushJobs();

    pdfButton().click();
    fixture.detectChanges();
    httpMock
      .expectOne(pdfUrl())
      .flush(new Blob(['nope']), { status: 500, statusText: 'Server Error' });
    fixture.detectChanges();

    expect(
      notifications
        .notifications()
        .some((n) => n.kind === 'error' && n.message.toLowerCase().includes('pdf')),
    ).toBeTrue();
    expect(pdfButton().disabled).toBeFalse();
  });
});
