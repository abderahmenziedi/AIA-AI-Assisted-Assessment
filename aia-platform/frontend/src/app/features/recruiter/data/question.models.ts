/**
 * Frontend models of the question bank & skills API (phase P3).
 * These mirror the backend DTOs one-to-one; ids are public ULIDs.
 * Recruiter-facing views include answer keys by design — future candidate
 * screens will use separate, key-free models.
 */

export type QuestionType = 'QCM' | 'QROC' | 'CODE' | 'DEBUG' | 'SYSTEM_DESIGN';

export type QuestionLifecycle = 'DRAFT' | 'ACTIVE' | 'ARCHIVED';

export type QuestionVersionStatus = 'DRAFT' | 'PUBLISHED' | 'ARCHIVED';

export type AntiCheatLevel = 'LOW' | 'MEDIUM' | 'HIGH';

export type ChoiceMode = 'SINGLE' | 'MULTIPLE';

export type CodeLanguage = 'JAVA' | 'PYTHON' | 'JAVASCRIPT' | 'TYPESCRIPT' | 'GO' | 'CSHARP' | 'SQL';

export type SubmissionType = 'DIAGRAM' | 'DOCUMENT' | 'LINK' | 'TEXT';

export type QuestionSelectionMode = 'FIXED' | 'POOL';

// ---- Skills -----------------------------------------------------------------

export interface Skill {
  id: string;
  name: string;
  slug: string;
  category: string | null;
  description: string | null;
  archived: boolean;
  createdAt: string;
  updatedAt: string | null;
}

export interface SkillInput {
  name: string;
  category: string | null;
  description: string | null;
}

// ---- Question content (authoring input) --------------------------------------

/** Weight is a deterministic fraction (0–1]; all weights of a version sum to 1. */
export interface SkillWeightInput {
  skillId: string;
  weight: number;
}

export interface QcmInput {
  mode: ChoiceMode;
  options: { text: string }[];
  correctOptions: number[];
  explanation: string | null;
}

export interface QrocInput {
  expectedAnswer: string | null;
  acceptedAnswers: string[];
  caseSensitive: boolean;
}

export interface CodeTaskInput {
  language: CodeLanguage;
  starterCode: string | null;
  testBundleRef: string | null;
  timeLimitSec: number | null;
  memoryLimitMb: number | null;
  hiddenTests: boolean;
}

export interface SystemDesignInput {
  requirements: string[];
  constraints: string[];
  deliverable: string | null;
  submissionTypes: SubmissionType[];
}

export interface VersionContentInput {
  title: string;
  statement: string | null;
  difficulty: number;
  durationHintSec: number | null;
  points: number | null;
  skills: SkillWeightInput[];
  qcm?: QcmInput | null;
  qroc?: QrocInput | null;
  codeTasks?: CodeTaskInput[] | null;
  systemDesign?: SystemDesignInput | null;
}

export interface CreateQuestionRequest {
  type: QuestionType;
  antiCheatLevel: AntiCheatLevel;
  tags: string[];
  content: VersionContentInput;
}

// ---- Question views -----------------------------------------------------------

/** Weight is the stored fraction (0–1]; multiply by 100 for display. */
export interface SkillWeightView {
  skillId: string;
  name: string;
  archived: boolean;
  weight: number;
}

export interface QcmView {
  mode: ChoiceMode;
  options: { id: string; text: string }[];
  correctOptionIds: string[];
  explanation: string | null;
}

export interface QrocView {
  expectedAnswer: string | null;
  acceptedAnswers: string[];
  caseSensitive: boolean;
}

export interface CodeTaskView {
  language: CodeLanguage;
  starterCode: string | null;
  testBundleRef: string | null;
  timeLimitSec: number | null;
  memoryLimitMb: number | null;
  hiddenTests: boolean;
}

export interface SystemDesignView {
  requirements: string[];
  constraints: string[];
  deliverable: string | null;
  submissionTypes: SubmissionType[];
}

