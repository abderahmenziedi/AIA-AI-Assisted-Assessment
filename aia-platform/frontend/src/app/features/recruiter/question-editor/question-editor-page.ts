import { ChangeDetectionStrategy, Component, OnInit, computed, inject, signal } from '@angular/core';
import { DatePipe, DecimalPipe, Location } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { ApiError } from '../../../core/http/api-error.model';
import { NotificationService } from '../../../core/services/notification.service';
import { OrgContextService } from '../../../core/tenancy/org-context.service';
import {
  ANTI_CHEAT_LABELS,
  AntiCheatLevel,
  CODE_LANGUAGES,
  CODE_LANGUAGE_LABELS,
  ChoiceMode,
  CodeLanguage,
  DIFFICULTY_LABELS,
  QUESTION_TYPE_LABELS,
  QuestionDetail,
  QuestionType,
  SUBMISSION_TYPE_LABELS,
  Skill,
  SubmissionType,
  VersionContentInput,
  VersionView,
} from '../data/question.models';
import { QuestionsApiService } from '../data/questions.api';
import { AiApiService } from '../data/ai.api';
import { SkillsApiService } from '../data/skills.api';

interface QcmOptionDraft {
  text: string;
  correct: boolean;
}

interface CodeTaskDraft {
  language: CodeLanguage;
  starterCode: string;
  testBundleRef: string;
  timeLimitSec: number | null;
  memoryLimitMb: number | null;
  hiddenTests: boolean;
}

interface SkillWeightDraft {
  skillId: string;
  weight: number | null;
}

/**
 * Question editor: type-first creation, draft editing, publishing,
 * version history and a candidate-style preview. Published content is
 * immutable — editing it explicitly creates a new draft version.
 */
@Component({
  selector: 'aia-question-editor-page',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [DatePipe, DecimalPipe, FormsModule, RouterLink],
  templateUrl: './question-editor-page.html',
  styleUrl: './question-editor-page.scss',
})
export class QuestionEditorPage implements OnInit {
  private readonly questionsApi = inject(QuestionsApiService);
  private readonly aiApi = inject(AiApiService);
  private readonly skillsApi = inject(SkillsApiService);
  private readonly orgContext = inject(OrgContextService);
  private readonly route = inject(ActivatedRoute);
  private readonly router = inject(Router);
  private readonly location = inject(Location);
  private readonly notifications = inject(NotificationService);

  readonly typeLabels = QUESTION_TYPE_LABELS;
  readonly difficultyLabels = DIFFICULTY_LABELS;
  readonly antiCheatLabels = ANTI_CHEAT_LABELS;
  readonly languageLabels = CODE_LANGUAGE_LABELS;
  readonly submissionLabels = SUBMISSION_TYPE_LABELS;
  readonly types = Object.keys(QUESTION_TYPE_LABELS) as QuestionType[];
  readonly languages = CODE_LANGUAGES;
  readonly submissionTypes = Object.keys(SUBMISSION_TYPE_LABELS) as SubmissionType[];

  readonly loading = signal(true);
  readonly error = signal<string | null>(null);
  readonly busy = signal(false);

  /** Null while creating a brand-new question. */
  readonly detail = signal<QuestionDetail | null>(null);
  readonly skills = signal<Skill[]>([]);

  // --- Creation flow ---
  readonly isNew = signal(false);
  readonly selectedType = signal<QuestionType | null>(null);

  // --- Head fields ---
  readonly antiCheatLevel = signal<AntiCheatLevel>('MEDIUM');
  readonly tagsText = signal('');

  // --- Version content fields ---
  readonly title = signal('');
  readonly statement = signal('');
  readonly difficulty = signal(2);
  readonly durationMin = signal<number | null>(null);
  readonly points = signal<number | null>(null);
  readonly skillWeights = signal<SkillWeightDraft[]>([]);

  readonly qcmMode = signal<ChoiceMode>('SINGLE');
  readonly qcmOptions = signal<QcmOptionDraft[]>([
    { text: '', correct: false },
    { text: '', correct: false },
  ]);
  readonly qcmExplanation = signal('');

  readonly qrocExpected = signal('');
  readonly qrocAccepted = signal('');
  readonly qrocCaseSensitive = signal(false);

  readonly codeTasks = signal<CodeTaskDraft[]>([]);

  readonly sdRequirements = signal('');
  readonly sdConstraints = signal('');
  readonly sdDeliverable = signal('');
  readonly sdSubmissionTypes = signal<SubmissionType[]>(['DIAGRAM']);

