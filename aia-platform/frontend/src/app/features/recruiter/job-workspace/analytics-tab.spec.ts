import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { provideRouter } from '@angular/router';
import { signal } from '@angular/core';
import { environment } from '../../../../environments/environment';
import { apiErrorInterceptor } from '../../../core/interceptors/api-error.interceptor';
import { OrgContextService } from '../../../core/tenancy/org-context.service';
import {
  AnalyticsFunnel,
  AnalyticsOverview,
  DecisionAnalytics,
  ScoreAnalytics,
  SkillAnalytics,
} from '../analytics/analytics.models';
import { JobAnalyticsTab } from './analytics-tab';
import { JobWorkspaceStore } from './job-workspace.store';

const BASE = environment.apiBaseUrl;
const ORG = '01HZZZZZZZZZZZZZZZZZZZZZZZ';
const JOB = '01JOBAAAAAAAAAAAAAAAAAAAAA';
const PERIOD = { from: '2026-07-26', to: '2026-08-24' };

function overview(overrides: Partial<AnalyticsOverview> = {}): AnalyticsOverview {
  return {
    period: PERIOD,
    hasAnyData: true,
    applications: 6,
    invited: 6,
    started: 5,
    completed: 4,
    expired: 0,
    evaluated: 4,
    manualReviewPending: 1,
    decided: 2,
    completionRate: 80.0,
    evaluationRate: 100.0,
    decisionRate: 50.0,
    averageScore: 71.25,
    completionTime: {
      completedCount: 4,
      averageSeconds: 1800,
      medianSeconds: 1740,
      p90Seconds: 2400,
    },
    previousPeriod: { applications: 0, completed: 0, averageScore: null },
    ...overrides,
  };
}

function funnel(): AnalyticsFunnel {
  return {
    period: PERIOD,
    stages: [
      { key: 'applications', label: 'Applications', count: 6, conversionPercent: null },
      { key: 'invited', label: 'Invited', count: 6, conversionPercent: 100.0 },
      { key: 'started', label: 'Started', count: 5, conversionPercent: 83.33 },
      { key: 'completed', label: 'Completed', count: 4, conversionPercent: 80.0 },
      { key: 'evaluated', label: 'Evaluated', count: 4, conversionPercent: 100.0 },
      { key: 'decided', label: 'Decided', count: 2, conversionPercent: 50.0 },
    ],
    steps: [
      { order: 1, title: 'Knowledge check', type: 'QCM', reached: 5, completed: 4 },
      { order: 2, title: 'Reasoning', type: 'QROC', reached: 4, completed: 4 },
    ],
  };
}

function scores(): ScoreAnalytics {
  return {
    period: PERIOD,
    evaluatedApplications: 4,
    averageScore: 71.25,
    buckets: [
      { label: '0–20', fromInclusive: 0, toInclusive: 20, count: 0 },
      { label: '21–40', fromInclusive: 21, toInclusive: 40, count: 0 },
      { label: '41–60', fromInclusive: 41, toInclusive: 60, count: 1 },
      { label: '61–80', fromInclusive: 61, toInclusive: 80, count: 2 },
      { label: '81–100', fromInclusive: 81, toInclusive: 100, count: 1 },
    ],
    trend: [],
  };
}

function decisions(): DecisionAnalytics {
  return {
    period: PERIOD,
    decided: 2,
    hire: 1,
    maybe: 1,
    noHire: 0,
    hireRate: 50.0,
    noHireRate: 0.0,
    decisionRate: 50.0,
  };
}

function skills(): SkillAnalytics {
  return {
    period: PERIOD,
    skills: [{ slug: 'java', name: 'Java', averagePercent: 71.25, evaluatedCount: 4 }],
  };
}