export interface VersionView {
  versionNo: number;
  status: QuestionVersionStatus;
  current: boolean;
  title: string;
  statement: string | null;
  difficulty: number;
  durationHintSec: number | null;
  points: number | null;
  skills: SkillWeightView[];
  qcm: QcmView | null;
  qroc: QrocView | null;
  codeTasks: CodeTaskView[];
  systemDesign: SystemDesignView | null;
  publishedAt: string | null;
  createdAt: string;
  updatedAt: string | null;
}

export interface VersionSummary {
  versionNo: number;
  status: QuestionVersionStatus;
  current: boolean;
  title: string;
  difficulty: number;
  publishedAt: string | null;
  createdAt: string;
}

export interface QuestionSummary {
  id: string;
  type: QuestionType;
  lifecycle: QuestionLifecycle;
  antiCheatLevel: AntiCheatLevel;
  title: string | null;
  difficulty: number | null;
  tags: string[];
  skills: string[];
  currentVersionNo: number | null;
  draftVersionNo: number | null;
  versionCount: number;
  createdAt: string;
  updatedAt: string | null;
}

export interface QuestionDetail {
  id: string;
  type: QuestionType;
  lifecycle: QuestionLifecycle;
  antiCheatLevel: AntiCheatLevel;
  tags: string[];
  currentVersionNo: number | null;
  draftVersionNo: number | null;
  versions: VersionSummary[];
  draft: VersionView | null;
  current: VersionView | null;
  /** Public id of the variant's parent question (B5), null for plain questions. */
  variantOfQuestionId: string | null;
  createdAt: string;
  updatedAt: string | null;
}

export interface QuestionListQuery {
  page?: number;
  size?: number;
  sort?: 'createdAt' | 'updatedAt';
  direction?: 'asc' | 'desc';
  type?: QuestionType;
  status?: QuestionLifecycle;
  q?: string;
  difficulty?: number;
  skillId?: string;
  tag?: string;
}

// ---- Pipeline binding -----------------------------------------------------------

export interface QuestionRefInput {
  questionId: string;
  versionNo?: number | null;
}

export interface QuestionSelectionInput {
  mode: QuestionSelectionMode;
  poolSize: number | null;
  questions: QuestionRefInput[];
}

export interface BoundQuestionView {
  questionId: string;
  versionNo: number;
  title: string;
  type: QuestionType;
  difficulty: number;
  skills: string[];
  archived: boolean;
}

export interface QuestionSelectionView {
  mode: QuestionSelectionMode;
  poolSize: number | null;
  questions: BoundQuestionView[];
}

// ---- Labels (single source for the recruiter UI) ---------------------------------

export const QUESTION_TYPE_LABELS: Record<QuestionType, string> = {
  QCM: 'Multiple choice',
  QROC: 'Short answer',
  CODE: 'Coding task',
  DEBUG: 'Debug task',
  SYSTEM_DESIGN: 'System design',
};

export const DIFFICULTY_LABELS: Record<number, string> = {
  1: 'Beginner',
  2: 'Intermediate',
  3: 'Advanced',
  4: 'Expert',
};

export const ANTI_CHEAT_LABELS: Record<AntiCheatLevel, string> = {
  LOW: 'Low',
  MEDIUM: 'Medium',
  HIGH: 'High',
};

export const CODE_LANGUAGES: CodeLanguage[] = [
  'JAVA',
  'PYTHON',
  'JAVASCRIPT',
  'TYPESCRIPT',
  'GO',
  'CSHARP',
  'SQL',
];

export const CODE_LANGUAGE_LABELS: Record<CodeLanguage, string> = {
  JAVA: 'Java',
  PYTHON: 'Python',
  JAVASCRIPT: 'JavaScript',
  TYPESCRIPT: 'TypeScript',
  GO: 'Go',
  CSHARP: 'C#',
  SQL: 'SQL',
};

export const SUBMISSION_TYPE_LABELS: Record<SubmissionType, string> = {
  DIAGRAM: 'Diagram',
  DOCUMENT: 'Document',
  LINK: 'External link',
  TEXT: 'Written answer',
};