  // --- Version UX ---
  readonly editedVersionNo = signal<number | null>(null);
  readonly viewedVersion = signal<VersionView | null>(null);
  readonly previewOpen = signal(false);
  readonly dirty = signal(false);
  readonly publishErrors = signal<string[]>([]);

  // --- AI variant generation (B5) ---
  readonly variantBusy = signal(false);
  readonly variantError = signal<string | null>(null);

  readonly questionType = computed<QuestionType | null>(
    () => this.detail()?.type ?? this.selectedType(),
  );

  readonly lifecycle = computed(() => this.detail()?.lifecycle ?? 'DRAFT');
  readonly archived = computed(() => this.lifecycle() === 'ARCHIVED');

  /** True when the editor shows a mutable draft version. */
  readonly editingDraft = computed(() => {
    const detail = this.detail();
    return this.isNew() || (detail !== null && detail.draftVersionNo !== null && !this.archived());
  });

  /** Published question without a draft: content is read-only until a draft is created. */
  readonly readOnlyPublished = computed(() => {
    const detail = this.detail();
    return detail !== null && detail.draftVersionNo === null && detail.currentVersionNo !== null;
  });

  readonly skillWeightSum = computed(() =>
    this.skillWeights().reduce((sum, entry) => sum + (entry.weight ?? 0), 0),
  );

  /** Every row needs a skill and an integer percent; percents sum to 100. */
  readonly skillWeightsValid = computed(() => {
    const entries = this.skillWeights();
    if (entries.length === 0) {
      return true;
    }
    if (entries.some((entry) => !entry.skillId || entry.weight === null || entry.weight < 1)) {
      return false;
    }
    return this.skillWeightSum() === 100;
  });

  ngOnInit(): void {
    const questionId = this.route.snapshot.paramMap.get('questionId');
    this.isNew.set(questionId === null);
    this.loadSkills();
    if (questionId) {
      this.load(questionId);
    } else {
      this.loading.set(false);
    }
  }

  private loadSkills(): void {
    const orgId = this.orgContext.orgId();
    if (!orgId) {
      return;
    }
    this.skillsApi.list(orgId).subscribe({
      next: (skills) => this.skills.set(skills),
      error: () => this.skills.set([]),
    });
  }

  private load(questionId: string): void {
    const orgId = this.orgContext.orgId();
    if (!orgId) {
      this.error.set('No active organization.');
      this.loading.set(false);
      return;
    }
    this.loading.set(true);
    this.questionsApi.get(orgId, questionId).subscribe({
      next: (detail) => {
        this.applyDetail(detail);
        this.loading.set(false);
      },
      error: (error: ApiError) => {
        this.error.set(
          error.status === 404
            ? 'This question does not exist or belongs to another organization.'
            : 'The question could not be loaded.',
        );
        this.loading.set(false);
      },
    });
  }

  private applyDetail(detail: QuestionDetail): void {
    this.detail.set(detail);
    this.antiCheatLevel.set(detail.antiCheatLevel);
    this.tagsText.set(detail.tags.join(', '));
    this.dirty.set(false);
    this.publishErrors.set([]);
    this.variantError.set(null);
    const editable = detail.draft ?? detail.current;
    if (editable) {
      this.editedVersionNo.set(editable.versionNo);
      this.applyVersion(editable);
    }
  }

  private applyVersion(version: VersionView): void {
    this.title.set(version.title);
    this.statement.set(version.statement ?? '');
    this.difficulty.set(version.difficulty);
    this.durationMin.set(
      version.durationHintSec === null ? null : Math.round(version.durationHintSec / 60),
    );
    this.points.set(version.points);
    this.skillWeights.set(
      version.skills.map((entry) => ({
        skillId: entry.skillId,
        weight: Math.round(entry.weight * 100),
      })),
    );
    if (version.qcm) {
      this.qcmMode.set(version.qcm.mode);
      this.qcmOptions.set(
        version.qcm.options.map((option) => ({
          text: option.text,
          correct: version.qcm!.correctOptionIds.includes(option.id),
        })),
      );
      this.qcmExplanation.set(version.qcm.explanation ?? '');
    }
    if (version.qroc) {
      this.qrocExpected.set(version.qroc.expectedAnswer ?? '');
      this.qrocAccepted.set(version.qroc.acceptedAnswers.join('\n'));
      this.qrocCaseSensitive.set(version.qroc.caseSensitive);
    }
    this.codeTasks.set(
      version.codeTasks.map((task) => ({
        language: task.language,
        starterCode: task.starterCode ?? '',
        testBundleRef: task.testBundleRef ?? '',
        timeLimitSec: task.timeLimitSec,
        memoryLimitMb: task.memoryLimitMb,
        hiddenTests: task.hiddenTests,
      })),
    );
    if (version.systemDesign) {
      this.sdRequirements.set(version.systemDesign.requirements.join('\n'));
      this.sdConstraints.set(version.systemDesign.constraints.join('\n'));
      this.sdDeliverable.set(version.systemDesign.deliverable ?? '');
      this.sdSubmissionTypes.set([...version.systemDesign.submissionTypes]);
    }
  }

