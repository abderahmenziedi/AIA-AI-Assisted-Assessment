import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { DatePipe, DecimalPipe } from '@angular/common';
import {
  QROC_SIMILARITY_BADGES,
  QROC_SIMILARITY_LABELS,
  QrocAssistView,
} from '../data/ai.models';
import {
  QUESTION_SCORE_STATUS_LABELS,
  QuestionEvidenceView,
  QuestionScoreView,
  SCORING_METHOD_LABELS,
} from '../data/scoring.models';
import { ApplicationWorkspaceStore } from './application-workspace.store';

/** Local editing state of one rubric criterion. */
interface CriterionDraft {
  score: number | null;
  note: string;
}

/**
 * Evidence explorer (P10 §12/§13): the SKILL → QUESTION → ANSWER →
 * EVALUATION → EVIDENCE hierarchy over the immutable P9 result. A skill
 * chip filters the question list; expanding a question lazily loads the
 * P9 evidence and offers the rubric editor for reviewable questions.
 * Saving a rubric goes through the P9 services and recalculates (§15).
 */
@Component({
  selector: 'aia-evidence-explorer',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [DatePipe, DecimalPipe],
  templateUrl: './evidence-explorer.html',
  styleUrl: './evidence-explorer.scss',
})
export class EvidenceExplorer {
  readonly store = inject(ApplicationWorkspaceStore);

  readonly statusLabels = QUESTION_SCORE_STATUS_LABELS;
  readonly methodLabels = SCORING_METHOD_LABELS;
  readonly similarityLabels = QROC_SIMILARITY_LABELS;
  readonly similarityBadges = QROC_SIMILARITY_BADGES;

  // ------------------------------------------------------------------
  // AI review suggestion (P12) — advisory only, never authoritative
  // ------------------------------------------------------------------

  /** AI suggestion applies to QROC answers awaiting manual review only. */
  aiAssistApplicable(question: QuestionEvidenceView): boolean {
    return (
      !!this.store.aiStatus()?.enabled &&
      question.type === 'QROC' &&
      question.status === 'MANUAL_REVIEW_REQUIRED'
    );
  }

  qrocAssistFor(questionId: string): QrocAssistView | 'loading' | 'error' | null {
    return this.store.qrocAssist()[questionId] ?? null;
  }

  requestQrocAssist(questionId: string): void {
    this.store.generateQrocAssist(questionId);
  }

  /** Active skill filter (skill name, matches P9 skillNames). */
  readonly skillFilter = signal<string | null>(null);
  readonly expandedQuestionId = signal<string | null>(null);

  /** Rubric drafts per question id → criterion id. */
  readonly rubricDrafts = signal<Record<string, Record<string, CriterionDraft>>>({});
  readonly rubricNotes = signal<Record<string, string>>({});

  readonly questions = computed<QuestionScoreView[]>(() => {
    const all = this.store.score()?.questions ?? [];
    const skill = this.skillFilter();
    return skill ? all.filter((question) => question.skillNames.includes(skill)) : all;
  });

  toggleSkill(name: string): void {
    this.skillFilter.update((current) => (current === name ? null : name));
  }

  toggleQuestion(questionId: string): void {
    const next = this.expandedQuestionId() === questionId ? null : questionId;
    this.expandedQuestionId.set(next);
    if (next) {
      this.store.loadEvidence();
      this.initRubricDraft(next);
    }
  }

  evidenceFor(questionId: string): QuestionEvidenceView | null {
    return (
      this.store.evidence()?.questions.find((question) => question.questionId === questionId) ??
      null
    );
  }

  // ------------------------------------------------------------------
  // Rubric editing
  // ------------------------------------------------------------------

  private initRubricDraft(questionId: string): void {
    const detail = this.evidenceFor(questionId);
    if (!detail?.reviewable || !detail.rubric || this.rubricDrafts()[questionId]) {
      return;
    }
    const saved = new Map(
      (detail.manualEvaluation?.criteria ?? []).map((criterion) => [criterion.id, criterion]),
    );
    const draft: Record<string, CriterionDraft> = {};
    for (const criterion of detail.rubric) {
      const existing = saved.get(criterion.id);
      draft[criterion.id] = {
        score: existing ? existing.score : null,
        note: existing?.note ?? '',
      };
    }
    this.rubricDrafts.update((drafts) => ({ ...drafts, [questionId]: draft }));
    this.rubricNotes.update((notes) => ({
      ...notes,
      [questionId]: detail.manualEvaluation?.overallNote ?? '',
    }));
  }

