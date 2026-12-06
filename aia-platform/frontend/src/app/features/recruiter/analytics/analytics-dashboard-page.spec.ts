import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { ActivatedRoute, convertToParamMap, provideRouter } from '@angular/router';
import { environment } from '../../../../environments/environment';
import { apiErrorInterceptor } from '../../../core/interceptors/api-error.interceptor';
import { OrgContextService } from '../../../core/tenancy/org-context.service';
import {
  ActivityItem,
  AnalyticsFunnel,
  AnalyticsOverview,
  DecisionAnalytics,
  JobPerformanceRow,
  ScoreAnalytics,
  SkillAnalytics,
} from './analytics.models';
import { AnalyticsDashboardPage } from './analytics-dashboard-page';

const BASE = environment.apiBaseUrl;
const ORG = '01HZZZZZZZZZZZZZZZZZZZZZZZ';
const JOB = '01JOBAAAAAAAAAAAAAAAAAAAAA';
const PERIOD = { from: '2026-07-26', to: '2026-08-24' };

function overview(overrides: Partial<AnalyticsOverview> = {}): AnalyticsOverview {
  return {
    period: PERIOD,
    hasAnyData: true,
    applications: 24,
    invited: 20,
    started: 16,
    completed: 12,
    expired: 1,
    evaluated: 11,
    manualReviewPending: 2,
    decided: 8,
    completionRate: 75.0,
    evaluationRate: 91.67,
    decisionRate: 66.67,
    averageScore: 74.5,
    completionTime: {
      completedCount: 12,
      averageSeconds: 2520,
      medianSeconds: 2160,
      p90Seconds: 3480,
    },
    previousPeriod: { applications: 20, completed: 10, averageScore: 70.0 },
    ...overrides,
  };
}

function funnel(): AnalyticsFunnel {
  return {
    period: PERIOD,
    stages: [
      { key: 'applications', label: 'Applications', count: 24, conversionPercent: null },
      { key: 'invited', label: 'Invited', count: 20, conversionPercent: 83.33 },
      { key: 'started', label: 'Started', count: 16, conversionPercent: 80.0 },
      { key: 'completed', label: 'Completed', count: 12, conversionPercent: 75.0 },
      { key: 'evaluated', label: 'Evaluated', count: 11, conversionPercent: 91.67 },
      { key: 'decided', label: 'Decided', count: 8, conversionPercent: 72.73 },
    ],
    steps: null,
  };
}

function scores(): ScoreAnalytics {
  return {
    period: PERIOD,
    evaluatedApplications: 11,
    averageScore: 74.5,
    buckets: [
      { label: '0–20', fromInclusive: 0, toInclusive: 20, count: 0 },
      { label: '21–40', fromInclusive: 21, toInclusive: 40, count: 1 },
      { label: '41–60', fromInclusive: 41, toInclusive: 60, count: 2 },
      { label: '61–80', fromInclusive: 61, toInclusive: 80, count: 5 },
      { label: '81–100', fromInclusive: 81, toInclusive: 100, count: 3 },
    ],
    trend: [
      { weekStart: '2026-08-03', averageScore: 71.2, count: 4 },
      { weekStart: '2026-08-10', averageScore: 76.8, count: 7 },
    ],
  };
}

function decisions(): DecisionAnalytics {
  return {
    period: PERIOD,
    decided: 8,
    hire: 4,
    maybe: 2,
    noHire: 2,
    hireRate: 50.0,
    noHireRate: 25.0,
    decisionRate: 66.67,
  };
}

function skills(): SkillAnalytics {
  return {
    period: PERIOD,
    skills: [
      { slug: 'java', name: 'Java', averagePercent: 86.4, evaluatedCount: 11 },
      { slug: 'system-design', name: 'System design', averagePercent: 62.1, evaluatedCount: 9 },
    ],
  };
}

function activity(): ActivityItem[] {
  return [
    {
      at: '2026-08-24T10:42:00',
      type: 'ASSESSMENT_COMPLETED',
      candidateName: 'John Doe',
      jobTitle: 'Backend Engineer',
      detail: 'Assessment completed',
    },
    {
      at: '2026-08-24T09:51:00',
      type: 'DECISION_MADE',
      candidateName: 'Sarah Martin',
      jobTitle: 'Backend Engineer',
      detail: 'Decision: HIRE',
    },
  ];
}

