/**
 * Frontend models of the job & pipeline API (phase P2).
 * These mirror the backend DTOs one-to-one; ids are public ULIDs.
 */

export type JobStatus = 'DRAFT' | 'OPEN' | 'PAUSED' | 'CLOSED';

export type SeniorityLevel = 'INTERN' | 'JUNIOR' | 'MID' | 'SENIOR' | 'LEAD' | 'PRINCIPAL';

export type PipelineState = 'NONE' | 'DRAFT' | 'ACTIVE';

export type PipelineStepType =
  | 'SCREENING'
  | 'QCM'
  | 'QROC'
  | 'CODE'
  | 'DEBUG'
  | 'SYSTEM_DESIGN'
  | 'LIVE_CODING'
  | 'CULTURE_FIT';

export type PipelineVersionStatus = 'DRAFT' | 'PUBLISHED' | 'ARCHIVED';

export interface SalaryRange {
  min: number;
  max: number;
  currency: string;
  period: 'YEAR' | 'MONTH' | 'DAY' | 'HOUR';
}

export interface JobSummary {
  id: string;
  title: string;
  status: JobStatus;
  archived: boolean;
  seniorityLevel: SeniorityLevel | null;
  location: string | null;
  pipelineState: PipelineState;
  createdAt: string;
  updatedAt: string | null;
}

export interface Job {
  id: string;
  title: string;
  description: string | null;
  seniorityLevel: SeniorityLevel | null;
  location: string | null;
  stack: string[];
  salaryRange: SalaryRange | null;
  status: JobStatus;
  archived: boolean;
  archivedAt: string | null;
  pipelineState: PipelineState;
  createdAt: string;
  updatedAt: string | null;
}

export interface JobInput {
  title: string;
  description: string | null;
  seniorityLevel: SeniorityLevel | null;
  location: string | null;
  stack: string[];
  salaryRange: SalaryRange | null;
}

export interface PageResponse<T> {
  items: T[];
  page: number;
  size: number;
  totalItems: number;
  totalPages: number;
}

export interface JobListQuery {
  page?: number;
  size?: number;
  sort?: 'createdAt' | 'updatedAt' | 'title' | 'status';
  direction?: 'asc' | 'desc';
  status?: JobStatus;
  q?: string;
  archived?: boolean;
}

export interface StepView {
  orderIdx: number;
  type: PipelineStepType;
  title: string;
  durationSec: number | null;
  config: Record<string, unknown> | null;
  questionSelection: import('./question.models').QuestionSelectionView | null;
}

export interface StepInput {
  type: PipelineStepType;
  title: string;
  durationSec: number | null;
  config?: Record<string, unknown> | null;
  questionSelection?: import('./question.models').QuestionSelectionInput | null;
}

/** Step types that can carry a question selection (assessment steps). */
export const QUESTION_STEP_TYPES: PipelineStepType[] = [
  'QCM',
  'QROC',
  'CODE',
  'DEBUG',
  'SYSTEM_DESIGN',
];

export interface VersionSummary {
  versionNo: number;
  status: PipelineVersionStatus;
  active: boolean;
  stepCount: number;
  publishedAt: string | null;
  createdAt: string;
}

export interface VersionDetail {
  versionNo: number;
  status: PipelineVersionStatus;
  active: boolean;
  publishedAt: string | null;
  steps: StepView[];
}

export interface Pipeline {
  id: string;
  name: string;
  jobId: string;
  activeVersionNo: number | null;
  draftVersionNo: number | null;
  versions: VersionSummary[];
  draft: VersionDetail | null;
  active: VersionDetail | null;
}

export interface PipelineTemplate {
  id: string;
  name: string;
  description: string | null;
  stepCount: number;
  createdAt: string;
}

/** One step of a pipeline template (detail read). */
export interface PipelineTemplateStep {
  type: PipelineStepType;
  title: string;
  durationSec: number | null;
  config: Record<string, unknown> | null;
}

/** Template detail: the summary plus its ordered steps. */
export interface PipelineTemplateDetail extends PipelineTemplate {
  steps: PipelineTemplateStep[];
}

/** Human labels for step types (single source for the recruiter UI). */
export const STEP_TYPE_LABELS: Record<PipelineStepType, string> = {
  SCREENING: 'Screening',
  QCM: 'Multiple choice',
  QROC: 'Short answer',
  CODE: 'Coding task',
  DEBUG: 'Debug task',
  SYSTEM_DESIGN: 'System design',
  LIVE_CODING: 'Live coding',
  CULTURE_FIT: 'Culture fit',
};

/** Human labels for job statuses. */
export const JOB_STATUS_LABELS: Record<JobStatus, string> = {
  DRAFT: 'Draft',
  OPEN: 'Open',
  PAUSED: 'Paused',
  CLOSED: 'Closed',
};

/** Legal next statuses per current status (mirrors the backend machine). */
export const JOB_STATUS_TRANSITIONS: Record<JobStatus, JobStatus[]> = {
  DRAFT: ['OPEN'],
  OPEN: ['PAUSED', 'CLOSED'],
  PAUSED: ['OPEN', 'CLOSED'],
  CLOSED: ['OPEN'],
};