  // ---- Creation ---------------------------------------------------------------

  chooseType(type: QuestionType): void {
    this.selectedType.set(type);
    if ((type === 'CODE' || type === 'DEBUG') && this.codeTasks().length === 0) {
      this.addCodeTask();
    }
  }

  // ---- Editing helpers ---------------------------------------------------------

  markDirty(): void {
    this.dirty.set(true);
    this.publishErrors.set([]);
  }

  addQcmOption(): void {
    this.qcmOptions.update((options) => [...options, { text: '', correct: false }]);
    this.markDirty();
  }

  setQcmOptionText(index: number, text: string): void {
    this.qcmOptions.update((options) =>
      options.map((option, i) => (i === index ? { ...option, text } : option)),
    );
    this.markDirty();
  }

  removeQcmOption(index: number): void {
    this.qcmOptions.update((options) => options.filter((unused, i) => i !== index));
    this.markDirty();
  }

  toggleQcmCorrect(index: number): void {
    this.qcmOptions.update((options) =>
      options.map((option, i) => {
        if (this.qcmMode() === 'SINGLE') {
          return { ...option, correct: i === index };
        }
        return i === index ? { ...option, correct: !option.correct } : option;
      }),
    );
    this.markDirty();
  }

  onQcmModeChange(mode: ChoiceMode): void {
    this.qcmMode.set(mode);
    if (mode === 'SINGLE') {
      let seen = false;
      this.qcmOptions.update((options) =>
        options.map((option) => {
          if (option.correct && !seen) {
            seen = true;
            return option;
          }
          return { ...option, correct: false };
        }),
      );
    }
    this.markDirty();
  }

  addCodeTask(): void {
    const used = new Set(this.codeTasks().map((task) => task.language));
    const language = this.languages.find((candidate) => !used.has(candidate)) ?? 'JAVA';
    this.codeTasks.update((tasks) => [
      ...tasks,
      {
        language,
        starterCode: '',
        testBundleRef: '',
        timeLimitSec: null,
        memoryLimitMb: null,
        hiddenTests: true,
      },
    ]);
    this.markDirty();
  }

  updateCodeTask(index: number, patch: Partial<CodeTaskDraft>): void {
    this.codeTasks.update((tasks) =>
      tasks.map((task, i) => (i === index ? { ...task, ...patch } : task)),
    );
    this.markDirty();
  }

  removeCodeTask(index: number): void {
    this.codeTasks.update((tasks) => tasks.filter((unused, i) => i !== index));
    this.markDirty();
  }

  addSkillWeight(): void {
    this.skillWeights.update((entries) => [...entries, { skillId: '', weight: null }]);
    this.markDirty();
  }

  setSkillWeightSkill(index: number, skillId: string): void {
    this.skillWeights.update((entries) =>
      entries.map((entry, i) => (i === index ? { ...entry, skillId } : entry)),
    );
    this.markDirty();
  }

  setSkillWeightPercent(index: number, raw: number | string | null): void {
    const weight = raw === '' || raw === null ? null : +raw;
    this.skillWeights.update((entries) =>
      entries.map((entry, i) => (i === index ? { ...entry, weight } : entry)),
    );
    this.markDirty();
  }

  removeSkillWeight(index: number): void {
    this.skillWeights.update((entries) => entries.filter((unused, i) => i !== index));
    this.markDirty();
  }

  toggleSubmissionType(type: SubmissionType): void {
    this.sdSubmissionTypes.update((selected) =>
      selected.includes(type) ? selected.filter((entry) => entry !== type) : [...selected, type],
    );
    this.markDirty();
  }

  // ---- Persistence -------------------------------------------------------------

  private parseLines(text: string): string[] {
    return text
      .split('\n')
      .map((line) => line.trim())
      .filter((line) => line.length > 0);
  }