function jobRows(): JobPerformanceRow[] {
  return [
    {
      id: JOB,
      title: 'Backend Engineer',
      status: 'OPEN',
      applications: 24,
      completed: 12,
      completionRate: 50.0,
      evaluated: 11,
      averageScore: 74.5,
      manualReviews: 2,
      hired: 4,
      rejected: 2,
      lastActivityAt: '2026-08-24T10:42:00',
    },
  ];
}

describe('AnalyticsDashboardPage', () => {
  let fixture: ComponentFixture<AnalyticsDashboardPage>;
  let httpMock: HttpTestingController;

  async function setup(queryParams: Record<string, string> = {}): Promise<void> {
    await TestBed.configureTestingModule({
      imports: [AnalyticsDashboardPage],
      providers: [
        provideHttpClient(withInterceptors([apiErrorInterceptor])),
        provideHttpClientTesting(),
        provideRouter([]),
        { provide: OrgContextService, useValue: { orgId: () => ORG, activeOrg: () => null } },
        {
          provide: ActivatedRoute,
          useValue: { snapshot: { queryParamMap: convertToParamMap(queryParams) } },
        },
      ],
    }).compileComponents();

    httpMock = TestBed.inject(HttpTestingController);
    fixture = TestBed.createComponent(AnalyticsDashboardPage);
  }

  afterEach(() => httpMock.verify());

  function element(): HTMLElement {
    return fixture.nativeElement as HTMLElement;
  }

  function analyticsUrl(endpoint: string): string {
    return `${BASE}/orgs/${ORG}/analytics/${endpoint}`;
  }

  /** Flushes the job-filter dropdown plus the composed analytics read. */
  function flushAll(overviewBody = overview(), jobsBody = jobRows()): void {
    fixture.detectChanges();
    httpMock.expectOne((r) => r.url === `${BASE}/orgs/${ORG}/jobs`).flush({
      items: [{ id: JOB, title: 'Backend Engineer' }],
      page: 0,
      size: 100,
      totalItems: 1,
      totalPages: 1,
    });
    flushAnalytics(overviewBody, jobsBody);
  }

  function flushAnalytics(overviewBody = overview(), jobsBody = jobRows()): void {
    httpMock.expectOne((r) => r.url === analyticsUrl('overview')).flush(overviewBody);
    httpMock.expectOne((r) => r.url === analyticsUrl('funnel')).flush(funnel());
    httpMock.expectOne((r) => r.url === analyticsUrl('scores')).flush(scores());
    httpMock.expectOne((r) => r.url === analyticsUrl('decisions')).flush(decisions());
    httpMock.expectOne((r) => r.url === analyticsUrl('skills')).flush(skills());
    httpMock.expectOne((r) => r.url === analyticsUrl('activity')).flush(activity());
    httpMock.expectOne((r) => r.url === analyticsUrl('jobs')).flush(jobsBody);
    fixture.detectChanges();
  }

  it('renders KPI cards, funnel, distributions, skills, activity and job table', async () => {
    await setup();
    flushAll();

    const text = element().textContent ?? '';
    // KPI row with the previous-period trend on candidates (24 vs 20 = +20%).
    expect(text).toContain('Candidates');
    expect(text).toContain('24');
    expect(text).toContain('20%');
    expect(text).toContain('12 / 16 started');
    expect(text).toContain('74.5');
    // Funnel bars with conversion and drop-off.
    expect(element().querySelectorAll('.funnel__row').length).toBe(6);
    expect(text).toContain('Invited');
    expect(text).toContain('83.3%');
    // Score histogram + honest bucket counts + weekly trend.
    expect(element().querySelectorAll('.scores__col').length).toBe(5);
    expect(element().querySelector('.scores__trend')).not.toBeNull();
    // Decisions: labeled legend, never color alone.
    expect(text).toContain('Hire');
    expect(text).toContain('No hire');
    expect(text).toContain('50%');
    // Skills with the explicit attention threshold.
    expect(text).toContain('System design');
    expect(text).toContain('below 70%');
    // Activity and job performance.
    expect(text).toContain('John Doe');
    expect(text).toContain('Assessment completed');
    expect(element().querySelectorAll('.jobs-table tbody tr').length).toBe(1);
  });

  it('shows a skeleton while loading — never a blank screen', async () => {
    await setup();
    fixture.detectChanges();
    expect(element().querySelectorAll('.rc-skeleton').length).toBeGreaterThan(0);
    httpMock.expectOne((r) => r.url === `${BASE}/orgs/${ORG}/jobs`).flush({
      items: [],
      page: 0,
      size: 100,
      totalItems: 0,
      totalPages: 1,
    });
    flushAnalytics();
  });

  it('renders "—" and honest context when metrics are unavailable, never a fake 0', async () => {
    await setup();
    flushAll(
      overview({
        applications: 3,
        started: 0,
        completed: 0,
        evaluated: 0,
        decided: 0,
        completionRate: null,
        evaluationRate: null,
        decisionRate: null,
        averageScore: null,
        completionTime: {
          completedCount: 0,
          averageSeconds: null,
          medianSeconds: null,
          p90Seconds: null,
        },
        previousPeriod: { applications: 0, completed: 0, averageScore: null },
      }),
    );

    const kpis = element().querySelector('.kpi')?.textContent ?? '';
    expect(kpis).toContain('—');
    expect(kpis).toContain('no assessments started');
    expect(kpis).toContain('no evaluated assessments');
    expect(kpis).not.toContain('NaN');
  });

  it('shows the empty-organization state with a create-job action', async () => {
    await setup();
    flushAll(
      overview({
        hasAnyData: false,
        applications: 0,
        invited: 0,
        started: 0,
        completed: 0,
        evaluated: 0,
        decided: 0,
      }),
      [],
    );

    expect(element().textContent).toContain(
      'Your analytics will appear here once candidates enter a hiring pipeline.',
    );
    const action = element().querySelector<HTMLAnchorElement>('a.rc-btn--primary');
    expect(action?.textContent).toContain('Create a job');
    expect(element().querySelector('.kpi')).toBeNull();
  });

  it('flags an empty period distinctly from an empty organization', async () => {
    await setup();
    flushAll(
      overview({
        hasAnyData: true,
        applications: 0,
        invited: 0,
        started: 0,
        completed: 0,
        evaluated: 0,
        decided: 0,
      }),
    );

    expect(element().textContent).toContain('No applications were created in this period.');
    // The dashboard still renders (the org has data outside the window).
    expect(element().querySelector('.kpi')).not.toBeNull();
  });

  it('shows a recoverable error state when the composed read fails', async () => {
    await setup();
    fixture.detectChanges();
    httpMock.expectOne((r) => r.url === `${BASE}/orgs/${ORG}/jobs`).flush({
      items: [],
      page: 0,
      size: 100,
      totalItems: 0,
      totalPages: 1,
    });
    httpMock
      .expectOne((r) => r.url === analyticsUrl('overview'))
      .flush({ message: 'boom' }, { status: 500, statusText: 'Server Error' });
    // forkJoin cancels the siblings on first error.
    for (const endpoint of ['funnel', 'scores', 'decisions', 'skills', 'activity', 'jobs']) {
      httpMock.expectOne((r) => r.url === analyticsUrl(endpoint));
    }
    fixture.detectChanges();

    expect(element().textContent).toContain('Analytics unavailable');
    expect(element().querySelector('button.rc-btn')).not.toBeNull();
  });

  it('date presets reload the composed read with the matching window', async () => {
    await setup();
    flushAll();

    const select = element().querySelector<HTMLSelectElement>('.ana__toolbar select');
    select!.value = 'today';
    select!.dispatchEvent(new Event('change'));
    fixture.detectChanges();

    const today = new Date();
    const iso = `${today.getFullYear()}-${String(today.getMonth() + 1).padStart(2, '0')}-${String(
      today.getDate(),
    ).padStart(2, '0')}`;
    const request = httpMock.expectOne((r) => r.url === analyticsUrl('overview'));
    expect(request.request.params.get('from')).toBe(iso);
    expect(request.request.params.get('to')).toBe(iso);
    request.flush(overview());
    httpMock.expectOne((r) => r.url === analyticsUrl('funnel')).flush(funnel());
    httpMock.expectOne((r) => r.url === analyticsUrl('scores')).flush(scores());
    httpMock.expectOne((r) => r.url === analyticsUrl('decisions')).flush(decisions());
    httpMock.expectOne((r) => r.url === analyticsUrl('skills')).flush(skills());
    httpMock.expectOne((r) => r.url === analyticsUrl('activity')).flush(activity());
    httpMock.expectOne((r) => r.url === analyticsUrl('jobs')).flush(jobRows());
  });

  it('the job filter narrows every request and reset restores the defaults', async () => {
    await setup();
    flushAll();

    // Filter to one job.
    const jobSelect = element().querySelectorAll<HTMLSelectElement>('.ana__toolbar select')[1];
    jobSelect.value = JOB;
    jobSelect.dispatchEvent(new Event('change'));
    fixture.detectChanges();

    for (const endpoint of ['overview', 'funnel', 'scores', 'decisions', 'skills', 'activity']) {
      const request = httpMock.expectOne((r) => r.url === analyticsUrl(endpoint));
      expect(request.request.params.get('jobId')).toBe(JOB);
      request.flush(
        endpoint === 'overview'
          ? overview()
          : endpoint === 'funnel'
            ? funnel()
            : endpoint === 'scores'
              ? scores()
              : endpoint === 'decisions'
                ? decisions()
                : endpoint === 'skills'
                  ? skills()
                  : activity(),
      );
    }
    httpMock.expectOne((r) => r.url === analyticsUrl('jobs')).flush(jobRows());
    fixture.detectChanges();

    // Non-default filters expose Reset; it restores everything.
    const reset = Array.from(element().querySelectorAll<HTMLButtonElement>('button')).find(
      (button) => button.textContent?.trim() === 'Reset',
    );
    expect(reset).toBeDefined();
    reset!.click();
    fixture.detectChanges();
    const request = httpMock.expectOne((r) => r.url === analyticsUrl('overview'));
    expect(request.request.params.get('jobId')).toBeNull();
    request.flush(overview());
    httpMock.expectOne((r) => r.url === analyticsUrl('funnel')).flush(funnel());
    httpMock.expectOne((r) => r.url === analyticsUrl('scores')).flush(scores());
    httpMock.expectOne((r) => r.url === analyticsUrl('decisions')).flush(decisions());
    httpMock.expectOne((r) => r.url === analyticsUrl('skills')).flush(skills());
    httpMock.expectOne((r) => r.url === analyticsUrl('activity')).flush(activity());
    httpMock.expectOne((r) => r.url === analyticsUrl('jobs')).flush(jobRows());
  });

  it('initializes the filters from the URL query state', async () => {
    await setup({ range: '90d', job: JOB });
    fixture.detectChanges();
    httpMock.expectOne((r) => r.url === `${BASE}/orgs/${ORG}/jobs`).flush({
      items: [],
      page: 0,
      size: 100,
      totalItems: 0,
      totalPages: 1,
    });

    const request = httpMock.expectOne((r) => r.url === analyticsUrl('overview'));
    expect(request.request.params.get('jobId')).toBe(JOB);
    expect(request.request.params.get('from')).not.toBeNull();
    request.flush(overview());
    httpMock.expectOne((r) => r.url === analyticsUrl('funnel')).flush(funnel());
    httpMock.expectOne((r) => r.url === analyticsUrl('scores')).flush(scores());
    httpMock.expectOne((r) => r.url === analyticsUrl('decisions')).flush(decisions());
    httpMock.expectOne((r) => r.url === analyticsUrl('skills')).flush(skills());
    httpMock.expectOne((r) => r.url === analyticsUrl('activity')).flush(activity());
    httpMock.expectOne((r) => r.url === analyticsUrl('jobs')).flush(jobRows());
    fixture.detectChanges();

    const select = element().querySelector<HTMLSelectElement>('.ana__toolbar select');
    expect(select!.value).toBe('90d');
  });

  it('sorting the job table refetches only the table, server-side', async () => {
    await setup();
    flushAll();

    const sortButton = Array.from(
      element().querySelectorAll<HTMLButtonElement>('.jobs-table__sort'),
    ).find((button) => button.textContent?.includes('Avg score'));
    sortButton!.click();
    fixture.detectChanges();

    const request = httpMock.expectOne((r) => r.url === analyticsUrl('jobs'));
    expect(request.request.params.get('sort')).toBe('score');
    expect(request.request.params.get('direction')).toBe('desc');
    request.flush(jobRows());
    // No other dataset was refetched.
    httpMock.expectNone((r) => r.url === analyticsUrl('overview'));
  });
});
