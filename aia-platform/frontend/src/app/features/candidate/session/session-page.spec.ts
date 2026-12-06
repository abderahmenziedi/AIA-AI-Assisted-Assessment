import { ComponentFixture, TestBed, discardPeriodicTasks, fakeAsync, tick } from '@angular/core/testing';
import { provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { ActivatedRoute, convertToParamMap } from '@angular/router';
import { environment } from '../../../../environments/environment';
import { apiErrorInterceptor } from '../../../core/interceptors/api-error.interceptor';
import {
  CodeRun,
  SessionQuestion,
  SessionRuntimeState,
  StepDetail,
} from '../data/candidate-session.api';
import { CandidateSessionPage } from './session-page';

const BASE = environment.apiBaseUrl;
const TOKEN = 'raw-session-token';
const AUTOSAVE_MS = 2500;

function qcmQuestion(overrides: Partial<SessionQuestion> = {}): SessionQuestion {
  return {
    questionId: 'q-qcm',
    versionNo: 3,
    type: 'QCM',
    title: 'HTTP fundamentals',
    statement: 'Which HTTP verbs are idempotent?',
    durationHintSec: null,
    qcm: {
      mode: 'MULTIPLE',
      options: [
        { id: 'opt-get', text: 'GET' },
        { id: 'opt-post', text: 'POST' },
        { id: 'opt-put', text: 'PUT' },
      ],
    },
    design: null,
    code: null,
    answer: null,
    ...overrides,
  };
}

function qrocQuestion(overrides: Partial<SessionQuestion> = {}): SessionQuestion {
  return {
    questionId: 'q-qroc',
    versionNo: 1,
    type: 'QROC',
    title: 'Explain caching',
    statement: 'Explain cache invalidation strategies.',
    durationHintSec: null,
    qcm: null,
    design: null,
    code: null,
    answer: null,
    ...overrides,
  };
}

function codeQuestion(): SessionQuestion {
  return {
    questionId: 'q-code',
    versionNo: 1,
    type: 'CODE',
    title: 'Reverse a string',
    statement: 'Implement reverse(s).',
    durationHintSec: null,
    qcm: null,
    design: null,
    code: [{ language: 'PYTHON', starterCode: 'def reverse(s):\n    pass\n' }],
    answer: null,
  };
}

function codeRun(overrides: Partial<CodeRun> = {}): CodeRun {
  return {
    runId: 'run-1',
    status: 'QUEUED',
    terminal: false,
    exitClass: null,
    compile: null,
    tests: null,
    durationMs: null,
    message: null,
    queuedAt: iso(),
    startedAt: null,
    completedAt: null,
    ...overrides,
  };
}

function designQuestion(): SessionQuestion {
  return {
    questionId: 'q-design',
    versionNo: 2,
    type: 'SYSTEM_DESIGN',
    title: 'Design a URL shortener',
    statement: 'Design the system end to end.',
    durationHintSec: null,
    qcm: null,
    design: {
      requirements: ['100M links', 'Low latency reads'],
      constraints: ['Single region'],
      deliverable: 'Written architecture description',
    },
    code: null,
    answer: null,
  };
}

/** Server-anchored ISO timestamps relative to the (fake) device clock. */
function iso(offsetMs = 0): string {
  return new Date(Date.now() + offsetMs).toISOString();
}

function runningStep(
  questions: SessionQuestion[],
  overrides: Partial<StepDetail> = {},
): StepDetail {
  return {
    order: 1,
    title: 'Knowledge check',
    type: 'QCM',
    durationSec: 600,
    status: 'IN_PROGRESS',
    startedAt: iso(),
    expiresAt: iso(125_000),
    questions,
    ...overrides,
  };
}

function runtimeState(overrides: Partial<SessionRuntimeState> = {}): SessionRuntimeState {
  return {
    status: 'READY',
    jobTitle: 'Senior Backend Engineer',
    organizationName: 'Acadelys',
    candidateName: 'Jane Doe',
    serverTime: iso(),
    startedAt: null,
    expiresAt: null,
    completedAt: null,
    totalSteps: 2,
    completedSteps: 0,
    currentStepOrder: null,
    steps: [
      { order: 1, title: 'Knowledge check', type: 'QCM', durationSec: 600, status: 'AVAILABLE', questionCount: 2 },
      { order: 2, title: 'Design exercise', type: 'SYSTEM_DESIGN', durationSec: 1800, status: 'LOCKED', questionCount: 1 },
    ],
    currentStep: null,
    ...overrides,
  };
}

function inProgressState(
  questions: SessionQuestion[],
  overrides: Partial<SessionRuntimeState> = {},
): SessionRuntimeState {
  return runtimeState({
    status: 'IN_PROGRESS',
    startedAt: iso(),
    expiresAt: iso(2_400_000),
    currentStepOrder: 1,
    steps: [
      { order: 1, title: 'Knowledge check', type: 'QCM', durationSec: 600, status: 'IN_PROGRESS', questionCount: questions.length },
      { order: 2, title: 'Design exercise', type: 'SYSTEM_DESIGN', durationSec: 1800, status: 'LOCKED', questionCount: 1 },
    ],
    currentStep: runningStep(questions),
    ...overrides,
  });
}

describe('CandidateSessionPage', () => {
  let fixture: ComponentFixture<CandidateSessionPage>;
  let httpMock: HttpTestingController;

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [CandidateSessionPage],
      providers: [
        provideHttpClient(withInterceptors([apiErrorInterceptor])),
        provideHttpClientTesting(),
        {
          provide: ActivatedRoute,
          useValue: { snapshot: { paramMap: convertToParamMap({ token: TOKEN }) } },
        },
      ],
    }).compileComponents();

    httpMock = TestBed.inject(HttpTestingController);
    fixture = TestBed.createComponent(CandidateSessionPage);
  });

  afterEach(() => httpMock.verify());

  function element(): HTMLElement {
    return fixture.nativeElement as HTMLElement;
  }

  function stateRequest() {
    const req = httpMock.expectOne(`${BASE}/candidate/sessions/${TOKEN}`);
    // The integrity status probe fires right after the state load (P15).
    flushIntegrityStatus();
    return req;
  }

  function textarea(): HTMLTextAreaElement {
    return element().querySelector('.asmt__textarea') as HTMLTextAreaElement;
  }

  it('shows a loading state, then the ready overview with the step outline', () => {
    fixture.detectChanges();
    expect(element().textContent).toContain('Loading your assessment');

    stateRequest().flush(runtimeState());
    fixture.detectChanges();

    const text = element().textContent ?? '';
    expect(text).toContain('Senior Backend Engineer');
    expect(text).toContain('Jane Doe');
    expect(text).toContain('Knowledge check');
    expect(text).toContain('Design exercise');
    expect(text).toContain('40 minutes');
    expect(text).toContain('Start assessment');
    // Future question content must never leak into the overview.
    expect(text).not.toContain('Which HTTP verbs are idempotent?');
  });

  it('starts the assessment and renders the QCM workspace', fakeAsync(() => {
    fixture.detectChanges();
    stateRequest().flush(runtimeState());
    fixture.detectChanges();

    (element().querySelector('.asmt__cta') as HTMLButtonElement).click();
    const start = httpMock.expectOne(`${BASE}/candidate/sessions/${TOKEN}/start`);
    expect(start.request.method).toBe('POST');
    start.flush(inProgressState([qcmQuestion()]));
    fixture.detectChanges();

    const text = element().textContent ?? '';
    expect(text).toContain('Which HTTP verbs are idempotent?');
    expect(text).toContain('Choose all that apply.');
    expect(element().querySelectorAll('.asmt__option').length).toBe(3);
    expect(element().querySelectorAll('input[type="checkbox"]').length).toBe(3);
    discardPeriodicTasks();
  }));

  it('autosaves a QCM selection after the debounce delay', fakeAsync(() => {
    fixture.detectChanges();
    stateRequest().flush(inProgressState([qcmQuestion()]));
    fixture.detectChanges();

    const inputs = element().querySelectorAll<HTMLInputElement>('.asmt__option input');
    inputs[0].click();
    inputs[2].click();
    fixture.detectChanges();
    expect(element().textContent).toContain('Unsaved changes');

    tick(AUTOSAVE_MS);
    const save = httpMock.expectOne(
      `${BASE}/candidate/sessions/${TOKEN}/steps/1/answers/q-qcm`,
    );
    expect(save.request.method).toBe('PUT');
    expect(save.request.body).toEqual({
      payload: { selectedOptionIds: ['opt-get', 'opt-put'] },
    });
    save.flush({ savedAt: iso(), serverVersion: 2 });
    fixture.detectChanges();

    expect(element().textContent).toContain('Saved');
    discardPeriodicTasks();
  }));

  it('renders QROC with a live character count and saves on blur', fakeAsync(() => {
    fixture.detectChanges();
    stateRequest().flush(inProgressState([qrocQuestion()]));
    fixture.detectChanges();

    const area = textarea();
    area.value = 'LRU eviction';
    area.dispatchEvent(new Event('input'));
    fixture.detectChanges();
    expect(element().textContent).toContain('12 characters');

    area.dispatchEvent(new Event('blur'));
    const save = httpMock.expectOne(
      `${BASE}/candidate/sessions/${TOKEN}/steps/1/answers/q-qroc`,
    );
    expect(save.request.body).toEqual({ payload: { text: 'LRU eviction' } });
    save.flush({ savedAt: iso(), serverVersion: 1 });
    fixture.detectChanges();

    expect(element().textContent).toContain('Saved');
    discardPeriodicTasks();
  }));

  it('renders the system design brief and workspace', fakeAsync(() => {
    fixture.detectChanges();
    stateRequest().flush(inProgressState([designQuestion()]));
    fixture.detectChanges();

    const text = element().textContent ?? '';
    expect(text).toContain('Requirements');
    expect(text).toContain('100M links');
    expect(text).toContain('Constraints');
    expect(text).toContain('Single region');
    expect(text).toContain('Deliverable');
    expect(text).toContain('Written architecture description');
    expect(textarea()).not.toBeNull();
    discardPeriodicTasks();
  }));

  it('reports save failures honestly and retries on demand', fakeAsync(() => {
    fixture.detectChanges();
    stateRequest().flush(inProgressState([qrocQuestion()]));
    fixture.detectChanges();

    const area = textarea();
    area.value = 'Draft under bad network';
    area.dispatchEvent(new Event('input'));
    tick(AUTOSAVE_MS);
    httpMock
      .expectOne(`${BASE}/candidate/sessions/${TOKEN}/steps/1/answers/q-qroc`)
      .error(new ProgressEvent('error'));
    fixture.detectChanges();

    expect(element().textContent).toContain('Unable to save your latest changes.');
    const retry = Array.from(element().querySelectorAll('button')).find((button) =>
      button.textContent?.includes('Retry'),
    );
    retry!.click();
    // Retry re-saves the answer (PUT), it does not reload the session state.
    httpMock
      .expectOne(`${BASE}/candidate/sessions/${TOKEN}/steps/1/answers/q-qroc`)
      .flush({ savedAt: iso(), serverVersion: 3 });
    fixture.detectChanges();

    expect(element().textContent).toContain('Saved');
    expect(element().textContent).not.toContain('Unable to save');
    discardPeriodicTasks();
  }));

  it('restores saved answers and remaining time on resume', fakeAsync(() => {
    fixture.detectChanges();
    stateRequest().flush(
      inProgressState([
        qrocQuestion({
          answer: {
            payload: { text: 'Answer from a previous visit' },
            serverVersion: 4,
            savedAt: iso(-60_000),
            submittedAt: null,
          },
        }),
      ]),
    );
    fixture.detectChanges();

    expect(textarea().value).toBe('Answer from a previous visit');
    // 125s remaining, anchored to the server clock — not restarted.
    expect(element().textContent).toContain('02:05');
    discardPeriodicTasks();
  }));

  it('submits a step only after explicit confirmation', fakeAsync(() => {
    fixture.detectChanges();
    stateRequest().flush(inProgressState([qcmQuestion()]));
    fixture.detectChanges();

    const footerSubmit = Array.from(element().querySelectorAll('.asmt__footer button')).find(
      (button) => button.textContent?.includes('Submit step'),
    ) as HTMLButtonElement;
    footerSubmit.click();
    fixture.detectChanges();

    const dialog = element().querySelector('.asmt__confirm');
    expect(dialog).not.toBeNull();
    expect(dialog!.textContent).toContain('Submit this step?');
    expect(dialog!.textContent).toContain("You won't be able to change your answers");

    (dialog!.querySelector('.asmt__cta--ghost') as HTMLButtonElement).click();
    fixture.detectChanges();
    expect(element().querySelector('.asmt__confirm')).toBeNull();
    httpMock.expectNone(`${BASE}/candidate/sessions/${TOKEN}/steps/1/submit`);

    footerSubmit.click();
    fixture.detectChanges();
    const confirm = Array.from(
      element().querySelectorAll('.asmt__confirm button'),
    ).find((button) => button.textContent?.trim() === 'Submit step') as HTMLButtonElement;
    confirm.click();

    const submit = httpMock.expectOne(`${BASE}/candidate/sessions/${TOKEN}/steps/1/submit`);
    expect(submit.request.method).toBe('POST');
    submit.flush(
      inProgressState([], {
        completedSteps: 1,
        currentStepOrder: 2,
        currentStep: runningStep([], {
          order: 2,
          title: 'Design exercise',
          type: 'SYSTEM_DESIGN',
          durationSec: 1800,
          status: 'AVAILABLE',
          startedAt: null,
          expiresAt: null,
          questions: null,
        }),
      }),
    );
    fixture.detectChanges();

    // Next step waits behind an explicit start — its timer has not begun.
    expect(element().textContent).toContain('Start step 2');
    discardPeriodicTasks();
  }));

  function completedState(): SessionRuntimeState {
    return runtimeState({
      status: 'COMPLETED',
      completedAt: iso(),
      completedSteps: 2,
      steps: [
        { order: 1, title: 'Knowledge check', type: 'QCM', durationSec: 600, status: 'COMPLETED', questionCount: 2 },
        { order: 2, title: 'Design exercise', type: 'SYSTEM_DESIGN', durationSec: 1800, status: 'COMPLETED', questionCount: 1 },
      ],
    });
  }

  function resultRequest() {
    return httpMock.expectOne(`${BASE}/candidate/sessions/${TOKEN}/result`);
  }

  it('shows the completion screen after the final submission', fakeAsync(() => {
    fixture.detectChanges();
    stateRequest().flush(completedState());
    // Evaluation still pending: the thank-you copy stands alone.
    resultRequest().flush({ status: 'PENDING', overallPercent: null, skills: null });
    fixture.detectChanges();

    const text = element().textContent ?? '';
    expect(text).toContain('Assessment completed');
    expect(text).toContain('Thank you, Jane Doe');
    expect(text).toContain('Senior Backend Engineer');
    expect(text).not.toContain('Overall score');
    discardPeriodicTasks();
  }));

  it('shows the candidate-safe result once the evaluation is complete', fakeAsync(() => {
    fixture.detectChanges();
    stateRequest().flush(completedState());
    resultRequest().flush({
      status: 'AVAILABLE',
      overallPercent: 66.67,
      skills: [
        { name: 'Java', percent: 66.67 },
        { name: 'Algorithms', percent: 100 },
      ],
    });
    fixture.detectChanges();

    const text = element().textContent ?? '';
    expect(text).toContain('Overall score');
    expect(text).toContain('67%');
    expect(text).toContain('Java');
    expect(text).toContain('Algorithms');
    expect(text).toContain('100%');
    // Recruiter material never reaches the candidate view.
    expect(text).not.toContain('verdict');
    expect(text).not.toContain('Hire');
    discardPeriodicTasks();
  }));

  it('keeps the completion screen intact when the result endpoint fails', fakeAsync(() => {
    fixture.detectChanges();
    stateRequest().flush(completedState());
    resultRequest().error(new ProgressEvent('error'));
    fixture.detectChanges();

    expect(element().textContent).toContain('Assessment completed');
    discardPeriodicTasks();
  }));

  it('shows the expired state without offering further edits', () => {
    fixture.detectChanges();
    stateRequest().flush(runtimeState({ status: 'EXPIRED' }));
    fixture.detectChanges();

    const text = element().textContent ?? '';
    expect(text).toContain("Time's up");
    expect(text).toContain('Every answer you saved was kept');
    expect(element().querySelector('.asmt__textarea')).toBeNull();
  });

  it('maps unknown tokens to a neutral unavailable state', () => {
    fixture.detectChanges();
    stateRequest().flush(
      { error: { code: 'NOT_FOUND', message: 'Not found' } },
      { status: 404, statusText: 'Not Found' },
    );
    fixture.detectChanges();

    expect(element().textContent).toContain('That assessment is not available.');
  });

  it('offers retry on network errors without losing the token', () => {
    fixture.detectChanges();
    stateRequest().error(new ProgressEvent('error'));
    fixture.detectChanges();

    expect(element().textContent).toContain('Unable to load your assessment.');
    const retry = Array.from(element().querySelectorAll('button')).find((button) =>
      button.textContent?.includes('Try again'),
    );
    retry!.click();
    const retried = httpMock.expectOne(`${BASE}/candidate/sessions/${TOKEN}`);
    retried.flush(runtimeState());
    // refresh() re-fetches state only; the integrity probe is NOT re-fired
    // (it belongs to the component lifecycle, not the store retry).
    fixture.detectChanges();

    expect(element().textContent).toContain('Start assessment');
  });

  it('shows the not-ready state when no pipeline was active at acceptance', () => {
    fixture.detectChanges();
    stateRequest().flush(
      { error: { code: 'SESSION_NOT_READY', message: 'Not ready' } },
      { status: 409, statusText: 'Conflict' },
    );
    fixture.detectChanges();

    expect(element().textContent).toContain("Your assessment isn't ready yet");
  });

  // ------------------------------------------------------------------
  // Code execution (P8)
  // ------------------------------------------------------------------

  function historyRequest() {
    return httpMock.expectOne(
      `${BASE}/candidate/sessions/${TOKEN}/steps/1/code-runs?questionId=q-code`,
    );
  }

  function runButton(): HTMLButtonElement {
    return element().querySelector('.asmt__code-actions button') as HTMLButtonElement;
  }

  it('restores the latest run and the remaining budget for code questions', fakeAsync(() => {
    fixture.detectChanges();
    stateRequest().flush(inProgressState([codeQuestion()]));
    fixture.detectChanges();

    historyRequest().flush({
      runs: [
        codeRun({
          status: 'COMPLETED',
          terminal: true,
          durationMs: 420,
          tests: {
            total: 3,
            passed: 3,
            failed: 0,
            hiddenTotal: 1,
            hiddenPassed: 1,
            cases: [{ name: 'reverses a word', passed: true, message: null, durationMs: 12 }],
          },
        }),
      ],
      remainingRuns: 7,
    });
    fixture.detectChanges();

    const text = element().textContent ?? '';
    expect(text).toContain('7 runs left');
    expect(text).toContain('All tests passed');
    expect(text).toContain('3 / 3 tests passed');
    expect(text).toContain('including 1 / 1 hidden');
    expect(text).toContain('reverses a word');
    expect(runButton().disabled).toBeFalse();
    discardPeriodicTasks();
  }));

  it('runs code and polls until the sandbox returns a terminal result', fakeAsync(() => {
    fixture.detectChanges();
    stateRequest().flush(inProgressState([codeQuestion()]));
    fixture.detectChanges();
    historyRequest().flush({ runs: [], remainingRuns: 10 });
    fixture.detectChanges();

    runButton().click();
    fixture.detectChanges();

    const request = httpMock.expectOne(`${BASE}/candidate/sessions/${TOKEN}/steps/1/code-runs`);
    expect(request.request.method).toBe('POST');
    expect(request.request.body).toEqual({
      questionId: 'q-code',
      language: 'PYTHON',
      sourceCode: 'def reverse(s):\n    pass\n',
    });
    request.flush(codeRun());
    fixture.detectChanges();

    // In flight: queued state, sandbox note, locally decremented budget.
    let text = element().textContent ?? '';
    expect(text).toContain('Queued');
    expect(text).toContain('secure sandbox');
    expect(text).toContain('9 runs left');
    expect(runButton().disabled).toBeTrue();

    tick(1500);
    httpMock
      .expectOne(`${BASE}/candidate/sessions/${TOKEN}/steps/1/code-runs/run-1`)
      .flush(
        codeRun({
          status: 'TEST_FAILURE',
          terminal: true,
          durationMs: 812,
          tests: {
            total: 3,
            passed: 2,
            failed: 1,
            hiddenTotal: 0,
            hiddenPassed: 0,
            cases: [
              {
                name: 'handles empty input',
                passed: false,
                message: 'expected "" but got None',
                durationMs: 8,
              },
            ],
          },
        }),
      );
    fixture.detectChanges();

    text = element().textContent ?? '';
    expect(text).toContain('Some tests failed');
    expect(text).toContain('2 / 3 tests passed');
    expect(text).toContain('handles empty input');
    expect(runButton().disabled).toBeFalse();

    // Terminal result: polling has stopped.
    tick(3000);
    httpMock.expectNone(`${BASE}/candidate/sessions/${TOKEN}/steps/1/code-runs/run-1`);
    discardPeriodicTasks();
  }));

  it('surfaces run-policy rejections without losing the workspace', fakeAsync(() => {
    fixture.detectChanges();
    stateRequest().flush(inProgressState([codeQuestion()]));
    fixture.detectChanges();
    historyRequest().flush({ runs: [], remainingRuns: 10 });
    fixture.detectChanges();

    runButton().click();
    httpMock
      .expectOne(`${BASE}/candidate/sessions/${TOKEN}/steps/1/code-runs`)
      .flush(
        { error: { code: 'RUN_COOLDOWN', message: 'Cooldown active' } },
        { status: 429, statusText: 'Too Many Requests' },
      );
    fixture.detectChanges();

    expect(element().textContent).toContain('Please wait a few seconds between runs.');
    expect(runButton().disabled).toBeFalse();
    discardPeriodicTasks();
  }));

  /** The integrity status probe fires on every session load (P15). */
  function flushIntegrityStatus(): void {
    httpMock
      .expectOne(`${BASE}/candidate/sessions/${TOKEN}/integrity-status`)
      .flush({ monitoringActive: false });
  }
});
