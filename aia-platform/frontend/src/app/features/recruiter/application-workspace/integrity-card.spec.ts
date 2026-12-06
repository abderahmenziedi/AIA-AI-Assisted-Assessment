import { TestBed, ComponentFixture } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { provideHttpClientTesting } from '@angular/common/http/testing';
import { HttpTestingController } from '@angular/common/http/testing';
import { environment } from '../../../../environments/environment';
import { OrgContextService } from '../../../core/tenancy/org-context.service';
import { IntegrityCard } from './integrity-card';
import { SessionIntegrityView } from '../data/integrity.models';

const BASE = environment.apiBaseUrl;
const ORG = 'org-01';

function integrityView(): SessionIntegrityView {
  return {
    sessionId: 'sess-01',
    openAlerts: 1,
    dismissedAlerts: 0,
    confirmedAlerts: 0,
    riskLevel: 1,
    alerts: [
      {
        id: 'alert-01',
        ruleType: 'TAB_SWITCH',
        severity: 'MEDIUM',
        status: 'OPEN',
        count: 5,
        createdAt: '2026-09-08T10:00:00Z',
        resolvedAt: null,
        resolutionNotes: null,
      },
    ],
  };
}

describe('IntegrityCard', () => {
  let fixture: ComponentFixture<IntegrityCard>;
  let component: IntegrityCard;
  let httpMock: HttpTestingController;

  beforeEach(async () => {
    const orgContext = { orgId: () => ORG };
    await TestBed.configureTestingModule({
      imports: [IntegrityCard],
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        { provide: OrgContextService, useValue: orgContext },
      ],
    }).compileComponents();

    fixture = TestBed.createComponent(IntegrityCard);
    component = fixture.componentInstance;
    httpMock = TestBed.inject(HttpTestingController);
    fixture.componentRef.setInput('integrity', integrityView());
  });

  afterEach(() => httpMock.verify());

  it('renders the risk badge and the alert list from the store input', () => {
    fixture.detectChanges();
    const el: HTMLElement = fixture.nativeElement;
    expect(el.textContent).toContain('Integrity signals');
    expect(el.textContent).toContain('Left the window');
    expect(el.textContent).toContain('seen 5×');
  });

  it('resolves an alert as dismissed through the API', () => {
    fixture.detectChanges();
    component.resolve(component.integrity()!.alerts[0], 'DISMISSED');

    const req = httpMock.expectOne(
      `${BASE}/orgs/${ORG}/integrity-alerts/alert-01/resolve`,
    );
    expect(req.request.method).toBe('POST');
    expect(req.request.body).toEqual({ decision: 'DISMISSED', notes: undefined });
    req.flush({ ...integrityView().alerts[0], status: 'DISMISSED' });

    expect(component.busyAlertId()).toBeNull();
  });

  it('shows an empty state when there are no alerts', () => {
    fixture.componentRef.setInput('integrity', {
      sessionId: 'sess-01',
      openAlerts: 0,
      dismissedAlerts: 0,
      confirmedAlerts: 0,
      riskLevel: 0,
      alerts: [],
    });
    fixture.detectChanges();
    const el: HTMLElement = fixture.nativeElement;
    expect(el.textContent).toContain('No behavior signals');
  });
});