  private parseTags(): string[] {
    return [
      ...new Set(
        this.tagsText()
          .split(',')
          .map((tag) => tag.trim().toLowerCase())
          .filter((tag) => tag.length > 0),
      ),
    ];
  }

  private buildContent(): VersionContentInput {
    const type = this.questionType();
    const content: VersionContentInput = {
      title: this.title().trim(),
      statement: this.statement().trim() || null,
      difficulty: this.difficulty(),
      durationHintSec: this.durationMin() === null ? null : this.durationMin()! * 60,
      points: this.points(),
      // The UI works in percent; the API stores deterministic fractions
      // summing to exactly 1. Integer percents divide exactly by 100.
      skills: this.skillWeights()
        .filter((entry) => entry.skillId)
        .map((entry) => ({ skillId: entry.skillId, weight: (entry.weight ?? 0) / 100 })),
    };
    if (type === 'QCM') {
      content.qcm = {
        mode: this.qcmMode(),
        options: this.qcmOptions().map((option) => ({ text: option.text.trim() })),
        correctOptions: this.qcmOptions()
          .map((option, index) => (option.correct ? index : -1))
          .filter((index) => index >= 0),
        explanation: this.qcmExplanation().trim() || null,
      };
    } else if (type === 'QROC') {
      content.qroc = {
        expectedAnswer: this.qrocExpected().trim() || null,
        acceptedAnswers: this.parseLines(this.qrocAccepted()),
        caseSensitive: this.qrocCaseSensitive(),
      };
    } else if (type === 'CODE' || type === 'DEBUG') {
      content.codeTasks = this.codeTasks().map((task) => ({
        language: task.language,
        starterCode: task.starterCode.trim() || null,
        testBundleRef: task.testBundleRef.trim() || null,
        timeLimitSec: task.timeLimitSec,
        memoryLimitMb: task.memoryLimitMb,
        hiddenTests: task.hiddenTests,
      }));
    } else if (type === 'SYSTEM_DESIGN') {
      content.systemDesign = {
        requirements: this.parseLines(this.sdRequirements()),
        constraints: this.parseLines(this.sdConstraints()),
        deliverable: this.sdDeliverable().trim() || null,
        submissionTypes: this.sdSubmissionTypes(),
      };
    }
    return content;
  }

  canSave(): boolean {
    return this.title().trim().length >= 3 && this.skillWeightsValid() && !this.busy();
  }

  save(onSaved?: (detail: QuestionDetail) => void): void {
    const orgId = this.orgContext.orgId();
    const type = this.questionType();
    if (!orgId || !type || !this.canSave()) {
      return;
    }
    this.busy.set(true);
    if (this.isNew()) {
      this.questionsApi
        .create(orgId, {
          type,
          antiCheatLevel: this.antiCheatLevel(),
          tags: this.parseTags(),
          content: this.buildContent(),
        })
        .subscribe({
          next: (detail) => {
            this.busy.set(false);
            this.notifications.notify('success', 'Question created as draft.');
            // Swap the URL in place instead of routing: a router navigation
            // from /questions/new to /questions/:id would recreate this
            // component and lose any pending publish follow-up (and its
            // validation errors).
            this.location.replaceState(`/recruiter/questions/${detail.id}`);
            this.isNew.set(false);
            this.applyDetail(detail);
            onSaved?.(detail);
          },
          error: (error: ApiError) => this.handleSaveError(error),
        });
      return;
    }
    const detail = this.detail();
    const versionNo = detail?.draftVersionNo;
    if (!detail || versionNo === null || versionNo === undefined) {
      this.busy.set(false);
      return;
    }
    this.questionsApi
      .updateHead(orgId, detail.id, this.antiCheatLevel(), this.parseTags())
      .subscribe({
        next: () => {
          this.questionsApi
            .updateVersion(orgId, detail.id, versionNo, this.buildContent())
            .subscribe({
              next: () => {
                this.questionsApi.get(orgId, detail.id).subscribe({
                  next: (fresh) => {
                    this.busy.set(false);
                    this.applyDetail(fresh);
                    this.notifications.notify('success', 'Draft saved.');
                    onSaved?.(fresh);
                  },
                  error: () => this.busy.set(false),
                });
              },
              error: (error: ApiError) => this.handleSaveError(error),
            });
        },
        error: (error: ApiError) => this.handleSaveError(error),
      });
  }

  private handleSaveError(error: ApiError): void {
    this.busy.set(false);
    if (error.status === 422 && error.fields.length > 0) {
      this.publishErrors.set(error.fields.map((field) => field.message));
    } else {
      this.notifications.notify('error', error.message);
    }
  }

