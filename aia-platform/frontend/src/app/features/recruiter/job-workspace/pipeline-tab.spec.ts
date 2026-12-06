import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { environment } from '../../../../environments/environment';
import { apiErrorInterceptor } from '../../../core/interceptors/api-error.interceptor';
import { OrgContextService } from '../../../core/tenancy/org-context.service';
import { Job, Pipeline } from '../data/job.models';
import { JobPipelineTab } from './pipeline-tab';
import { JobWorkspaceStore } from './job-workspace.store';

const BASE = environment.apiBaseUrl;
const ORG = '01HZZZZZZZZZZZZZZZZZZZZZZZ';
const JOB_ID = '01JOBAAAAAAAAAAAAAAAAAAAAA';
const PIPELINES_URL = `${BASE}/orgs/${ORG}/jobs/${JOB_ID}/pipelines`;

function job(overrides: Partial<Job> = {}): Job {
  return {
    id: JOB_ID,
    title: 'Backend Engineer',
    description: null,
    seniorityLevel: null,
    location: null,
    stack: [],
    salaryRange: null,
    status: 'DRAFT',
    archived: false,
    archivedAt: null,
    pipelineState: 'NONE',
    createdAt: '2026-08-20T10:00:00',
    updatedAt: null,
    ...overrides,
  };
}

function draftPipeline(overrides: Partial<Pipeline> = {}): Pipeline {
  return {
    id: 'PIPE1',
    name: 'Backend flow',
    jobId: JOB_ID,
    activeVersionNo: null,
    draftVersionNo: 1,
    versions: [
      {
        versionNo: 1,
        status: 'DRAFT',
        active: false,
        stepCount: 2,
        publishedAt: null,
        createdAt: '2026-08-20T10:00:00',
      },
    ],
    draft: {
      versionNo: 1,
      status: 'DRAFT',
      active: false,
      publishedAt: null,
      steps: [
        {
          orderIdx: 0,
          type: 'SCREENING',
          title: 'Screening call',
          durationSec: 900,
          config: null,
          questionSelection: null,
        },
        {
          orderIdx: 1,
          type: 'CODE',
          title: 'Take-home',
          durationSec: 5400,
          config: null,
          questionSelection: null,
        },
      ],
    },
    active: null,
    ...overrides,
  };
}

