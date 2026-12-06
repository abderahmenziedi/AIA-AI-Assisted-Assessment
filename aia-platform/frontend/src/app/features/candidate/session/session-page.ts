import {
  ChangeDetectionStrategy,
  Component,
  HostListener,
  NgZone,
  OnDestroy,
  OnInit,
  computed,
  effect,
  inject,
  signal,
} from '@angular/core';
import { NgTemplateOutlet } from '@angular/common';
import { ActivatedRoute } from '@angular/router';
import { AiaCodeEditor } from '../../../core/monaco/code-editor';
import {
  AnswerPayload,
  CodeRun,
  SessionQuestion,
  StepSummary,
} from '../data/candidate-session.api';
import { AssessmentSessionStore, QuestionRunState } from './assessment-session.store';
import { IntegrityMonitoringService } from '../integrity/integrity-monitoring.service';

/**
 * Candidate assessment runtime (focused shell — no recruiter chrome):
 * header with role, progress and the server-anchored timer; one step at
 * a time with strict sequential progression; autosaved answers with an
 * honest Saving…/Saved/Save failed status; confirmation before every
 * submission. A browser refresh restores everything from the backend —
 * answers, progress and remaining time included.
 */
@Component({
  selector: 'aia-candidate-session-page',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [NgTemplateOutlet, AiaCodeEditor],
  providers: [AssessmentSessionStore],
  templateUrl: './session-page.html',
  styleUrl: './session-page.scss',
})
export class CandidateSessionPage implements OnInit, OnDestroy {
  private readonly route = inject(ActivatedRoute);
  readonly store = inject(AssessmentSessionStore);  private readonly integrity = inject(IntegrityMonitoringService);
  readonly confirmingSubmit = signal(false);

  constructor() {
    // Restore run history/budget for the code questions of the running
    // step — after a reload the latest run (and its polling) comes back.
    effect(() => {
      const step = this.store.currentStep();
      if (step?.status === 'IN_PROGRESS' && step.questions) {
        for (const question of step.questions) {
          if (question.type === 'CODE' || question.type === 'DEBUG') {
            this.store.ensureRunHistory(question.questionId);
          }
        }
      }
    });
  }

  readonly progressLabel = computed(() => {
    const session = this.store.session();
    if (!session) {
      return '';
    }
    const current = session.currentStepOrder ?? Math.min(session.completedSteps, session.totalSteps);
    return `Step ${Math.max(current, 1)} of ${session.totalSteps}`;
  });

  readonly progressPercent = computed(() => {
    const session = this.store.session();
    if (!session || session.totalSteps === 0) {
      return 0;
    }
    return Math.round((session.completedSteps / session.totalSteps) * 100);
  });

  readonly timerLabel = computed(() => {
    const remaining = this.store.displayRemainingSec();
    return remaining === null ? null : this.formatDuration(remaining);
  });

  /** Screen-reader text mirroring the visual urgency (never color-only). */
  readonly timerAnnouncement = computed(() => {
    switch (this.store.timerUrgency()) {
      case 'critical':
        return 'Less than one minute remaining';
      case 'warning':
        return 'Five minutes remaining';
      case 'expired':
        return "Time's up";
      default:
        return null;
    }
  });

  readonly totalDurationMinutes = computed(() => {
    const session = this.store.session();
    if (!session) {
      return null;
    }
    const seconds = session.steps
      .map((step) => step.durationSec ?? 0)
      .reduce((sum, value) => sum + value, 0);
    return seconds > 0 ? Math.max(1, Math.round(seconds / 60)) : null;
  });

  ngOnInit(): void {
    const token = this.route.snapshot.paramMap.get('token') ?? '';
    this.store.load(token);
    this.integrity.start(token, () => this.store.currentStep()?.order ?? null);
  }

