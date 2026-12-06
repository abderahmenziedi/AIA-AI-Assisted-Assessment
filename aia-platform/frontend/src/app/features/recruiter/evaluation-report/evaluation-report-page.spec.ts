import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { ActivatedRoute, convertToParamMap, provideRouter } from '@angular/router';
import { environment } from '../../../../environments/environment';
import { apiErrorInterceptor } from '../../../core/interceptors/api-error.interceptor';
import { OrgContextService } from '../../../core/tenancy/org-context.service';
import { ScoreView } from '../data/scoring.models';
import { DecisionView, WorkspaceView } from '../data/workspace.models';
import { EvaluationReportPage } from './evaluation-report-page';

const BASE = environment.apiBaseUrl;
const ORG = '01HZZZZZZZZZZZZZZZZZZZZZZZ';
const APP = '01APPAAAAAAAAAAAAAAAAAAAAA';

function workspace(): WorkspaceView {
  return {
    id: APP,
    status: 'ACCEPTED',
    source: 'RECRUITER',
    createdAt: '2026-08-10T09:00:00',
    updatedAt: null,
    candidate: { id: '01CANDAAAAAAAAAAAAAAAAAAAA', fullName: 'John Doe', email: 'john@doe.dev', phone: null },
    job: { id: '01JOBAAAAAAAAAAAAAAAAAAAAA', title: 'Backend Engineer', seniority: 'SENIOR' },
    invitation: null,
    assessment: {
      status: 'COMPLETED',
      startedAt: '2026-08-12T10:00:00',
      completedAt: '2026-08-12T11:30:00',
      expiresAt: '2026-08-19T10:00:00',
      steps: [],
    },
    score: null,
    decision: { current: null, blocked: false, blockedReason: null },
    noteCount: 0,
  };
}

function score(): ScoreView {
  return {
    state: 'COMPLETED',
    resultId: '01RESAAAAAAAAAAAAAAAAAAAAA',
    sessionStatus: 'COMPLETED',
    scoringConfigVersion: 1,
    verdict: 'HIRE',
    override: null,
    totals: { raw: 82, max: 100, percent: 82.0, evaluatedPercent: 100 },
    thresholds: { hire: 75, maybe: 50 },
    penalties: [],
    skills: [
      {
        skillId: '01SKLAAAAAAAAAAAAAAAAAAAAA',
        slug: 'java',
        name: 'Java',
        percent: 86.4,
        weight: 2,
        weightedPoints: 172.8,
        evaluatedPercent: 100,
        questionCount: 3,
      },
    ],
    questions: [
      {
        questionId: '01QUEAAAAAAAAAAAAAAAAAAAAA',
        versionNo: 1,
        stepOrder: 1,
        stepTitle: 'Coding task',
        title: 'Implement a rate limiter',
        type: 'CODE',
        difficulty: 3,
        status: 'SCORED',
        method: 'CODE_TESTS',
        rawScore: 18,
        maxScore: 20,
        percent: 90,
        skillNames: ['Java'],
        evidenceCount: 2,
      },
    ],
    history: [],
    calculatedAt: '2026-08-12T12:00:00',
  };
}

function decisions(): DecisionView[] {
  return [
    {
      id: '01DECAAAAAAAAAAAAAAAAAAAAA',
      decision: 'HIRE',
      reason: 'Strong across the board',
      decidedBy: 'Wael Benali',
      createdAt: '2026-08-13T14:00:00',
    },
  ];
}

