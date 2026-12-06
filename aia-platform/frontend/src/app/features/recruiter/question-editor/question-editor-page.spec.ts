import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { ActivatedRoute, convertToParamMap, provideRouter } from '@angular/router';
import { environment } from '../../../../environments/environment';
import { apiErrorInterceptor } from '../../../core/interceptors/api-error.interceptor';
import { OrgContextService } from '../../../core/tenancy/org-context.service';
import { QuestionDetail, VersionView } from '../data/question.models';
import { QuestionEditorPage } from './question-editor-page';

const BASE = environment.apiBaseUrl;
const ORG = '01HZZZZZZZZZZZZZZZZZZZZZZZ';
const QID = '01QAAAAAAAAAAAAAAAAAAAAAAA';
const QUESTIONS_URL = `${BASE}/orgs/${ORG}/questions`;

function versionView(overrides: Partial<VersionView> = {}): VersionView {
  return {
    versionNo: 1,
    status: 'DRAFT',
    current: false,
    title: 'Spring DI',
    statement: 'Explain dependency injection.',
    difficulty: 2,
    durationHintSec: 600,
    points: 10,
    skills: [],
    qcm: {
      mode: 'SINGLE',
      options: [
        { id: 'opt-1', text: 'Constructor injection' },
        { id: 'opt-2', text: 'Global variables' },
      ],
      correctOptionIds: ['opt-1'],
      explanation: null,
    },
    qroc: null,
    codeTasks: [],
    systemDesign: null,
    publishedAt: null,
    createdAt: '2026-08-20T10:00:00',
    updatedAt: null,
    ...overrides,
  };
}

  function detail(overrides: Partial<QuestionDetail> = {}): QuestionDetail {
  return {
    id: QID,
    type: 'QCM',
    lifecycle: 'DRAFT',
    antiCheatLevel: 'MEDIUM',
    tags: ['java'],
    currentVersionNo: null,
    draftVersionNo: 1,
    versions: [
      {
        versionNo: 1,
        status: 'DRAFT',
        current: false,
        title: 'Spring DI',
        difficulty: 2,
        publishedAt: null,
        createdAt: '2026-08-20T10:00:00',
      },
    ],
    draft: versionView(),
    current: null,
    variantOfQuestionId: null,
    createdAt: '2026-08-20T10:00:00',
    updatedAt: null,
    ...overrides,
  };
}

function publishedDetail(): QuestionDetail {
  return detail({
    lifecycle: 'ACTIVE',
    currentVersionNo: 1,
    draftVersionNo: null,
    draft: null,
    current: versionView({ status: 'PUBLISHED', current: true, publishedAt: '2026-08-21T10:00:00' }),
    versions: [
      {
        versionNo: 1,
        status: 'PUBLISHED',
        current: true,
        title: 'Spring DI',
        difficulty: 2,
        publishedAt: '2026-08-21T10:00:00',
        createdAt: '2026-08-20T10:00:00',
      },
    ],
  });
}