  /** Unsaved local edits: warn before the tab closes. */
  @HostListener('window:beforeunload', ['$event'])
  onBeforeUnload(event: BeforeUnloadEvent): void {
    if (this.store.hasUnsavedChanges()) {
      event.preventDefault();
    }
  }

  /** Tab hidden (switch/minimize): push pending edits immediately. */
  @HostListener('document:visibilitychange')
  onVisibilityChange(): void {
    if (document.visibilityState === 'hidden' && this.store.hasUnsavedChanges()) {
      this.store.flush();
    }
  }

  ngOnDestroy(): void {
    this.integrity.stop();
  }

  // ------------------------------------------------------------------
  // Answer editing (drafts layered over server-confirmed answers)
  // ------------------------------------------------------------------

  selectedOptionIds(question: SessionQuestion): string[] {
    const draft = this.store.draftFor(question.questionId);
    if (draft && 'selectedOptionIds' in draft) {
      return draft.selectedOptionIds;
    }
    const saved = question.answer?.payload;
    return saved && 'selectedOptionIds' in saved ? saved.selectedOptionIds : [];
  }

  toggleOption(question: SessionQuestion, optionId: string): void {
    const mode = question.qcm?.mode ?? 'SINGLE';
    const current = this.selectedOptionIds(question);
    let next: string[];
    if (mode === 'SINGLE') {
      next = current.includes(optionId) ? [] : [optionId];
    } else {
      next = current.includes(optionId)
        ? current.filter((id) => id !== optionId)
        : [...current, optionId];
    }
    this.store.updateAnswer(question.questionId, { selectedOptionIds: next });
  }

  textAnswer(question: SessionQuestion): string {
    const draft = this.store.draftFor(question.questionId);
    if (draft && 'text' in draft) {
      return draft.text;
    }
    const saved = question.answer?.payload;
    return saved && 'text' in saved ? saved.text : '';
  }

  onTextInput(question: SessionQuestion, event: Event): void {
    const value = (event.target as HTMLTextAreaElement).value;
    this.store.updateAnswer(question.questionId, { text: value });
  }

  codeAnswer(question: SessionQuestion): { language: string; code: string } {
    const draft = this.store.draftFor(question.questionId);
    if (draft && 'code' in draft && 'language' in draft) {
      return draft;
    }
    const saved = question.answer?.payload;
    if (saved && 'code' in saved && 'language' in saved) {
      return saved;
    }
    const task = question.code?.[0];
    return { language: task?.language ?? '', code: task?.starterCode ?? '' };
  }

  onCodeChange(question: SessionQuestion, code: string): void {
    this.store.updateAnswer(question.questionId, {
      language: this.codeAnswer(question).language,
      code,
    });
  }

  onAnswerBlur(): void {
    if (this.store.hasUnsavedChanges()) {
      this.store.flush();
    }
  }

  // ------------------------------------------------------------------
  // Code execution (P8)
  // ------------------------------------------------------------------

  runState(question: SessionQuestion): QuestionRunState {
    return this.store.runStateFor(question.questionId);
  }

  onRunCode(question: SessionQuestion): void {
    const answer = this.codeAnswer(question);
    this.store.runCode(question.questionId, answer.language, answer.code);
  }

  runDisabled(question: SessionQuestion): boolean {
    const state = this.runState(question);
    const inFlight = state.current !== null && !state.current.terminal;
    const exhausted = state.remainingRuns !== null && state.remainingRuns <= 0;
    return state.requesting || inFlight || exhausted || this.store.submitting();
  }

  runButtonLabel(question: SessionQuestion): string {
    const state = this.runState(question);
    if (state.requesting) {
      return 'Sending…';
    }
    if (state.current && !state.current.terminal) {
      return 'Running…';
    }
    return 'Run';
  }

