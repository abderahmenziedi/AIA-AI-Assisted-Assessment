import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { ActivatedRoute, convertToParamMap, provideRouter } from '@angular/router';
import { environment } from '../../../../environments/environment';
import { apiErrorInterceptor } from '../../../core/interceptors/api-error.interceptor';
import { NotificationService } from '../../../core/services/notification.service';
import { OrgContextService } from '../../../core/tenancy/org-context.service';
import { EvidenceView, ScoreView } from '../data/scoring.models';
import { NoteView, TimelineEvent, WorkspaceView } from '../data/workspace.models';
import { ApplicationWorkspacePage } from './application-workspace-page';

const BASE = environment.apiBaseUrl;
const ORG = '01HZZZZZZZZZZZZZZZZZZZZZZZ';
const APP = '01APPAAAAAAAAAAAAAAAAAAAAA';

function workspaceView(overrides: Partial<WorkspaceView> = {}): WorkspaceView {
  return {
    id: APP,
    status: 'ACCEPTED',
    source: 'RECRUITER',
    createdAt: '2026-08-18T09:00:00',
    updatedAt: null,
    candidate: { id: 'C1', fullName: 'Jane Doe', email: 'jane@example.com', phone: null },
    job: { id: 'J1', title: 'Backend Engineer', seniority: 'SENIOR' },
    invitation: { status: 'CONSUMED', expiresAt: '2099-01-01T00:00:00', sentAt: '2026-08-18T09:05:00' },
    assessment: {
      status: 'COMPLETED',
      startedAt: '2026-08-19T10:00:00',
      completedAt: '2026-08-19T11:00:00',
      expiresAt: '2026-08-26T10:00:00',
      steps: [
        {
          order: 1,
          title: 'Knowledge check',
          type: 'QUESTIONS',
          status: 'COMPLETED',
          completedAt: '2026-08-19T10:20:00',
        },
        {
          order: 2,
          title: 'Short answers',
          type: 'QUESTIONS',
          status: 'COMPLETED',
          completedAt: '2026-08-19T11:00:00',
        },
      ],
    },
    score: {
      state: 'COMPLETED',
      verdict: 'MAYBE',
      overriddenVerdict: null,
      totalPercent: 66.67,
      totalRaw: 20,
      totalMax: 30,
      evaluatedPercent: 100,
      skillCount: 1,
      evaluatedSkillCount: 1,
      pendingReviewCount: 0,
      calculatedAt: '2026-08-19T12:00:00',
    },
    decision: { current: null, blocked: false, blockedReason: null },
    noteCount: 0,
    ...overrides,
  };
}