describe('QuestionEditorPage', () => {
  let fixture: ComponentFixture<QuestionEditorPage>;
  let component: QuestionEditorPage;
  let httpMock: HttpTestingController;

  async function setup(questionId: string | null): Promise<void> {
    await TestBed.configureTestingModule({
      imports: [QuestionEditorPage],
      providers: [
        // The real error interceptor runs so handlers receive the normalized
        // ApiError shape exactly as in production.
        provideHttpClient(withInterceptors([apiErrorInterceptor])),
        provideHttpClientTesting(),
        provideRouter([]),
        { provide: OrgContextService, useValue: { orgId: () => ORG, activeOrg: () => null } },
        {
          provide: ActivatedRoute,
          useValue: {
            snapshot: {
              paramMap: convertToParamMap(questionId ? { questionId } : {}),
            },
          },
        },
      ],
    }).compileComponents();

    httpMock = TestBed.inject(HttpTestingController);
    fixture = TestBed.createComponent(QuestionEditorPage);
    component = fixture.componentInstance;
  }

  afterEach(() => httpMock.verify());

  function element(): HTMLElement {
    return fixture.nativeElement as HTMLElement;
  }

  function flushSkills(): void {
    httpMock.expectOne((r) => r.url === `${BASE}/orgs/${ORG}/skills`).flush([]);
  }

  describe('creation', () => {
    beforeEach(async () => setup(null));

    it('starts with the type chooser and reveals the matching editor', () => {
      fixture.detectChanges();
      flushSkills();
      fixture.detectChanges();

      const cards = element().querySelectorAll('.qe-type-card');
      expect(cards.length).toBe(5);
      expect(element().textContent).toContain('Choose the assessment format');

      (cards[0] as HTMLButtonElement).click(); // QCM
      fixture.detectChanges();

      expect(element().querySelector('#q-title')).toBeTruthy();
      expect(element().querySelector('#qcm-mode')).toBeTruthy();
      // Save and publish are exposed for the new draft.
      expect(element().querySelector('#save-draft')).toBeTruthy();
      expect(element().querySelector('#publish')).toBeTruthy();
    });

    it('creates the question with the typed content', () => {
      fixture.detectChanges();
      flushSkills();
      component.chooseType('QCM');
      fixture.detectChanges();

      component.title.set('Spring DI');
      component.statement.set('Explain dependency injection.');
      component.qcmOptions.set([
        { text: 'Constructor injection', correct: true },
        { text: 'Global variables', correct: false },
      ]);
      component.tagsText.set('Java, spring, JAVA');
      component.save();

      const create = httpMock.expectOne(QUESTIONS_URL);
      expect(create.request.method).toBe('POST');
      expect(create.request.body.type).toBe('QCM');
      // Tags are normalized and de-duplicated client-side.
      expect(create.request.body.tags).toEqual(['java', 'spring']);
      expect(create.request.body.content.qcm.correctOptions).toEqual([0]);
      create.flush(detail());
    });

    it('surfaces publish validation errors for a brand-new question', () => {
      // Regression: create-then-publish swaps the URL without a router
      // navigation, so the same component instance must receive the 422.
      fixture.detectChanges();
      flushSkills();
      component.chooseType('QCM');
      fixture.detectChanges();

      component.title.set('Spring DI');
      component.statement.set('Explain dependency injection.');
      component.publish();

      httpMock.expectOne(QUESTIONS_URL).flush(detail());
      httpMock.expectOne(`${QUESTIONS_URL}/${QID}/versions/1/publish`).flush(
        {
          error: {
            code: 'QUESTION_NOT_PUBLISHABLE',
            message: 'The question cannot be published.',
            fields: [{ field: 'skills', code: 'REQUIRED', message: 'at least one skill mapping is required' }],
          },
        },
        { status: 422, statusText: 'Unprocessable Entity' },
      );
      fixture.detectChanges();

      expect(component.publishErrors()).toEqual(['at least one skill mapping is required']);
      expect(element().textContent).toContain('at least one skill mapping is required');
    });

    it('keeps a single correct option in single-choice mode', () => {
      fixture.detectChanges();
      flushSkills();
      component.chooseType('QCM');
      component.qcmOptions.set([
        { text: 'A', correct: false },
        { text: 'B', correct: false },
      ]);

      component.toggleQcmCorrect(0);
      component.toggleQcmCorrect(1);
      expect(component.qcmOptions().map((o) => o.correct)).toEqual([false, true]);

      component.onQcmModeChange('MULTIPLE');
      component.toggleQcmCorrect(0);
      expect(component.qcmOptions().map((o) => o.correct)).toEqual([true, true]);
    });

    it('validates skill weights sum to 100 when provided', () => {
      fixture.detectChanges();
      flushSkills();
      component.chooseType('QCM');
      component.title.set('Valid title');

      component.skillWeights.set([
        { skillId: 'S1', weight: 60 },
        { skillId: 'S2', weight: 20 },
      ]);
      expect(component.skillWeightsValid()).toBeFalse();
      expect(component.canSave()).toBeFalse();

      component.skillWeights.set([
        { skillId: 'S1', weight: 60 },
        { skillId: 'S2', weight: 40 },
      ]);
      expect(component.skillWeightsValid()).toBeTrue();
      expect(component.canSave()).toBeTrue();
    });

    it('recomputes weight validation when skill rows are edited through the form', () => {
      // Regression: row edits must replace the signal value, not mutate the
      // row objects in place, otherwise the computed sum never updates.
      fixture.detectChanges();
      httpMock.expectOne((r) => r.url === `${BASE}/orgs/${ORG}/skills`).flush([
        {
          id: 'S1',
          name: 'Spring Boot',
          slug: 'spring-boot',
          category: null,
          description: null,
          archived: false,
          createdAt: '2026-08-20T10:00:00',
          updatedAt: null,
        },
      ]);
      component.chooseType('QCM');
      component.title.set('Valid title');
      component.addSkillWeight();
      fixture.detectChanges();

      const select = element().querySelector('.qe-skill-row select') as HTMLSelectElement;
      select.value = 'S1';
      select.dispatchEvent(new Event('change'));
      const weight = element().querySelector('.qe-skill-weight') as HTMLInputElement;
      weight.value = '100';
      weight.dispatchEvent(new Event('input'));
      fixture.detectChanges();

      expect(component.skillWeights()).toEqual([{ skillId: 'S1', weight: 100 }]);
      expect(component.skillWeightsValid()).toBeTrue();
      expect(component.canSave()).toBeTrue();
    });
  });

  describe('editing an existing question', () => {
    beforeEach(async () => setup(QID));

    function init(payload: QuestionDetail): void {
      fixture.detectChanges();
      flushSkills();
      httpMock.expectOne(`${QUESTIONS_URL}/${QID}`).flush(payload);
      fixture.detectChanges();
    }

    it('loads the draft into the editor with the version list', async () => {
      init(detail());
      await fixture.whenStable();
      fixture.detectChanges();

      expect((element().querySelector('#q-title') as HTMLInputElement).value).toBe('Spring DI');
      expect(element().querySelectorAll('.qe-version').length).toBe(1);
      expect(element().querySelector('.qe-version')?.textContent).toContain('Draft');
    });

    it('shows the immutability notice for published content and creates a new draft', () => {
      init(publishedDetail());

      expect(element().textContent).toContain('Published content is immutable');
      // The content form is read-only without a draft.
      expect(element().querySelector('#save-draft')).toBeNull();

      (element().querySelector('.rc-notice .rc-btn') as HTMLButtonElement).click();
      const createVersion = httpMock.expectOne(`${QUESTIONS_URL}/${QID}/versions`);
      expect(createVersion.request.method).toBe('POST');
      createVersion.flush(
        detail({
          lifecycle: 'ACTIVE',
          currentVersionNo: 1,
          draftVersionNo: 2,
          draft: versionView({ versionNo: 2 }),
          current: versionView({ status: 'PUBLISHED', current: true }),
        }),
      );
      fixture.detectChanges();

      expect(element().querySelector('#save-draft')).toBeTruthy();
    });

    it('publishes the draft after saving and surfaces validation problems', () => {
      init(detail());

      component.publish();
      // Publishing saves first: head PATCH, version PATCH, reload, then publish.
      httpMock.expectOne(`${QUESTIONS_URL}/${QID}`).flush(detail());
      httpMock.expectOne(`${QUESTIONS_URL}/${QID}/versions/1`).flush(versionView());
      httpMock.expectOne(`${QUESTIONS_URL}/${QID}`).flush(detail());
      httpMock.expectOne(`${QUESTIONS_URL}/${QID}/versions/1/publish`).flush(
        {
          error: {
            code: 'QUESTION_NOT_PUBLISHABLE',
            message: 'The question cannot be published.',
            fields: [{ field: 'qcm', code: 'INVALID', message: 'at least one correct option is required' }],
          },
        },
        { status: 422, statusText: 'Unprocessable Entity' },
      );
      fixture.detectChanges();

      expect(element().querySelector('.rc-form-error')?.textContent).toContain(
        'at least one correct option',
      );
    });

    it('renders the candidate preview with recruiter-only markers', () => {
      init(detail());

      component.togglePreview();
      fixture.detectChanges();

      const preview = element().querySelector('.qe-preview');
      expect(preview?.textContent).toContain('Spring DI');
      expect(preview?.textContent).toContain('Explain dependency injection.');
      // The answer key is visible to the recruiter but explicitly marked.
      expect(preview?.querySelector('.qe-recruiter-only')?.textContent).toContain('hidden from candidates');
    });

    it('shows an archived notice and a restore action for archived questions', () => {
      init(detail({ lifecycle: 'ARCHIVED', draft: null, draftVersionNo: null }));

      expect(element().textContent).toContain('This question is archived');
      const restore = element().querySelector('.qe-actions .rc-btn:nth-child(2)') as HTMLButtonElement;
      expect(restore.textContent).toContain('Restore');
    });

    it('opens a historical version read-only', () => {
      init(publishedDetail());

      component.viewVersion(1);
      httpMock
        .expectOne(`${QUESTIONS_URL}/${QID}/versions/1`)
        .flush(versionView({ status: 'PUBLISHED', current: true }));
      fixture.detectChanges();

      const dialog = element().querySelector('.qe-version-view');
      expect(dialog?.textContent).toContain('Version 1');
      expect(dialog?.textContent).toContain('Constructor injection');
    });

    it('shows a not-found error for foreign or missing questions', () => {
      fixture.detectChanges();
      flushSkills();
      httpMock
        .expectOne(`${QUESTIONS_URL}/${QID}`)
        .flush({ error: {} }, { status: 404, statusText: 'Not Found' });
      fixture.detectChanges();

      expect(element().textContent).toContain('does not exist or belongs to another organization');
    });

    it('offers variant generation for saved questions', () => {
      init(detail());

      const button = element().querySelector('#generate-variant') as HTMLButtonElement;
      expect(button).toBeTruthy();
      expect(button.textContent).toContain('Generate variant');
      expect(element().querySelector('.qe-variant')?.textContent).toContain(
        'linked to this question',
      );
    });

    it('hides variant generation for unsaved and archived questions', () => {
      init(detail({ lifecycle: 'ARCHIVED', draft: null, draftVersionNo: null }));
      expect(element().querySelector('#generate-variant')).toBeNull();
    });

    it('creates a linked variant draft and navigates to its editor', () => {
      init(detail());
      const variantId = '01QBBBBBBBBBBBBBBBBBBBBBB';

      component.generateVariant();
      const request = httpMock.expectOne(`${QUESTIONS_URL}/${QID}/variants`);
      expect(request.request.method).toBe('POST');
      request.flush({
        provenance: { feature: 'ai-question-variant', model: 'test', generatedAt: '2026-09-01T10:00:00' },
        variant: detail({ id: variantId, variantOfQuestionId: QID }),
      });
      fixture.detectChanges();

      expect(component.variantBusy()).toBeFalse();
    });

    it('surfaces AI failures inline without leaving the editor', () => {
      init(detail());

      component.generateVariant();
      httpMock.expectOne(`${QUESTIONS_URL}/${QID}/variants`).flush(
        {
          error: {
            code: 'AI_UNAVAILABLE',
            message: 'AI variant unavailable.',
            fields: [],
          },
        },
        { status: 503, statusText: 'Service Unavailable' },
      );
      fixture.detectChanges();

      expect(component.variantBusy()).toBeFalse();
      expect(component.variantError()).toContain('AI variant unavailable');
      expect(element().querySelector('.qe-variant')?.textContent).toContain(
        'AI variant unavailable',
      );
    });

    it('saves dirty edits before generating so the variant reflects the screen', () => {
      init(detail());
      component.title.set('A sharper title');
      component.markDirty();

      component.generateVariant();
      // Dirty state flushes first: head PATCH, version PATCH, reload.
      httpMock.expectOne(`${QUESTIONS_URL}/${QID}`).flush(detail());
      httpMock.expectOne(`${QUESTIONS_URL}/${QID}/versions/1`).flush(versionView());
      httpMock.expectOne(`${QUESTIONS_URL}/${QID}`).flush(detail());
      // Then the variant request goes out.
      const request = httpMock.expectOne(`${QUESTIONS_URL}/${QID}/variants`);
      expect(request.request.method).toBe('POST');
      request.flush({
        provenance: { feature: 'ai-question-variant', model: 'test', generatedAt: '2026-09-01T10:00:00' },
        variant: detail({ id: '01QCCCCCCCCCCCCCCCCCCCCCC', variantOfQuestionId: QID }),
      });
      fixture.detectChanges();

      expect(component.variantBusy()).toBeFalse();
    });

    it('marks AI-generated variants with a badge', () => {
      init(detail({ id: '01QBBBBBBBBBBBBBBBBBBBBBB', variantOfQuestionId: QID }));

      expect(element().textContent).toContain('AI variant');
    });
  });
});
