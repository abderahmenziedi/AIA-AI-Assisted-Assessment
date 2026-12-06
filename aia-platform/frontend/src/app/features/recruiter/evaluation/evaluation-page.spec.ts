import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { ActivatedRoute, convertToParamMap, provideRouter } from '@angular/router';
import { environment } from '../../../../environments/environment';
import { apiErrorInterceptor } from '../../../core/interceptors/api-error.interceptor';
import { OrgContextService } from '../../../core/tenancy/org-context.service';
import { EvidenceView, ScoreView } from '../data/scoring.models';
import { EvaluationPage } from './evaluation-page';

const BASE = environment.apiBaseUrl;
const ORG = '01HZZZZZZZZZZZZZZZZZZZZZZZ';
const APP = '01APPAAAAAAAAAAAAAAAAAAAAA';

function applicationView() {
  return {
    id: APP,
    candidate: { id: 'C1', fullName: 'Jane Doe', email: 'jane@example.com' },
    job: { id: 'J1', title: 'Backend Engineer' },
    status: 'ACCEPTED',
    source: 'RECRUITER',
    invitation: null,
    createdAt: '2026-08-20T10:00:00',
    updatedAt: null,
  };
}

function completedScore(overrides: Partial<ScoreView> = {}): ScoreView {
  return {
    state: 'COMPLETED',
    resultId: 'R1',
    sessionStatus: 'COMPLETED',
    scoringConfigVersion: 0,
    verdict: 'MAYBE',
    override: null,
    totals: { raw: 20, max: 30, percent: 66.67, evaluatedPercent: 100 },
    thresholds: { hire: 80, maybe: 60 },
    penalties: [],
    skills: [
      {
        skillId: 'S1',
        slug: 'java',
        name: 'Java',
        percent: 66.67,
        weight: 1,
        weightedPoints: 66.67,
        evaluatedPercent: 100,
        questionCount: 3,
      },
    ],
    questions: [
      {
        questionId: 'Q1',
        versionNo: 1,
        stepOrder: 1,
        stepTitle: 'Knowledge check',
        title: 'First QCM question',
        type: 'QCM',
        difficulty: 2,
        status: 'SCORED',
        method: 'QCM_AUTO',
        rawScore: 10,
        maxScore: 10,
        percent: 100,
        skillNames: ['Java'],
        evidenceCount: 1,
      },
      {
        questionId: 'Q2',
        versionNo: 1,
        stepOrder: 2,
        stepTitle: 'Short answers',
        title: 'Explain DI',
        type: 'QROC',
        difficulty: 2,
        status: 'MANUAL_REVIEW_REQUIRED',
        method: 'NONE',
        rawScore: null,
        maxScore: 10,
        percent: null,
        skillNames: ['Java'],
        evidenceCount: 1,
      },
    ],
    history: [
      {
        resultId: 'R1',
        configVersion: 0,
        status: 'COMPLETED',
        verdict: 'MAYBE',
        totalPercent: 66.67,
        createdAt: '2026-08-23T12:00:00',
        current: true,
      },
    ],
    calculatedAt: '2026-08-23T12:00:00',
    ...overrides,
  };
}

function evidenceView(): EvidenceView {
  return {
    resultId: 'R1',
    questions: [
      {
        questionId: 'Q1',
        versionNo: 1,
        stepOrder: 1,
        stepTitle: 'Knowledge check',
        title: 'First QCM question',
        statement: 'Pick the right answer.',
        type: 'QCM',
        difficulty: 2,
        status: 'SCORED',
        method: 'QCM_AUTO',
        rawScore: 10,
        maxScore: 10,
        percent: 100,
        detail: { mode: 'SINGLE', correctSelected: 1 },
        qcmOptions: [
          { id: 'o1', text: 'A bean container' },
          { id: 'o2', text: 'A database' },
        ],
        answer: { payload: { selectedOptionIds: ['o1'] }, savedAt: null, submittedAt: null },
        items: [{ type: 'ANSWER', summary: 'Correct answer', codeRun: null }],
        reviewable: false,
        rubric: null,
        manualEvaluation: null,
      },
      {
        questionId: 'Q2',
        versionNo: 1,
        stepOrder: 2,
        stepTitle: 'Short answers',
        title: 'Explain DI',
        statement: 'Explain dependency injection.',
        type: 'QROC',
        difficulty: 2,
        status: 'MANUAL_REVIEW_REQUIRED',
        method: 'NONE',
        rawScore: null,
        maxScore: 10,
        percent: null,
        detail: { matched: false },
        qcmOptions: null,
        answer: { payload: { text: 'My own phrasing' }, savedAt: null, submittedAt: null },
        items: [
          { type: 'ANSWER', summary: 'No deterministic match — awaiting review', codeRun: null },
        ],
        reviewable: true,
        rubric: [
          {
            id: 'correctness',
            label: 'Correctness',
            description: 'How correct is the answer?',
            maxScore: 10,
            weight: 1,
          },
        ],
        manualEvaluation: null,
      },
    ],
  };
}

