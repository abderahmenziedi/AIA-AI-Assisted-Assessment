import { ChangeDetectionStrategy, Component, OnInit, computed, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { DatePipe, LowerCasePipe } from '@angular/common';
import { ApiError } from '../../../core/http/api-error.model';
import { NotificationService } from '../../../core/services/notification.service';
import { OrgContextService } from '../../../core/tenancy/org-context.service';
import { PipelinesApiService } from '../data/pipelines.api';
import { QuestionsApiService } from '../data/questions.api';
import {
  Pipeline,
  PipelineStepType,
  PipelineTemplate,
  QUESTION_STEP_TYPES,
  STEP_TYPE_LABELS,
  StepInput,
  StepView,
  VersionDetail,
} from '../data/job.models';
import {
  DIFFICULTY_LABELS,
  QUESTION_TYPE_LABELS,
  QuestionSelectionMode,
  QuestionSummary,
  QuestionType,
} from '../data/question.models';
import { JobWorkspaceStore } from './job-workspace.store';

/** One question chosen for a step — version stays pinned once bound. */
interface SelectedQuestion {
  questionId: string;
  /** Null until the backend pins the current published version on save. */
  versionNo: number | null;
  title: string;
  type: QuestionType;
  difficulty: number;
  archived: boolean;
}

/** Editable question selection of one assessment step. */
interface EditableSelection {
  mode: QuestionSelectionMode;
  poolSize: number | null;
  questions: SelectedQuestion[];
}

/** Local editable representation of one pipeline stage. */
interface EditableStep {
  key: number;
  type: PipelineStepType;
  title: string;
  durationMin: number | null;
  selection: EditableSelection | null;
}

/**
 * Pipeline builder: professional workflow editor over the head/version
 * model. Draft versions are editable; the active version is immutable —
 * editing it transparently continues in a draft. Historical versions stay
 * readable through the version list.
 */
@Component({
  selector: 'aia-job-pipeline-tab',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [FormsModule, DatePipe, LowerCasePipe],
  templateUrl: './pipeline-tab.html',
  styleUrl: './pipeline-tab.scss',
})
export class JobPipelineTab implements OnInit {
  private readonly pipelinesApi = inject(PipelinesApiService);
  private readonly questionsApi = inject(QuestionsApiService);
  private readonly orgContext = inject(OrgContextService);
  private readonly notifications = inject(NotificationService);
  readonly store = inject(JobWorkspaceStore);

  readonly stepTypeLabels = STEP_TYPE_LABELS;
  readonly stepTypes = Object.keys(STEP_TYPE_LABELS) as PipelineStepType[];
  readonly questionTypeLabels = QUESTION_TYPE_LABELS;
  readonly difficultyLabels = DIFFICULTY_LABELS;

  readonly loading = signal(true);
  readonly error = signal<string | null>(null);
  readonly pipeline = signal<Pipeline | null>(null);
  readonly busy = signal(false);

  // --- Creation state (no pipeline yet) ---
  readonly newPipelineName = signal('');
  readonly templates = signal<PipelineTemplate[]>([]);
  readonly selectedTemplateId = signal('');

  // --- Editor state ---
  readonly steps = signal<EditableStep[]>([]);
  readonly dirty = signal(false);
  readonly activationErrors = signal<string[]>([]);

  // --- Historical viewing ---
  readonly viewedVersion = signal<VersionDetail | null>(null);

  // --- Save-as-template ---
  readonly templateFormOpen = signal(false);
  readonly templateName = signal('');
  readonly templateDescription = signal('');

  // --- Question selection (assessment steps) ---
  /** Step key whose question panel is expanded, or null. */
  readonly questionPanelKey = signal<number | null>(null);
  readonly pickerOpen = signal(false);
  readonly pickerLoading = signal(false);
  readonly pickerSearch = signal('');
  readonly pickerQuestions = signal<QuestionSummary[]>([]);

  private nextKey = 1;

  readonly jobArchived = computed(() => this.store.job()?.archived ?? false);

  /** The draft being edited, or null when only published versions exist. */
  readonly draft = computed(() => this.pipeline()?.draft ?? null);
  readonly active = computed(() => this.pipeline()?.active ?? null);

  readonly canEdit = computed(() => !this.jobArchived());

  ngOnInit(): void {
    this.load();
  }

  load(): void {
    const orgId = this.store.orgId();
    const jobId = this.store.job()?.id;
    if (!orgId || !jobId) {
      this.error.set('The job context is unavailable.');
      this.loading.set(false);
      return;
    }
    this.loading.set(true);
    this.error.set(null);
    this.pipelinesApi.listForJob(orgId, jobId).subscribe({
      next: (pipelines) => {
        this.applyPipeline(pipelines[0] ?? null);
        this.loading.set(false);
        if (!pipelines[0]) {
          this.loadTemplates();
        }
      },
      error: () => {
        this.error.set('The pipeline could not be loaded.');
        this.loading.set(false);
      },
    });
  }

  private loadTemplates(): void {
    const orgId = this.store.orgId();
    if (!orgId) {
      return;
    }
    this.pipelinesApi.listTemplates(orgId).subscribe({
      next: (templates) => this.templates.set(templates),
      error: () => this.templates.set([]),
    });
  }

  /** Syncs local editor state from a fresh pipeline response. */
  private applyPipeline(pipeline: Pipeline | null): void {
    this.pipeline.set(pipeline);
    this.viewedVersion.set(null);
    this.activationErrors.set([]);
    this.dirty.set(false);
    this.questionPanelKey.set(null);
    this.pickerOpen.set(false);
    const source = pipeline?.draft ?? pipeline?.active;
    this.steps.set(source ? source.steps.map((step) => this.toEditable(step)) : []);
  }

  private toEditable(step: StepView): EditableStep {
    return {
      key: this.nextKey++,
      type: step.type,
      title: step.title,
      durationMin: step.durationSec === null ? null : Math.round(step.durationSec / 60),
      selection: step.questionSelection
        ? {
            mode: step.questionSelection.mode,
            poolSize: step.questionSelection.poolSize,
            questions: step.questionSelection.questions.map((question) => ({
              questionId: question.questionId,
              versionNo: question.versionNo,
              title: question.title,
              type: question.type,
              difficulty: question.difficulty,
              archived: question.archived,
            })),
          }
        : null,
    };
  }

  /** True when this step type carries a question selection. */
  isQuestionStep(step: EditableStep): boolean {
    return QUESTION_STEP_TYPES.includes(step.type);
  }

  // ---- Creation -------------------------------------------------------------

  createPipeline(): void {
    const orgId = this.store.orgId();
    const jobId = this.store.job()?.id;
    const name = this.newPipelineName().trim();
    if (!orgId || !jobId || name.length < 3 || this.busy()) {
      return;
    }
    this.busy.set(true);
    this.pipelinesApi
      .create(orgId, jobId, name, this.selectedTemplateId() || undefined)
      .subscribe({
        next: (pipeline) => {
          this.applyPipeline(pipeline);
          this.busy.set(false);
          this.notifications.notify('success', 'Pipeline created as draft.');
        },
        error: () => {
          this.busy.set(false);
          this.notifications.notify('error', 'The pipeline could not be created.');
        },
      });
  }

  // ---- Step editing -----------------------------------------------------------

  addStep(): void {
    this.steps.update((steps) => [
      ...steps,
      { key: this.nextKey++, type: 'SCREENING', title: '', durationMin: 30, selection: null },
    ]);
    this.markDirty();
  }

  /** Non-assessment step types silently drop any previous question selection. */
  onStepTypeChange(step: EditableStep, type: PipelineStepType): void {
    step.type = type;
    if (!QUESTION_STEP_TYPES.includes(type)) {
      step.selection = null;
      if (this.questionPanelKey() === step.key) {
        this.questionPanelKey.set(null);
      }
    }
    this.markDirty();
  }

  removeStep(index: number): void {
    this.steps.update((steps) => steps.filter((unused, i) => i !== index));
    this.markDirty();
  }

  moveStep(index: number, delta: -1 | 1): void {
    const target = index + delta;
    this.steps.update((steps) => {
      if (target < 0 || target >= steps.length) {
        return steps;
      }
      const next = [...steps];
      [next[index], next[target]] = [next[target], next[index]];
      return next;
    });
    this.markDirty();
  }

  markDirty(): void {
    this.dirty.set(true);
    this.activationErrors.set([]);
  }

  stepsValid(): boolean {
    return this.steps().every(
      (step) =>
        step.title.trim().length > 0 &&
        (step.durationMin === null || (step.durationMin >= 1 && step.durationMin <= 480)) &&
        this.selectionValid(step),
    );
  }

  // ---- Draft persistence ---------------------------------------------------------

  saveDraft(onSaved?: (pipeline: Pipeline) => void): void {
    const context = this.requireContext();
    if (!context || !this.stepsValid() || this.busy()) {
      return;
    }
    this.busy.set(true);
    this.pipelinesApi
      .saveDraft(context.orgId, context.jobId, context.pipelineId, this.toStepInputs())
      .subscribe({
        next: (pipeline) => {
          this.applyPipeline(pipeline);
          this.busy.set(false);
          this.notifications.notify('success', 'Draft saved.');
          onSaved?.(pipeline);
        },
        error: (error: ApiError) => {
          this.busy.set(false);
          this.notifications.notify(
            'error',
            error.status === 409
              ? 'The pipeline changed elsewhere. Reload and try again.'
              : 'The draft could not be saved.',
          );
        },
      });
  }

  discardDraft(): void {
    const context = this.requireContext();
    if (!context || this.busy()) {
      return;
    }
    this.busy.set(true);
    this.pipelinesApi.discardDraft(context.orgId, context.jobId, context.pipelineId).subscribe({
      next: (pipeline) => {
        this.applyPipeline(pipeline);
        this.busy.set(false);
        this.notifications.notify('info', 'Draft discarded.');
      },
      error: () => {
        this.busy.set(false);
        this.notifications.notify('error', 'The draft could not be discarded.');
      },
    });
  }

  // ---- Activation -------------------------------------------------------------------

  activate(): void {
    const pipeline = this.pipeline();
    if (!pipeline || this.busy()) {
      return;
    }
    // Unsaved edits are saved first so what activates is what is on screen.
    if (this.dirty() || pipeline.draftVersionNo === null) {
      this.saveDraft((saved) => {
        if (saved.draftVersionNo !== null) {
          this.activateVersion(saved.draftVersionNo);
        }
      });
      return;
    }
    this.activateVersion(pipeline.draftVersionNo);
  }

  private activateVersion(versionNo: number): void {
    const context = this.requireContext();
    if (!context) {
      return;
    }
    this.busy.set(true);
    this.pipelinesApi
      .activate(context.orgId, context.jobId, context.pipelineId, versionNo)
      .subscribe({
        next: (pipeline) => {
          this.applyPipeline(pipeline);
          this.busy.set(false);
          this.notifications.notify('success', `Version ${versionNo} is now active.`);
          this.store.load(context.jobId);
        },
        error: (error: ApiError) => {
          this.busy.set(false);
          if (error.status === 422 && error.fields.length > 0) {
            this.activationErrors.set(error.fields.map((field) => field.message));
          } else {
            this.notifications.notify('error', error.message);
          }
        },
      });
  }

  // ---- Historical versions ---------------------------------------------------------

  viewVersion(versionNo: number): void {
    const context = this.requireContext();
    if (!context) {
      return;
    }
    this.pipelinesApi
      .getVersion(context.orgId, context.jobId, context.pipelineId, versionNo)
      .subscribe({
        next: (version) => this.viewedVersion.set(version),
        error: () => this.notifications.notify('error', 'The version could not be loaded.'),
      });
  }

  closeVersionView(): void {
    this.viewedVersion.set(null);
  }

  // ---- Templates ----------------------------------------------------------------------

  saveAsTemplate(): void {
    const context = this.requireContext();
    const name = this.templateName().trim();
    if (!context || name.length < 3 || this.busy()) {
      return;
    }
    this.busy.set(true);
    const description = this.templateDescription().trim();
    this.pipelinesApi
      .saveAsTemplate(context.orgId, context.pipelineId, name, description || undefined)
      .subscribe({
        next: () => {
          this.busy.set(false);
          this.templateFormOpen.set(false);
          this.templateName.set('');
          this.templateDescription.set('');
          this.notifications.notify('success', 'Template saved.');
        },
        error: () => {
          this.busy.set(false);
          this.notifications.notify('error', 'The template could not be saved.');
        },
      });
  }

  // ---- Question selection --------------------------------------------------------------

  toggleQuestionPanel(step: EditableStep): void {
    const wasOpen = this.questionPanelKey() === step.key;
    this.questionPanelKey.set(wasOpen ? null : step.key);
    this.pickerOpen.set(false);
    if (!wasOpen && !step.selection) {
      step.selection = { mode: 'FIXED', poolSize: null, questions: [] };
    }
  }

  openPicker(step: EditableStep): void {
    this.pickerOpen.set(true);
    this.pickerSearch.set('');
    this.loadPickerQuestions(step);
  }

  closePicker(): void {
    this.pickerOpen.set(false);
  }

  onPickerSearch(step: EditableStep, value: string): void {
    this.pickerSearch.set(value);
    this.loadPickerQuestions(step);
  }

  /** Published questions of the step's assessment type only. */
  loadPickerQuestions(step: EditableStep): void {
    const orgId = this.orgContext.orgId();
    if (!orgId || !this.isQuestionStep(step)) {
      return;
    }
    this.pickerLoading.set(true);
    this.questionsApi
      .list(orgId, {
        size: 20,
        status: 'ACTIVE',
        type: step.type as QuestionType,
        q: this.pickerSearch() || undefined,
      })
      .subscribe({
        next: (page) => {
          this.pickerQuestions.set(page.items);
          this.pickerLoading.set(false);
        },
        error: () => {
          this.pickerQuestions.set([]);
          this.pickerLoading.set(false);
          this.notifications.notify('error', 'The question bank could not be loaded.');
        },
      });
  }

  isSelected(step: EditableStep, questionId: string): boolean {
    return step.selection?.questions.some((entry) => entry.questionId === questionId) ?? false;
  }

  addQuestion(step: EditableStep, question: QuestionSummary): void {
    if (!step.selection || this.isSelected(step, question.id)) {
      return;
    }
    // versionNo stays null: the backend pins the current published version
    // when the draft is saved, keeping the reference reproducible.
    step.selection.questions = [
      ...step.selection.questions,
      {
        questionId: question.id,
        versionNo: null,
        title: question.title ?? 'Untitled',
        type: question.type,
        difficulty: question.difficulty ?? 2,
        archived: false,
      },
    ];
    this.markDirty();
  }

  removeQuestion(step: EditableStep, index: number): void {
    if (!step.selection) {
      return;
    }
    step.selection.questions = step.selection.questions.filter((unused, i) => i !== index);
    this.markDirty();
  }

  moveQuestion(step: EditableStep, index: number, delta: -1 | 1): void {
    const selection = step.selection;
    if (!selection) {
      return;
    }
    const target = index + delta;
    if (target < 0 || target >= selection.questions.length) {
      return;
    }
    const next = [...selection.questions];
    [next[index], next[target]] = [next[target], next[index]];
    selection.questions = next;
    this.markDirty();
  }

  setSelectionMode(step: EditableStep, mode: QuestionSelectionMode): void {
    if (!step.selection) {
      return;
    }
    step.selection.mode = mode;
    if (mode === 'FIXED') {
      step.selection.poolSize = null;
    } else if (step.selection.poolSize === null) {
      step.selection.poolSize = Math.min(step.selection.questions.length || 1, 5);
    }
    this.markDirty();
  }

  setPoolSize(step: EditableStep, value: number | null): void {
    if (!step.selection) {
      return;
    }
    step.selection.poolSize = value;
    this.markDirty();
  }

  selectionSummary(step: EditableStep): string {
    const selection = step.selection;
    if (!selection || selection.questions.length === 0) {
      return 'No questions selected';
    }
    if (selection.mode === 'POOL') {
      return `Pool: ${selection.poolSize ?? '?'} of ${selection.questions.length} questions`;
    }
    return `${selection.questions.length} fixed question${selection.questions.length > 1 ? 's' : ''}`;
  }

  selectionValid(step: EditableStep): boolean {
    const selection = step.selection;
    if (!selection || !this.isQuestionStep(step) || selection.questions.length === 0) {
      return true;
    }
    if (selection.mode === 'POOL') {
      return (
        selection.poolSize !== null &&
        selection.poolSize >= 1 &&
        selection.poolSize <= selection.questions.length
      );
    }
    return true;
  }

  // ---- Helpers ----------------------------------------------------------------------------

  private toStepInputs(): StepInput[] {
    return this.steps().map((step) => ({
      type: step.type,
      title: step.title.trim(),
      durationSec: step.durationMin === null ? null : step.durationMin * 60,
      questionSelection:
        this.isQuestionStep(step) && step.selection && step.selection.questions.length > 0
          ? {
              mode: step.selection.mode,
              poolSize: step.selection.mode === 'POOL' ? step.selection.poolSize : null,
              questions: step.selection.questions.map((entry) => ({
                questionId: entry.questionId,
                versionNo: entry.versionNo,
              })),
            }
          : null,
    }));
  }

  private requireContext(): { orgId: string; jobId: string; pipelineId: string } | null {
    const orgId = this.store.orgId();
    const jobId = this.store.job()?.id;
    const pipelineId = this.pipeline()?.id;
    return orgId && jobId && pipelineId ? { orgId, jobId, pipelineId } : null;
  }
}