  publish(): void {
    const detail = this.detail();
    if (!detail && !this.isNew()) {
      return;
    }
    // Unsaved edits are saved first so what publishes is what is on screen.
    this.save((saved) => {
      const orgId = this.orgContext.orgId();
      if (!orgId || saved.draftVersionNo === null) {
        return;
      }
      this.busy.set(true);
      this.questionsApi.publishVersion(orgId, saved.id, saved.draftVersionNo).subscribe({
        next: (fresh) => {
          this.busy.set(false);
          this.applyDetail(fresh);
          this.notifications.notify(
            'success',
            `Version ${fresh.currentVersionNo} is now published.`,
          );
        },
        error: (error: ApiError) => {
          this.busy.set(false);
          if (error.status === 422 && error.fields.length > 0) {
            this.publishErrors.set(error.fields.map((field) => field.message));
          } else {
            this.notifications.notify('error', error.message);
          }
        },
      });
    });
  }

  createDraftVersion(): void {
    const orgId = this.orgContext.orgId();
    const detail = this.detail();
    if (!orgId || !detail || this.busy()) {
      return;
    }
    this.busy.set(true);
    this.questionsApi.createVersion(orgId, detail.id).subscribe({
      next: (fresh) => {
        this.busy.set(false);
        this.applyDetail(fresh);
        this.notifications.notify(
          'info',
          `Draft version ${fresh.draftVersionNo} created from the published content.`,
        );
      },
      error: () => {
        this.busy.set(false);
        this.notifications.notify('error', 'The draft version could not be created.');
      },
    });
  }

  archive(): void {
    this.headAction('archive', 'Question archived.');
  }

  restore(): void {
    this.headAction('restore', 'Question restored.');
  }

  /**
   * AI-generated variant (B5): the backend persists a linked standalone
   * draft and returns it with provenance; success navigates to the variant
   * editor. Unsaved local edits do not follow — variants derive from saved
   * server content; when the form is dirty the recruiter is asked to save
   * first so the variant reflects what is on screen.
   */
  generateVariant(): void {
    const orgId = this.orgContext.orgId();
    const detail = this.detail();
    if (!orgId || !detail || this.variantBusy() || this.busy()) {
      return;
    }
    if (this.dirty()) {
      this.save(() => this.generateVariant());
      return;
    }
    this.variantBusy.set(true);
    this.variantError.set(null);
    this.aiApi.generateVariant(orgId, detail.id).subscribe({
      next: (created) => {
        this.variantBusy.set(false);
        this.notifications.notify('success', 'AI variant created as a draft. Review it before publishing.');
        void this.router.navigate(['/recruiter/questions', created.variant.id]);
      },
      error: (error: ApiError) => {
        this.variantBusy.set(false);
        if (error.status === 503 || error.status === 502) {
          // Infrastructure-y failures: inline message keeps the editor context.
          this.variantError.set(error.message);
        } else {
          this.notifications.notify('error', error.message);
        }
      },
    });
  }

  private headAction(action: 'archive' | 'restore', message: string): void {
    const orgId = this.orgContext.orgId();
    const detail = this.detail();
    if (!orgId || !detail || this.busy()) {
      return;
    }
    this.busy.set(true);
    const call =
      action === 'archive'
        ? this.questionsApi.archive(orgId, detail.id)
        : this.questionsApi.restore(orgId, detail.id);
    call.subscribe({
      next: (fresh) => {
        this.busy.set(false);
        this.applyDetail(fresh);
        this.notifications.notify('success', message);
      },
      error: (error: ApiError) => {
        this.busy.set(false);
        this.notifications.notify('error', error.message);
      },
    });
  }

  // ---- Version history -----------------------------------------------------------

  viewVersion(versionNo: number): void {    const orgId = this.orgContext.orgId();
    const detail = this.detail();
    if (!orgId || !detail) {
      return;
    }
    this.questionsApi.getVersion(orgId, detail.id, versionNo).subscribe({
      next: (version) => this.viewedVersion.set(version),
      error: () => this.notifications.notify('error', 'The version could not be loaded.'),
    });
  }

  closeVersionView(): void {
    this.viewedVersion.set(null);
  }

  togglePreview(): void {
    this.previewOpen.update((open) => !open);
  }

  skillName(skillId: string): string {
    return this.skills().find((skill) => skill.id === skillId)?.name ?? skillId;
  }
}
