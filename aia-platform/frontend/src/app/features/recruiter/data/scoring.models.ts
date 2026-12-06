/**
 * Frontend models of the scoring & evaluation API (phase P9). They mirror
 * the backend DTOs one-to-one: numbers are the backend's fixed-precision
 * decimals (serialized as JSON numbers), ids are public ULIDs, and the
 * recruiter surface never contains answer keys or hidden-test content.
 */

export type ScoreState =
  | 'NOT_STARTED'
  | 'COMPLETED'
  | 'MANUAL_REVIEW_REQUIRED'
  | 'FAILED';

export type Verdict = 'HIRE' | 'MAYBE' | 'NO_HIRE' | 'MANUAL_REVIEW';

export type QuestionScoreStatus = 'SCORED' | 'MANUAL_REVIEW_REQUIRED' | 'UNANSWERED';

export type ScoringMethod = 'QCM_AUTO' | 'QROC_AUTO' | 'CODE_TESTS' | 'RUBRIC_MANUAL' | 'NONE';

export interface ScoreTotals {
  raw: number;
  max: number;
  percent: number | null;
  evaluatedPercent: number | null;
}

export interface ScoreThresholds {
  hire: number;
  maybe: number;
}

export interface ScorePenalty {
  reason: string;
  points: number;
  actorName: string | null;
  at: string;
}

export interface ScoreOverrideView {
  verdict: Verdict;
  originalVerdict: Verdict;
  reason: string;
  actorName: string | null;
  at: string;
}

export interface SkillScoreView {
  skillId: string | null;
  slug: string;
  name: string;
  percent: number | null;
  weight: number;
  weightedPoints: number | null;
  evaluatedPercent: number | null;
  questionCount: number;
}

export interface QuestionScoreView {
  questionId: string;
  versionNo: number;
  stepOrder: number;
  stepTitle: string;
  title: string;
  type: string;
  difficulty: number;
  status: QuestionScoreStatus;
  method: ScoringMethod;
  rawScore: number | null;
  maxScore: number;
  percent: number | null;
  skillNames: string[];
  evidenceCount: number;
}

export interface ScoreHistoryEntry {
  resultId: string;
  configVersion: number;
  status: string;
  verdict: Verdict;
  totalPercent: number | null;
  createdAt: string;
  current: boolean;
}

/** The application's current score state (`NOT_STARTED` = all null). */
export interface ScoreView {
  state: ScoreState;
  resultId: string | null;
  sessionStatus: string;
  scoringConfigVersion: number | null;
  verdict: Verdict | null;
  override: ScoreOverrideView | null;
  totals: ScoreTotals | null;
  thresholds: ScoreThresholds | null;
  penalties: ScorePenalty[];
  skills: SkillScoreView[];
  questions: QuestionScoreView[];
  history: ScoreHistoryEntry[];
  calculatedAt: string | null;
}

// ---------------------------------------------------------------------
// Evidence drill-down
// ---------------------------------------------------------------------

export interface QcmOptionView {
  id: string;
  text: string;
}

export interface AnswerEvidence {
  payload: Record<string, unknown> | null;
  savedAt: string | null;
  submittedAt: string | null;
}

export interface CodeRunEvidence {
  runId: string;
  status: string;
  exitClass: string | null;
  testsPassed: number | null;
  testsTotal: number | null;
  durationMs: number | null;
  language: string | null;
  completedAt: string | null;
}

export interface EvidenceItem {
  type: 'ANSWER' | 'CODE_RUN' | 'MANUAL_EVALUATION';
  summary: string;
  codeRun: CodeRunEvidence | null;
}

export interface RubricCriterionView {
  id: string;
  label: string;
  description: string | null;
  maxScore: number;
  weight: number;
}

export interface CriterionScoreView {
  id: string;
  label: string;
  score: number;
  maxScore: number;
  weight: number;
  note: string | null;
}

export interface RubricEvaluationView {
  evaluationId: string;
  criteria: CriterionScoreView[];
  rawScore: number;
  maxScore: number;
  percent: number;
  overallNote: string | null;
  reviewerName: string | null;
  updatedAt: string;
}

export interface QuestionEvidenceView {
  questionId: string;
  versionNo: number;
  stepOrder: number;
  stepTitle: string;
  title: string;
  statement: string | null;
  type: string;
  difficulty: number;
  status: QuestionScoreStatus;
  method: ScoringMethod;
  rawScore: number | null;
  maxScore: number;
  percent: number | null;
  detail: Record<string, unknown>;
  qcmOptions: QcmOptionView[] | null;
  answer: AnswerEvidence | null;
  items: EvidenceItem[];
  reviewable: boolean;
  rubric: RubricCriterionView[] | null;
  manualEvaluation: RubricEvaluationView | null;
}

export interface EvidenceView {
  resultId: string;
  questions: QuestionEvidenceView[];
}

// ---------------------------------------------------------------------
// Requests
// ---------------------------------------------------------------------

export interface CriterionScoreInput {
  id: string;
  score: number;
  note?: string | null;
}

export interface ManualEvaluationInput {
  criteria: CriterionScoreInput[];
  overallNote?: string | null;
}

export interface PenaltyInput {
  reason: string;
  points: number;
}

export interface RecalculateInput {
  penalties?: PenaltyInput[];
}

export interface OverrideInput {
  verdict: Verdict;
  reason: string;
}

// ---------------------------------------------------------------------
// Presentation maps
// ---------------------------------------------------------------------

/** Human labels for verdicts. */
export const VERDICT_LABELS: Record<Verdict, string> = {
  HIRE: 'Hire',
  MAYBE: 'Maybe',
  NO_HIRE: 'No hire',
  MANUAL_REVIEW: 'Manual review',
};

/** `rc-badge--*` modifier per verdict (meaning-only color). */
export const VERDICT_BADGES: Record<Verdict, string> = {
  HIRE: 'rc-badge--open',
  MAYBE: 'rc-badge--paused',
  NO_HIRE: 'rc-badge--closed',
  MANUAL_REVIEW: 'rc-badge--draft',
};

/** Human labels for question evaluation statuses. */
export const QUESTION_SCORE_STATUS_LABELS: Record<QuestionScoreStatus, string> = {
  SCORED: 'Scored',
  MANUAL_REVIEW_REQUIRED: 'Needs review',
  UNANSWERED: 'Unanswered',
};

/** Human labels for scoring methods — the "WHY" of every number. */
export const SCORING_METHOD_LABELS: Record<ScoringMethod, string> = {
  QCM_AUTO: 'Automatic — answer key',
  QROC_AUTO: 'Automatic — accepted answer match',
  CODE_TESTS: 'Automatic — test results',
  RUBRIC_MANUAL: 'Manual — rubric evaluation',
  NONE: 'Not evaluated',
};