  criterionDraft(questionId: string, criterionId: string): CriterionDraft {
    return this.rubricDrafts()[questionId]?.[criterionId] ?? { score: null, note: '' };
  }

  onCriterionScore(questionId: string, criterionId: string, event: Event): void {
    const value = (event.target as HTMLInputElement).value;
    this.patchCriterion(questionId, criterionId, {
      score: value === '' ? null : Number(value),
    });
  }

  onCriterionNote(questionId: string, criterionId: string, event: Event): void {
    this.patchCriterion(questionId, criterionId, {
      note: (event.target as HTMLInputElement).value,
    });
  }

  overallNoteFor(questionId: string): string {
    return this.rubricNotes()[questionId] ?? '';
  }

  onOverallNote(questionId: string, event: Event): void {
    const value = (event.target as HTMLTextAreaElement).value;
    this.rubricNotes.update((notes) => ({ ...notes, [questionId]: value }));
  }

  private patchCriterion(
    questionId: string,
    criterionId: string,
    patch: Partial<CriterionDraft>,
  ): void {
    this.rubricDrafts.update((drafts) => ({
      ...drafts,
      [questionId]: {
        ...drafts[questionId],
        [criterionId]: { ...this.criterionDraft(questionId, criterionId), ...patch },
      },
    }));
  }

  rubricComplete(question: QuestionEvidenceView): boolean {
    if (!question.rubric) {
      return false;
    }
    return question.rubric.every((criterion) => {
      const draft = this.criterionDraft(question.questionId, criterion.id);
      return draft.score !== null && draft.score >= 0 && draft.score <= criterion.maxScore;
    });
  }

  submitRubric(question: QuestionEvidenceView): void {
    if (!question.rubric || this.store.busy()) {
      return;
    }
    const criteria = question.rubric.map((criterion) => {
      const draft = this.criterionDraft(question.questionId, criterion.id);
      return { id: criterion.id, score: draft.score ?? 0, note: draft.note.trim() || null };
    });
    const overallNote = (this.rubricNotes()[question.questionId] ?? '').trim() || null;
    this.store.saveRubric(question.questionId, { criteria, overallNote }, () => {
      // Drafts are re-seeded from the refreshed evidence on next expand.
      this.rubricDrafts.update((drafts) => {
        const next = { ...drafts };
        delete next[question.questionId];
        return next;
      });
    });
  }

  // ------------------------------------------------------------------
  // Presentation helpers
  // ------------------------------------------------------------------

  /** Answer payload preview lines for the evidence panel. */
  answerPreview(question: QuestionEvidenceView): string[] {
    const payload = question.answer?.payload;
    if (!payload) {
      return [];
    }
    if (Array.isArray(payload['selectedOptionIds'])) {
      const options = new Map(
        (question.qcmOptions ?? []).map((option) => [option.id, option.text]),
      );
      return (payload['selectedOptionIds'] as string[]).map(
        (id) => options.get(id) ?? `Option ${id}`,
      );
    }
    if (typeof payload['text'] === 'string') {
      return [payload['text'] as string];
    }
    if (typeof payload['code'] === 'string') {
      return [payload['code'] as string];
    }
    return [];
  }

  isCodeAnswer(question: QuestionEvidenceView): boolean {
    return typeof question.answer?.payload?.['code'] === 'string';
  }

  detailEntries(question: QuestionEvidenceView): { key: string; value: string }[] {
    return Object.entries(question.detail ?? {})
      .filter(([, value]) => typeof value !== 'object' || value === null)
      .map(([key, value]) => ({ key: humanizeDetailKey(key), value: String(value) }));
  }
}

/** "testsPassed" -> "Tests passed" — detail keys are backend camelCase. */
function humanizeDetailKey(key: string): string {
  const spaced = key.replace(/([a-z0-9])([A-Z])/g, '$1 $2').toLowerCase();
  return spaced.charAt(0).toUpperCase() + spaced.slice(1);
}