function scoreView(overrides: Partial<ScoreView> = {}): ScoreView {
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
        questionCount: 2,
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
    history: [],
    calculatedAt: '2026-08-19T12:00:00',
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
        detail: { mode: 'SINGLE' },
        qcmOptions: [{ id: 'o1', text: 'A bean container' }],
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

function noteView(overrides: Partial<NoteView> = {}): NoteView {
  return {
    id: 'N1',
    body: 'Strong backend fundamentals.',
    authorName: 'Sarah Martin',
    editable: true,
    createdAt: '2026-08-19T10:42:00',
    updatedAt: null,
    ...overrides,
  };
}

function timelineEvents(): TimelineEvent[] {
  return [
    {
      type: 'SCORE_CALCULATED',
      summary: 'Score calculated — 66.67% (Maybe)',
      detail: null,
      actorName: 'Recruiter One',
      at: '2026-08-19T12:00:00',
    },
    {
      type: 'ASSESSMENT_COMPLETED',
      summary: 'Assessment completed',
      detail: null,
      actorName: null,
      at: '2026-08-19T11:00:00',
    },
    {
      type: 'APPLICATION_CREATED',
      summary: 'Application created',
      detail: null,
      actorName: 'Recruiter One',
      at: '2026-08-18T09:00:00',
    },
  ];
}

describe('ApplicationWorkspacePage', () => {
  let fixture: ComponentFixture<ApplicationWorkspacePage>;
  let httpMock: HttpTestingController;
  let notifications: jasmine.SpyObj<NotificationService>;

  beforeEach(async () => {
    notifications = jasmine.createSpyObj<NotificationService>('NotificationService', ['notify']);
    await TestBed.configureTestingModule({
      imports: [ApplicationWorkspacePage],
      providers: [
        provideHttpClient(withInterceptors([apiErrorInterceptor])),
        provideHttpClientTesting(),
        provideRouter([]),
        { provide: OrgContextService, useValue: { orgId: () => ORG, activeOrg: () => null } },
        { provide: NotificationService, useValue: notifications },
        {
          provide: ActivatedRoute,
          useValue: { snapshot: { paramMap: convertToParamMap({ applicationId: APP }) } },
        },
      ],
    }).compileComponents();

    httpMock = TestBed.inject(HttpTestingController);
    fixture = TestBed.createComponent(ApplicationWorkspacePage);
  });

  afterEach(() => httpMock.verify());

  function element(): HTMLElement {
    return fixture.nativeElement as HTMLElement;
  }

  function flushInitial(
    workspace: WorkspaceView = workspaceView(),
    score: ScoreView | null = scoreView(),
    notes: NoteView[] = [],
    timeline: TimelineEvent[] = timelineEvents(),
  ): void {
    fixture.detectChanges();
    httpMock.expectOne(`${BASE}/orgs/${ORG}/applications/${APP}/workspace`).flush(workspace);
    const scoreRequest = httpMock.expectOne(`${BASE}/orgs/${ORG}/applications/${APP}/score`);
    if (score) {
      scoreRequest.flush(score);
    } else {
      scoreRequest.flush(
        { error: { code: 'NOT_FOUND', message: 'No session' } },
        { status: 404, statusText: 'Not Found' },
      );
    }
    httpMock.expectOne(`${BASE}/orgs/${ORG}/applications/${APP}/notes`).flush(notes);
    httpMock.expectOne(`${BASE}/orgs/${ORG}/applications/${APP}/timeline`).flush(timeline);
    // P12: the AI availability probe fires on load; disabled by default here.
    httpMock.expectOne(`${BASE}/orgs/${ORG}/ai/status`).flush({ enabled: false, model: 'test' });
    // P15: the integrity summary probe fires on load; no signals by default.
    const integrityRequest = httpMock.expectOne(
      `${BASE}/orgs/${ORG}/applications/${APP}/integrity`,
    );
    integrityRequest.flush({
      sessionId: 'sess-01',
      openAlerts: 0,
      dismissedAlerts: 0,
      confirmedAlerts: 0,
      riskLevel: 0,
      alerts: [],
    });
    fixture.detectChanges();
  }

  function flushEvidence(): void {
    httpMock
      .expectOne(`${BASE}/orgs/${ORG}/applications/${APP}/score/evidence`)
      .flush(evidenceView());
    fixture.detectChanges();
  }

  function flushRefresh(workspace: WorkspaceView = workspaceView()): void {
    httpMock.expectOne(`${BASE}/orgs/${ORG}/applications/${APP}/workspace`).flush(workspace);
    httpMock
      .expectOne(`${BASE}/orgs/${ORG}/applications/${APP}/timeline`)
      .flush(timelineEvents());
    fixture.detectChanges();
  }

  function buttonWithText(text: string): HTMLButtonElement {
    return Array.from(element().querySelectorAll('button')).find((button) =>
      button.textContent?.includes(text),
    ) as HTMLButtonElement;
  }

  it('renders header, summary, pipeline progress and timeline from real data', () => {
    flushInitial();

    const text = element().textContent ?? '';
    expect(text).toContain('Jane Doe');
    expect(text).toContain('jane@example.com');
    expect(text).toContain('Backend Engineer');
    expect(text).toContain('SENIOR');
    expect(text).toContain('Accepted');
    expect(text).toContain('66.67');
    expect(text).toContain('Evaluation complete');
    expect(text).toContain('1 / 1 skills');
    // Real snapshotted pipeline steps, not hardcoded stages.
    expect(text).toContain('Knowledge check');
    expect(text).toContain('Short answers');
    // Timeline shows real events.
    expect(text).toContain('Assessment completed');
    expect(text).toContain('Application created');
    // No decision yet.
    expect(text).toContain('No decision yet');
  });

  it('never shows 0% when no score exists', () => {
    flushInitial(workspaceView({ assessment: null, score: null, status: 'INVITED' }), null);

    const text = element().textContent ?? '';
    expect(text).toContain('Not evaluated yet');
    expect(text).not.toContain('0%');
    expect(text).toContain('The assessment pipeline starts when the candidate accepts');
  });

  it('opens the existing live interview when scheduling returns a conflict', () => {
    flushInitial();

    fixture.componentInstance.scheduleLiveInterview();
    const createRequest = httpMock.expectOne(`${BASE}/orgs/${ORG}/live-interviews`);
    expect(createRequest.request.method).toBe('POST');
    createRequest.flush(
      { error: { code: 'CONFLICT', message: 'A live interview already exists for this application.' } },
      { status: 409, statusText: 'Conflict' },
    );

    const listRequest = httpMock.expectOne(`${BASE}/orgs/${ORG}/live-interviews`);
    expect(listRequest.request.method).toBe('GET');
    listRequest.flush([
      {
        id: '01INTERVIEWAAAAAAAAAAAAAAA',
        applicationId: APP,
        status: 'SCHEDULED',
        scheduledAt: null,
        durationMinutes: 60,
        jobTitle: 'Backend Engineer',
        candidateName: 'Jane Doe',
        participantCount: 0,
      },
    ]);

    expect(fixture.componentInstance.schedulingLive()).toBeFalse();
  });

  it('surfaces the backend reason when live interview scheduling fails', () => {
    flushInitial(workspaceView({ status: 'ACCEPTED' }));

    fixture.componentInstance.scheduleLiveInterview();
    const request = httpMock.expectOne(`${BASE}/orgs/${ORG}/live-interviews`);
    request.flush(
      { error: { code: 'CONFLICT', message: 'A live interview can only be scheduled for an accepted application.' } },
      { status: 409, statusText: 'Conflict' },
    );

    const listRequest = httpMock.expectOne(`${BASE}/orgs/${ORG}/live-interviews`);
    listRequest.flush([]);

    expect(notifications.notify).toHaveBeenCalledWith(
      'warning',
      'A live interview can only be scheduled for an accepted application.',
    );
  });

  it('shows a safe error state for a foreign or missing application', () => {
    fixture.detectChanges();
    // Siblings first: forkJoin cancels them once the workspace read fails.
    httpMock.expectOne(`${BASE}/orgs/${ORG}/applications/${APP}/score`).flush(scoreView());
    httpMock.expectOne(`${BASE}/orgs/${ORG}/applications/${APP}/notes`).flush([]);
    httpMock.expectOne(`${BASE}/orgs/${ORG}/applications/${APP}/timeline`).flush([]);
    httpMock.expectOne(`${BASE}/orgs/${ORG}/applications/${APP}/workspace`).flush(
      { error: { code: 'NOT_FOUND', message: 'Not found' } },
      { status: 404, statusText: 'Not Found' },
    );
    httpMock.expectOne(`${BASE}/orgs/${ORG}/ai/status`).flush({ enabled: false, model: 'test' });
    httpMock
      .expectOne(`${BASE}/orgs/${ORG}/applications/${APP}/integrity`)
      .flush({ error: { code: 'NOT_FOUND', message: 'Not found' } }, {
        status: 404,
        statusText: 'Not Found',
      });
    fixture.detectChanges();

    expect(element().textContent).toContain(
      'This application does not exist in your organization.',
    );
  });

  it('opens evidence lazily from a skill card and filters the questions', () => {
    flushInitial();

    const skillCard = element().querySelector('.ws__skill') as HTMLButtonElement;
    skillCard.click();
    fixture.detectChanges();
    flushEvidence();

    // Both questions belong to Java — filter chip is active.
    const chip = element().querySelector('.wse__chip--active');
    expect(chip?.textContent).toContain('Java');
    expect(element().querySelectorAll('.wse__question-row').length).toBe(2);
  });

  it('saves a rubric through P9 and recalculates immediately', () => {
    flushInitial(
      workspaceView({
        score: { ...workspaceView().score!, state: 'MANUAL_REVIEW_REQUIRED', pendingReviewCount: 1 },
      }),
      scoreView({ state: 'MANUAL_REVIEW_REQUIRED', verdict: 'MANUAL_REVIEW' }),
    );

    // Expand the reviewable question.
    const rows = element().querySelectorAll<HTMLButtonElement>('.wse__question-row');
    rows[1].click();
    fixture.detectChanges();
    flushEvidence();
    rows[1].click(); // collapse
    fixture.detectChanges();
    element().querySelectorAll<HTMLButtonElement>('.wse__question-row')[1].click();
    fixture.detectChanges();

    expect(element().textContent).toContain('Correctness');

    const scoreInput = element().querySelector('.wse__criterion-score') as HTMLInputElement;
    scoreInput.value = '8';
    scoreInput.dispatchEvent(new Event('input'));
    fixture.detectChanges();

    const save = buttonWithText('Save evaluation');
    expect(save.disabled).toBeFalse();
    save.click();

    const put = httpMock.expectOne(
      `${BASE}/orgs/${ORG}/applications/${APP}/questions/Q2/manual-evaluation`,
    );
    expect(put.request.method).toBe('PUT');
    expect(put.request.body.criteria).toEqual([{ id: 'correctness', score: 8, note: null }]);
    put.flush({ evaluationId: 'E1' });

    // The P9 recalculation runs right after; the fresh score replaces the old.
    const recalc = httpMock.expectOne(`${BASE}/orgs/${ORG}/applications/${APP}/score/recalculate`);
    expect(recalc.request.method).toBe('POST');
    recalc.flush(scoreView({ state: 'COMPLETED', verdict: 'MAYBE' }));
    fixture.detectChanges();

    flushEvidence();
    flushRefresh();
  });

  it('creates a recruiter note and refreshes the composition', () => {
    flushInitial();

    const composer = element().querySelector('.wsn__composer textarea') as HTMLTextAreaElement;
    composer.value = 'Needs deeper system-design review.';
    composer.dispatchEvent(new Event('input'));
    fixture.detectChanges();

    buttonWithText('Save note').click();

    const post = httpMock.expectOne(`${BASE}/orgs/${ORG}/applications/${APP}/notes`);
    expect(post.request.method).toBe('POST');
    expect(post.request.body).toEqual({ body: 'Needs deeper system-design review.' });
    post.flush(noteView({ body: 'Needs deeper system-design review.' }));
    fixture.detectChanges();

    // Notes reload + workspace/timeline refresh.
    httpMock
      .expectOne(`${BASE}/orgs/${ORG}/applications/${APP}/notes`)
      .flush([noteView({ body: 'Needs deeper system-design review.' })]);
    flushRefresh();

    expect(element().textContent).toContain('Needs deeper system-design review.');
    expect(element().textContent).toContain('Sarah Martin');
  });

  it('only offers edit and delete on own notes', () => {
    flushInitial(workspaceView(), scoreView(), [
      noteView({ id: 'N1', editable: true, body: 'Mine' }),
      noteView({ id: 'N2', editable: false, body: 'Someone else', authorName: 'Other One' }),
    ]);

    const notes = element().querySelectorAll('.wsn__note');
    expect(notes[0].textContent).toContain('Edit');
    expect(notes[1].textContent).not.toContain('Edit');
  });

  it('records a decision through the confirmation dialog with a concurrency guard', () => {
    flushInitial();

    buttonWithText('Hire').click();
    fixture.detectChanges();

    const dialog = element().querySelector('.wsd__dialog');
    expect(dialog).toBeTruthy();
    expect(dialog?.textContent).toContain('Confirm decision');
    expect(dialog?.textContent).toContain('Jane Doe');
    expect(dialog?.textContent).toContain('66.67');

    buttonWithText('Confirm decision').click();

    const post = httpMock.expectOne(`${BASE}/orgs/${ORG}/applications/${APP}/decision`);
    expect(post.request.method).toBe('POST');
    expect(post.request.body).toEqual({ decision: 'HIRE', reason: null, expectedCurrent: 'NONE' });
    post.flush([
      { id: 'D1', decision: 'HIRE', reason: null, decidedBy: 'Sarah Martin', createdAt: '2026-08-19T13:00:00' },
    ]);
    fixture.detectChanges();
    flushRefresh(
      workspaceView({
        decision: {
          current: {
            id: 'D1',
            decision: 'HIRE',
            reason: null,
            decidedBy: 'Sarah Martin',
            createdAt: '2026-08-19T13:00:00',
          },
          blocked: false,
          blockedReason: null,
        },
      }),
    );

    // Dialog closed, history visible with the recorded decision.
    expect(element().querySelector('.wsd__dialog')).toBeNull();
    expect(element().textContent).toContain('Sarah Martin');
    expect(element().querySelectorAll('.wsd__history-item').length).toBe(1);
  });

  it('requires a reason before a NO_HIRE decision can be confirmed', () => {
    flushInitial();

    buttonWithText('No hire').click();
    fixture.detectChanges();

    const confirm = buttonWithText('Confirm decision');
    expect(confirm.disabled).toBeTrue();

    const reason = element().querySelector('.wsd__dialog textarea') as HTMLTextAreaElement;
    reason.value = 'Not enough system design depth.';
    reason.dispatchEvent(new Event('input'));
    fixture.detectChanges();

    expect(buttonWithText('Confirm decision').disabled).toBeFalse();
  });

  it('blocks decisions while manual review is pending and explains why', () => {
    flushInitial(
      workspaceView({
        decision: {
          current: null,
          blocked: true,
          blockedReason: 'Decision unavailable until required evaluations are completed.',
        },
      }),
    );

    expect(element().textContent).toContain(
      'Decision unavailable until required evaluations are completed.',
    );
    // The decision buttons are not offered at all.
    expect(element().querySelector('.wsd__actions')).toBeNull();
  });

  it('surfaces a decision conflict from another recruiter honestly', () => {
    flushInitial();

    buttonWithText('Maybe').click();
    fixture.detectChanges();
    buttonWithText('Confirm decision').click();

    httpMock.expectOne(`${BASE}/orgs/${ORG}/applications/${APP}/decision`).flush(
      { error: { code: 'DECISION_CONFLICT', message: 'The decision changed in the meantime.' } },
      { status: 409, statusText: 'Conflict' },
    );
    fixture.detectChanges();

    // The dialog stays open with the honest message.
    expect(element().querySelector('.wsd__dialog')).toBeTruthy();
    expect(element().textContent).toContain('The decision changed in the meantime.');
  });

  it('moves the application through the existing lifecycle from the header', () => {
    flushInitial();

    buttonWithText('Move…').click();
    fixture.detectChanges();
    buttonWithText('Withdrawn').click();

    const patch = httpMock.expectOne(`${BASE}/orgs/${ORG}/applications/${APP}`);
    expect(patch.request.method).toBe('PATCH');
    expect(patch.request.body).toEqual({ status: 'WITHDRAWN' });
    patch.flush({});
    fixture.detectChanges();
    flushRefresh(workspaceView({ status: 'WITHDRAWN' }));

    expect(element().textContent).toContain('Withdrawn');
  });
});