describe('JobAnalyticsTab', () => {
  let fixture: ComponentFixture<JobAnalyticsTab>;
  let httpMock: HttpTestingController;

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [JobAnalyticsTab],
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
    fixture = TestBed.createComponent(JobAnalyticsTab);
  });

  afterEach(() => httpMock.verify());

  function element(): HTMLElement {
    return fixture.nativeElement as HTMLElement;
  }

  function analyticsUrl(endpoint: string): string {
    return `${BASE}/orgs/${ORG}/analytics/${endpoint}`;
  }

  function flushAll(overviewBody = overview()): void {
    fixture.detectChanges();
    httpMock.expectOne((r) => r.url === analyticsUrl('overview')).flush(overviewBody);
    httpMock.expectOne((r) => r.url === analyticsUrl('funnel')).flush(funnel());
    httpMock.expectOne((r) => r.url === analyticsUrl('scores')).flush(scores());
    httpMock.expectOne((r) => r.url === analyticsUrl('decisions')).flush(decisions());
    httpMock.expectOne((r) => r.url === analyticsUrl('skills')).flush(skills());
    httpMock.expectOne((r) => r.url === analyticsUrl('activity')).flush([]);
    fixture.detectChanges();
  }

  it('scopes every request to the job and renders the real pipeline steps', () => {
    fixture.detectChanges();
    const request = httpMock.expectOne((r) => r.url === analyticsUrl('overview'));
    // The tab always narrows the cohort to its job — server-side.
    expect(request.request.params.get('jobId')).toBe(JOB);
    request.flush(overview());
    httpMock.expectOne((r) => r.url === analyticsUrl('funnel')).flush(funnel());
    httpMock.expectOne((r) => r.url === analyticsUrl('scores')).flush(scores());
    httpMock.expectOne((r) => r.url === analyticsUrl('decisions')).flush(decisions());
    httpMock.expectOne((r) => r.url === analyticsUrl('skills')).flush(skills());
    httpMock.expectOne((r) => r.url === analyticsUrl('activity')).flush([]);
    // The dashboard-only job table is never requested in job scope.
    httpMock.expectNone((r) => r.url === analyticsUrl('jobs'));
    fixture.detectChanges();

    const text = element().textContent ?? '';
    expect(text).toContain('Pipeline steps (as configured)');
    expect(text).toContain('Knowledge check');
    expect(text).toContain('Reasoning');
    expect(element().querySelector('.jobs-table')).toBeNull();
  });

  it('shows the empty-job state when the job has no cohort', () => {
    flushAll(
      overview({
        applications: 0,
        invited: 0,
        started: 0,
        completed: 0,
        evaluated: 0,
        decided: 0,
        manualReviewPending: 0,
      }),
    );
    // Rebuild the funnel with an empty first stage for the empty check.
    fixture.componentInstance.store.funnel.set({
      period: PERIOD,
      stages: [
        { key: 'applications', label: 'Applications', count: 0, conversionPercent: null },
      ],
      steps: [],
    });
    fixture.detectChanges();

    expect(element().textContent).toContain('No candidate activity yet');
  });

  it('a preset change reloads the job-scoped analytics', () => {
    flushAll();
    const select = element().querySelector<HTMLSelectElement>('.jana__toolbar select');
    select!.value = '7d';
    select!.dispatchEvent(new Event('change'));
    fixture.detectChanges();

    const request = httpMock.expectOne((r) => r.url === analyticsUrl('overview'));
    expect(request.request.params.get('jobId')).toBe(JOB);
    expect(request.request.params.get('from')).not.toBeNull();
    request.flush(overview());
    httpMock.expectOne((r) => r.url === analyticsUrl('funnel')).flush(funnel());
    httpMock.expectOne((r) => r.url === analyticsUrl('scores')).flush(scores());
    httpMock.expectOne((r) => r.url === analyticsUrl('decisions')).flush(decisions());
    httpMock.expectOne((r) => r.url === analyticsUrl('skills')).flush(skills());
    httpMock.expectOne((r) => r.url === analyticsUrl('activity')).flush([]);
  });
});