  runStatusLabel(run: CodeRun): string {
    switch (run.status) {
      case 'QUEUED':
        return 'Queued';
      case 'RUNNING':
        return 'Running…';
      case 'COMPLETED':
        return 'All tests passed';
      case 'TEST_FAILURE':
        return 'Some tests failed';
      case 'COMPILE_ERROR':
        return 'Compile error';
      case 'TIME_LIMIT_EXCEEDED':
        return 'Time limit exceeded';
      case 'MEMORY_LIMIT_EXCEEDED':
        return 'Memory limit exceeded';
      case 'OUTPUT_LIMIT_EXCEEDED':
        return 'Output limit exceeded';
      case 'RUNTIME_ERROR':
        return 'Runtime error';
      case 'CANCELLED':
        return 'Cancelled';
      default:
        return 'Execution failed';
    }
  }

  /** Visual family of a run outcome (styling hook — never color-only). */
  runStatusKind(run: CodeRun): 'pending' | 'pass' | 'fail' | 'system' {
    switch (run.status) {
      case 'QUEUED':
      case 'RUNNING':
        return 'pending';
      case 'COMPLETED':
        return 'pass';
      case 'SYSTEM_ERROR':
      case 'CANCELLED':
        return 'system';
      default:
        return 'fail';
    }
  }

  // ------------------------------------------------------------------
  // Submission
  // ------------------------------------------------------------------

  askSubmit(): void {
    this.confirmingSubmit.set(true);
  }

  cancelSubmit(): void {
    this.confirmingSubmit.set(false);
  }

  confirmSubmit(): void {
    this.confirmingSubmit.set(false);
    this.store.submitCurrentStep();
  }

  // ------------------------------------------------------------------
  // Presentation helpers
  // ------------------------------------------------------------------

  stepDurationLabel(step: StepSummary | { durationSec: number | null }): string | null {
    const seconds = step.durationSec;
    if (!seconds) {
      return null;
    }
    return `${Math.max(1, Math.round(seconds / 60))} min`;
  }

  /** What a step without written questions is about, shown in place of an empty page. */
  stepGuidance(type: string): string {
    switch (type) {
      case 'SCREENING':
        return 'Your application is screened against the role requirements. Review the step and submit it when you are ready.';
      case 'LIVE_CODING':
        return 'This step is a live coding interview with your recruiter. The interview is run with you live, so there is no written answer to type here.';
      case 'CULTURE_FIT':
        return 'This step is a conversation with the team about how you work. There is no written answer to type here.';
      default:
        return 'There are no questions in this step.';
    }
  }

  stepTypeLabel(type: string): string {
    switch (type) {
      case 'QCM':
        return 'Multiple choice';
      case 'QROC':
        return 'Short answers';
      case 'CODE':
        return 'Coding exercise';
      case 'DEBUG':
        return 'Debugging exercise';
      case 'SYSTEM_DESIGN':
        return 'System design';
      case 'SCREENING':
        return 'Screening';
      case 'LIVE_CODING':
        return 'Live coding';
      case 'CULTURE_FIT':
        return 'Culture fit';
      default:
        return type;
    }
  }

  charCount(question: SessionQuestion): number {
    return this.textAnswer(question).length;
  }

  isSelected(question: SessionQuestion, optionId: string): boolean {
    return this.selectedOptionIds(question).includes(optionId);
  }

  asPayloadPreview(payload: AnswerPayload | null): string {
    return payload && 'text' in payload ? payload.text : '';
  }

  /** Rounded display percent of the candidate result (0–100). */
  resultPercent(value: number): number {
    return Math.max(0, Math.min(100, Math.round(value)));
  }

  private formatDuration(totalSeconds: number): string {
    const hours = Math.floor(totalSeconds / 3600);
    const minutes = Math.floor((totalSeconds % 3600) / 60);
    const seconds = totalSeconds % 60;
    const two = (value: number) => String(value).padStart(2, '0');
    return hours > 0 ? `${hours}:${two(minutes)}:${two(seconds)}` : `${two(minutes)}:${two(seconds)}`;
  }
}