describe('EvaluationPage', () => {
  let fixture: ComponentFixture<EvaluationPage>;
  let httpMock: HttpTestingController;

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [EvaluationPage],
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
    fixture = TestBed.createComponent(EvaluationPage);
  });

  afterEach(() => httpMock.verify());

  function element(): HTMLElement {
    return fixture.nativeElement as HTMLElement;
  }

  function flushInitial(score: ScoreView): void {
    fixture.detectChanges();
    httpMock.expectOne(`${BASE}/orgs/${ORG}/applications/${APP}`).flush(applicationView());
    httpMock.expectOne(`${BASE}/orgs/${ORG}/applications/${APP}/score`).flush(score);
    fixture.detectChanges();
  }

  function flushEvidence(): void {
    httpMock
      .expectOne(`${BASE}/orgs/${ORG}/applications/${APP}/score/evidence`)
      .flush(evidenceView());
    fixture.detectChanges();
  }

  it('offers the first calculation when the finished session has no score', () => {
    flushInitial({
      ...completedScore(),
      state: 'NOT_STARTED',
      resultId: null,
      verdict: null,
      totals: null,
      thresholds: null,
      skills: [],
      questions: [],
      history: [],
      calculatedAt: null,
    });

    const text = element().textContent ?? '';
    expect(text).toContain('Not scored yet');
    const calculate = Array.from(element().querySelectorAll('button')).find((button) =>
      button.textContent?.includes('Calculate score'),
    ) as HTMLButtonElement;
    calculate.click();

    const request = httpMock.expectOne(`${BASE}/orgs/${ORG}/applications/${APP}/score`);
    expect(request.request.method).toBe('POST');
    request.flush(completedScore());
    fixture.detectChanges();
    flushEvidence();

    expect(element().textContent).toContain('66.67');
  });

  it('renders the not-scored state when the score row does not exist yet', () => {
    // The backend has no score row until the first calculation: GET /score
    // 404s. The page must treat that as "not evaluated yet" — the finished
    // assessment offers the first calculation, with no error banner and no
    // failed request left hanging.
    fixture.detectChanges();
    httpMock.expectOne(`${BASE}/orgs/${ORG}/applications/${APP}`).flush(applicationView());
    httpMock
      .expectOne(`${BASE}/orgs/${ORG}/applications/${APP}/score`)
      .flush({ error: { code: 'RESOURCE_NOT_FOUND' } }, { status: 404, statusText: 'Not Found' });
    fixture.detectChanges();

    const text = element().textContent ?? '';
    expect(text).toContain('Not scored yet');
    expect(text).not.toContain('does not exist in your organization');
    expect(element().querySelector('.rc-form-error')).toBeNull();
  });

  it('reports a genuinely missing application instead of a missing score', () => {
    fixture.detectChanges();
    httpMock
      .expectOne(`${BASE}/orgs/${ORG}/applications/${APP}`)
      .flush({ error: { code: 'RESOURCE_NOT_FOUND' } }, { status: 404, statusText: 'Not Found' });
    fixture.detectChanges();

    expect(element().textContent).toContain('does not exist in your organization');
  });

  it('refuses to offer calculation while the session is still running', () => {
    flushInitial({
      ...completedScore(),
      state: 'NOT_STARTED',
      sessionStatus: 'IN_PROGRESS',
      resultId: null,
      verdict: null,
      totals: null,
      thresholds: null,
      skills: [],
      questions: [],
      history: [],
      calculatedAt: null,
    });

    const text = element().textContent ?? '';
    expect(text).toContain('Assessment in progress');
    expect(text).not.toContain('Calculate score');
  });

  it('renders the verdict, totals, thresholds and skill breakdown', () => {
    flushInitial(completedScore());
    flushEvidence();

    const text = element().textContent ?? '';
    expect(text).toContain('66.67');
    expect(text).toContain('Maybe');
    expect(text).toContain('20 / 30');
    expect(text).toContain('Hire ≥ 80');
    expect(text).toContain('Java');
    expect(text).toContain('Jane Doe');
    expect(text).toContain('Backend Engineer');
    const bar = element().querySelector('.ev__bar-fill') as HTMLElement;
    expect(bar.style.width).toBe('66.67%');
  });

  it('flags pending manual review and shows the rubric editor in the drill-down', () => {
    flushInitial(completedScore({ state: 'MANUAL_REVIEW_REQUIRED', verdict: 'MANUAL_REVIEW' }));
    flushEvidence();

    expect(element().textContent).toContain('1 question(s) need manual review');

    // Expand the QROC question — evidence + rubric appear.
    const rows = element().querySelectorAll<HTMLButtonElement>('.ev__question-row');
    rows[1].click();
    fixture.detectChanges();

    const text = element().textContent ?? '';
    expect(text).toContain('My own phrasing');
    expect(text).toContain('Correctness');

    // Score the criterion, save — the PUT carries the rubric submission.
    const scoreInput = element().querySelector('.ev__criterion-score') as HTMLInputElement;
    scoreInput.value = '8';
    scoreInput.dispatchEvent(new Event('input'));
    fixture.detectChanges();

    const save = Array.from(element().querySelectorAll('button')).find((button) =>
      button.textContent?.includes('Save evaluation'),
    ) as HTMLButtonElement;
    expect(save.disabled).toBeFalse();
    save.click();

    const request = httpMock.expectOne(
      `${BASE}/orgs/${ORG}/applications/${APP}/questions/Q2/manual-evaluation`,
    );
    expect(request.request.method).toBe('PUT');
    expect(request.request.body.criteria).toEqual([
      { id: 'correctness', score: 8, note: null },
    ]);
    request.flush({ evaluationId: 'E1' });
    fixture.detectChanges();
    flushEvidence();
  });

  it('recalculates and shows the immutable history', () => {
    flushInitial(completedScore());
    flushEvidence();

    const toggle = Array.from(element().querySelectorAll('button')).find((button) =>
      button.textContent?.includes('Recalculate…'),
    ) as HTMLButtonElement;
    toggle.click();
    fixture.detectChanges();

    const confirm = Array.from(element().querySelectorAll('button')).find((button) =>
      button.textContent?.includes('Recalculate score'),
    ) as HTMLButtonElement;
    confirm.click();

    const request = httpMock.expectOne(
      `${BASE}/orgs/${ORG}/applications/${APP}/score/recalculate`,
    );
    expect(request.request.method).toBe('POST');
    request.flush(
      completedScore({
        resultId: 'R2',
        history: [
          {
            resultId: 'R2',
            configVersion: 0,
            status: 'COMPLETED',
            verdict: 'MAYBE',
            totalPercent: 66.67,
            createdAt: '2026-08-23T13:00:00',
            current: true,
          },
          {
            resultId: 'R1',
            configVersion: 0,
            status: 'COMPLETED',
            verdict: 'MAYBE',
            totalPercent: 66.67,
            createdAt: '2026-08-23T12:00:00',
            current: false,
          },
        ],
      }),
    );
    fixture.detectChanges();
    flushEvidence();

    const text = element().textContent ?? '';
    expect(text).toContain('History');
    expect(element().querySelectorAll('tbody tr').length).toBe(2);
  });

  it('shows a manual override distinctly and never hides the original verdict', () => {
    flushInitial(
      completedScore({
        override: {
          verdict: 'HIRE',
          originalVerdict: 'MAYBE',
          reason: 'Strong referral',
          actorName: 'Recruiter One',
          at: '2026-08-23T14:00:00',
        },
      }),
    );
    flushEvidence();

    const text = element().textContent ?? '';
    expect(text).toContain('Manual override');
    expect(text).toContain('Strong referral');
    expect(text).toContain('Maybe');
    expect(text).toContain('Hire');
    // An overridden result offers no second override.
    expect(text).not.toContain('Override verdict…');
  });

  it('maps scoring conflicts to honest messages', () => {
    flushInitial({
      ...completedScore(),
      state: 'NOT_STARTED',
      resultId: null,
      verdict: null,
      totals: null,
      thresholds: null,
      skills: [],
      questions: [],
      history: [],
      calculatedAt: null,
    });

    const calculate = Array.from(element().querySelectorAll('button')).find((button) =>
      button.textContent?.includes('Calculate score'),
    ) as HTMLButtonElement;
    calculate.click();
    httpMock
      .expectOne(`${BASE}/orgs/${ORG}/applications/${APP}/score`)
      .flush(
        { error: { code: 'SCORE_ALREADY_EXISTS', message: 'Already scored' } },
        { status: 409, statusText: 'Conflict' },
      );
    fixture.detectChanges();

    expect(element().textContent).toContain(
      'A score already exists. Use recalculation to create a new version.',
    );
  });
});