describe('EvaluationReportPage', () => {
  let fixture: ComponentFixture<EvaluationReportPage>;
  let httpMock: HttpTestingController;

  async function setup(): Promise<void> {
    await TestBed.configureTestingModule({
      imports: [EvaluationReportPage],
      providers: [
        provideHttpClient(withInterceptors([apiErrorInterceptor])),
        provideHttpClientTesting(),
        provideRouter([]),
        { provide: OrgContextService, useValue: { orgId: () => ORG, activeOrg: () => null } },
        {
          provide: ActivatedRoute,
          useValue: { snapshot: { paramMap: convertToParamMap({ applicationId: APP }) } },
        },
      ],
    }).compileComponents();

    httpMock = TestBed.inject(HttpTestingController);
    fixture = TestBed.createComponent(EvaluationReportPage);
  }

  afterEach(() => httpMock.verify());

  function element(): HTMLElement {
    return fixture.nativeElement as HTMLElement;
  }

  function appUrl(suffix: string): string {
    return `${BASE}/orgs/${ORG}/applications/${APP}/${suffix}`;
  }

  /** Flushes the composed read; AI disabled by default. */
  function flushAll(
    options: { aiEnabled?: boolean; scoreBody?: ScoreView | null; aiProbe?: boolean } = {},
  ): void {
    fixture.detectChanges();
    httpMock.expectOne(appUrl('workspace')).flush(workspace());
    httpMock.expectOne(appUrl('score')).flush(options.scoreBody === undefined ? score() : options.scoreBody);
    httpMock.expectOne(appUrl('decisions')).flush(decisions());
    fixture.detectChanges();
    if (options.aiProbe ?? true) {
      httpMock
        .expectOne(`${BASE}/orgs/${ORG}/ai/status`)
        .flush({ enabled: options.aiEnabled ?? false, model: options.aiEnabled ? 'gpt-4o-mini' : '' });
    }
  }

  it('shows a skeleton while loading', async () => {
    await setup();
    fixture.detectChanges();
    expect(element().querySelectorAll('.rc-skeleton').length).toBeGreaterThan(0);
    httpMock.expectOne(appUrl('workspace')).flush(workspace());
    httpMock.expectOne(appUrl('score')).flush(score());
    httpMock.expectOne(appUrl('decisions')).flush([]);
    httpMock.expectOne(`${BASE}/orgs/${ORG}/ai/status`).flush({ enabled: false, model: '' });
  });

  it('renders candidate, job, score, skills, questions and decision history', async () => {
    await setup();
    flushAll();
    fixture.detectChanges();

    const text = element().textContent ?? '';
    expect(text).toContain('Evaluation report');
    expect(text).toContain('John Doe');
    expect(text).toContain('john@doe.dev');
    expect(text).toContain('Backend Engineer');
    expect(text).toContain('82');
    expect(text).toContain('Hire');
    expect(text).toContain('Skill breakdown');
    expect(text).toContain('Java');
    expect(text).toContain('86.4');
    expect(text).toContain('Per-question results');
    expect(text).toContain('Implement a rate limiter');
    expect(text).toContain('90%');
    expect(text).toContain('Decision history');
    expect(text).toContain('Strong across the board');
    expect(text).toContain('Wael Benali');
    expect(text).toContain('Advisory');
    expect(text).toContain('Generated');
  });

  it('includes the labeled AI summary when the AI layer is enabled', async () => {
    await setup();
    flushAll({ aiEnabled: true });
    httpMock.expectOne(appUrl('ai-summary')).flush({
      provenance: { feature: 'summary', model: 'gpt-4o-mini', generatedAt: '2026-08-13T15:00:00' },
      strengths: ['Clear code structure'],
      weaknesses: [],
      attentionAreas: ['Edge-case coverage'],
      narrative: 'A strong submission overall.',
    });
    fixture.detectChanges();

    const text = element().textContent ?? '';
    expect(text).toContain('AI-assisted summary');
    expect(text).toContain('Generated with AI assistance');
    expect(text).toContain('gpt-4o-mini');
    expect(text).toContain('A strong submission overall.');
    expect(text).toContain('Clear code structure');
  });

  it('omits the AI section when the AI layer is disabled', async () => {
    await setup();
    flushAll({ aiEnabled: false });
    fixture.detectChanges();

    expect(element().textContent).not.toContain('AI-assisted summary');
    httpMock.expectNone(appUrl('ai-summary'));
  });

  it('says so honestly when no score exists yet', async () => {
    await setup();
    flushAll({
      scoreBody: {
        ...score(),
        state: 'NOT_STARTED',
        verdict: null,
        totals: null,
        skills: [],
        questions: [],
        calculatedAt: null,
      },
      // No AI probe happens before any deterministic result exists.
      aiProbe: false,
    });
    fixture.detectChanges();

    expect(element().textContent).toContain('no score is available yet');
  });

  it('shows a recoverable error when the application does not exist', async () => {
    await setup();
    fixture.detectChanges();
    httpMock.expectOne(appUrl('workspace')).flush(
      { error: { code: 'NOT_FOUND', message: 'gone' } },
      { status: 404, statusText: 'Not Found' },
    );
    // forkJoin cancels the siblings on first error.
    httpMock.expectOne(appUrl('score'));
    httpMock.expectOne(appUrl('decisions'));
    fixture.detectChanges();

    expect(element().textContent).toContain('Evaluation report unavailable');
    expect(element().textContent).toContain('does not exist');
  });

  it('prints via the browser print flow', async () => {
    await setup();
    flushAll();
    fixture.detectChanges();

    const print = spyOn(window, 'print');
    const button = Array.from(element().querySelectorAll<HTMLButtonElement>('button')).find(
      (candidate) => candidate.textContent?.includes('Print / Save as PDF'),
    )!;
    button.click();
    expect(print).toHaveBeenCalled();
  });
});