describe('JobPipelineTab', () => {
  let fixture: ComponentFixture<JobPipelineTab>;
  let component: JobPipelineTab;
  let httpMock: HttpTestingController;
  let store: JobWorkspaceStore;

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [JobPipelineTab],
      providers: [
        provideHttpClient(withInterceptors([apiErrorInterceptor])),
        provideHttpClientTesting(),
        JobWorkspaceStore,
        { provide: OrgContextService, useValue: { orgId: () => ORG, activeOrg: () => null } },
      ],
    }).compileComponents();

    httpMock = TestBed.inject(HttpTestingController);
    store = TestBed.inject(JobWorkspaceStore);
    store.job.set(job());
    store.loading.set(false);
    fixture = TestBed.createComponent(JobPipelineTab);
    component = fixture.componentInstance;
  });

  afterEach(() => httpMock.verify());

  function element(): HTMLElement {
    return fixture.nativeElement as HTMLElement;
  }

  function initWith(pipelines: Pipeline[]): void {
    fixture.detectChanges();
    httpMock.expectOne(PIPELINES_URL).flush(pipelines);
    if (pipelines.length === 0) {
      httpMock.expectOne(`${BASE}/orgs/${ORG}/pipeline-templates`).flush([]);
    }
    fixture.detectChanges();
  }

  it('shows the creation panel when the job has no pipeline yet', () => {
    initWith([]);

    expect(element().textContent).toContain('Design the interview pipeline');
    const createButton = element().querySelector('#create-pipeline') as HTMLButtonElement;
    expect(createButton.disabled).toBeTrue();

    component.newPipelineName.set('Backend flow');
    fixture.detectChanges();
    expect(createButton.disabled).toBeFalse();

    createButton.click();
    const request = httpMock.expectOne(PIPELINES_URL);
    expect(request.request.method).toBe('POST');
    expect(request.request.body.name).toBe('Backend flow');
    request.flush(draftPipeline({ draft: { ...draftPipeline().draft!, steps: [] } }));
    fixture.detectChanges();

    expect(element().textContent).toContain('No steps yet');
  });

  it('renders draft steps in order with editable fields', async () => {
    initWith([draftPipeline()]);
    await fixture.whenStable();
    fixture.detectChanges();

    const steps = element().querySelectorAll('.pipeline__step');
    expect(steps.length).toBe(2);
    expect((steps[0].querySelector('.pipeline__step-title') as HTMLInputElement).value).toBe(
      'Screening call',
    );
    expect(element().querySelector('.rc-badge--draft')?.textContent).toContain('Draft · v1');
  });

  it('adds, reorders and removes steps, then saves the draft in on-screen order', () => {
    initWith([draftPipeline()]);

    component.addStep();
    fixture.detectChanges();
    expect(component.steps().length).toBe(3);

    // Keyboard-accessible reorder: move the new step (index 2) up.
    component.moveStep(2, -1);
    component.steps.update((steps) =>
      steps.map((step, i) => (i === 1 ? { ...step, title: 'Inserted step' } : step)),
    );
    component.removeStep(2);
    fixture.detectChanges();
    expect(component.steps().length).toBe(2);

    component.saveDraft();
    const request = httpMock.expectOne(`${PIPELINES_URL}/PIPE1/draft`);
    expect(request.request.method).toBe('PUT');
    expect(request.request.body.steps.length).toBe(2);
    expect(request.request.body.steps[1].title).toBe('Inserted step');
    request.flush(draftPipeline());
  });

  it('activates the draft and refreshes the workspace job', () => {
    initWith([draftPipeline()]);

    component.activate();
    const request = httpMock.expectOne(`${PIPELINES_URL}/PIPE1/versions/1/activate`);
    expect(request.request.method).toBe('POST');
    request.flush(
      draftPipeline({
        activeVersionNo: 1,
        draftVersionNo: null,
        draft: null,
        active: { ...draftPipeline().draft!, status: 'PUBLISHED', active: true },
      }),
    );
    // Activation refreshes the job (pipeline state badge in the header).
    httpMock.expectOne(`${BASE}/orgs/${ORG}/jobs/${JOB_ID}`).flush(job({ pipelineState: 'ACTIVE' }));
    fixture.detectChanges();

    expect(element().querySelector('.rc-badge--active-version')?.textContent).toContain(
      'Active · v1',
    );
  });

  it('surfaces server-side activation validation errors', () => {
    initWith([draftPipeline()]);

    component.activate();
    httpMock.expectOne(`${PIPELINES_URL}/PIPE1/versions/1/activate`).flush(
      {
        error: {
          code: 'PIPELINE_NOT_ACTIVATABLE',
          message: 'The pipeline version cannot be activated.',
          fields: [{ field: 'steps', code: 'EMPTY', message: 'the pipeline needs at least one step' }],
        },
      },
      { status: 422, statusText: 'Unprocessable Entity' },
    );
    fixture.detectChanges();

    expect(element().querySelector('.rc-form-error')?.textContent).toContain(
      'at least one step',
    );
  });

  it('communicates immutability: editing while a version is active shows the draft notice', () => {
    const activeDetail = {
      versionNo: 1,
      status: 'PUBLISHED' as const,
      active: true,
      publishedAt: '2026-08-21T10:00:00',
      steps: draftPipeline().draft!.steps,
    };
    initWith([
      draftPipeline({
        activeVersionNo: 1,
        draftVersionNo: 2,
        active: activeDetail,
        draft: { ...draftPipeline().draft!, versionNo: 2 },
        versions: [
          {
            versionNo: 2,
            status: 'DRAFT',
            active: false,
            stepCount: 2,
            publishedAt: null,
            createdAt: '2026-08-22T09:00:00',
          },
          {
            versionNo: 1,
            status: 'PUBLISHED',
            active: true,
            stepCount: 2,
            publishedAt: '2026-08-21T10:00:00',
            createdAt: '2026-08-20T10:00:00',
          },
        ],
      }),
    ]);

    expect(element().querySelector('.rc-notice')?.textContent).toContain(
      'Version 1 stays active for new candidates',
    );
    // History lists both versions; only one is Active.
    const historyRows = element().querySelectorAll('.pipeline__history-table tbody tr');
    expect(historyRows.length).toBe(2);
    expect(element().querySelectorAll('.pipeline__history-table .rc-badge--active-version').length).toBe(1);
  });

  // ---- Question selection (Prompt 05) -----------------------------------------

  function questionSummary(id: string, title: string) {
    return {
      id,
      type: 'CODE',
      lifecycle: 'ACTIVE',
      antiCheatLevel: 'MEDIUM',
      title,
      difficulty: 2,
      tags: [],
      skills: ['Java'],
      currentVersionNo: 1,
      draftVersionNo: null,
      versionCount: 1,
      createdAt: '2026-08-20T10:00:00',
      updatedAt: null,
    };
  }

  it('shows the question panel only for assessment steps', () => {
    initWith([draftPipeline()]);

    const toggles = element().querySelectorAll('.pipeline__questions-toggle');
    // SCREENING carries no questions; CODE does.
    expect(toggles.length).toBe(1);
    expect(toggles[0].textContent).toContain('No questions selected');
  });

  it('browses the bank, adds questions and sends the selection on save', () => {
    initWith([draftPipeline()]);

    const codeStep = component.steps()[1];
    component.toggleQuestionPanel(codeStep);
    component.openPicker(codeStep);
    const listRequest = httpMock.expectOne(
      (r) =>
        r.url === `${BASE}/orgs/${ORG}/questions` &&
        r.params.get('type') === 'CODE' &&
        r.params.get('status') === 'ACTIVE',
    );
    listRequest.flush({
      items: [questionSummary('Q1', 'FizzBuzz'), questionSummary('Q2', 'Bug hunt')],
      page: 0,
      size: 20,
      totalItems: 2,
      totalPages: 1,
    });
    fixture.detectChanges();

    const addButtons = element().querySelectorAll('.pipeline__picker-item .rc-btn');
    expect(addButtons.length).toBe(2);
    (addButtons[0] as HTMLButtonElement).click();
    fixture.detectChanges();

    expect(component.steps()[1].selection!.questions.length).toBe(1);
    // Adding the same question twice is prevented.
    expect((addButtons[0] as HTMLButtonElement).textContent).toContain('Added');

    component.saveDraft();
    const save = httpMock.expectOne(`${PIPELINES_URL}/PIPE1/draft`);
    const sent = save.request.body.steps[1].questionSelection;
    expect(sent.mode).toBe('FIXED');
    expect(sent.questions).toEqual([{ questionId: 'Q1', versionNo: null }]);
    save.flush(draftPipeline());
  });

  it('validates the pool size against the number of selected questions', () => {
    initWith([draftPipeline()]);

    const codeStep = component.steps()[1];
    component.toggleQuestionPanel(codeStep);
    codeStep.selection!.questions = [
      {
        questionId: 'Q1',
        versionNo: 1,
        title: 'FizzBuzz',
        type: 'CODE',
        difficulty: 2,
        archived: false,
      },
    ];
    component.setSelectionMode(codeStep, 'POOL');
    component.setPoolSize(codeStep, 5);
    expect(component.selectionValid(codeStep)).toBeFalse();
    expect(component.stepsValid()).toBeFalse();

    component.setPoolSize(codeStep, 1);
    expect(component.selectionValid(codeStep)).toBeTrue();
  });

  it('displays pinned versions on bound questions', () => {
    const pipeline = draftPipeline();
    pipeline.draft!.steps[1].questionSelection = {
      mode: 'FIXED',
      poolSize: null,
      questions: [
        {
          questionId: 'Q1',
          versionNo: 3,
          title: 'FizzBuzz',
          type: 'CODE',
          difficulty: 2,
          skills: ['Java'],
          archived: false,
        },
      ],
    };
    initWith([pipeline]);

    const codeStep = component.steps()[1];
    expect(codeStep.selection!.questions[0].versionNo).toBe(3);
    component.toggleQuestionPanel(codeStep);
    fixture.detectChanges();
    expect(element().querySelector('.pipeline__question-version')?.textContent).toContain(
      'v3 pinned',
    );
  });

  it('drops the question selection when the step type stops being an assessment', () => {
    const pipeline = draftPipeline();
    pipeline.draft!.steps[1].questionSelection = {
      mode: 'FIXED',
      poolSize: null,
      questions: [
        {
          questionId: 'Q1',
          versionNo: 1,
          title: 'FizzBuzz',
          type: 'CODE',
          difficulty: 2,
          skills: [],
          archived: false,
        },
      ],
    };
    initWith([pipeline]);

    const codeStep = component.steps()[1];
    component.onStepTypeChange(codeStep, 'SCREENING');
    expect(codeStep.selection).toBeNull();

    component.saveDraft();
    const save = httpMock.expectOne(`${PIPELINES_URL}/PIPE1/draft`);
    expect(save.request.body.steps[1].questionSelection).toBeNull();
    save.flush(draftPipeline());
  });

  it('freezes the builder when the job is archived', () => {
    store.job.set(job({ archived: true, status: 'CLOSED' }));
    initWith([draftPipeline()]);

    expect(element().textContent).toContain('read-only until the job is restored');
    expect(element().querySelector('#add-step')).toBeNull();
    expect(element().querySelector('#activate-pipeline')).toBeNull();
  });
});
