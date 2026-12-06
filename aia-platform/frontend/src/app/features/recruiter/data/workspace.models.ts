/**
 * Frontend models of the application workspace API (phase P10). Mirrors
 * the backend WorkspaceDtos one-to-one: public ULIDs only, no internal
 * ids, no token material, and every number originates from an immutable
 * P9 score result.
 */

import { ApplicationStatus } from './candidate.models';
import { ScoreState, Verdict } from './scoring.models';

export type DecisionType = 'HIRE' | 'MAYBE' | 'NO_HIRE';

/** The workspace score state is the scoring engine's state — one source of truth. */
export type WorkspaceScoreState = ScoreState;

export interface WorkspaceCandidate {
  id: string;
  fullName: string;
  email: string;
  phone: string | null;
}

export interface WorkspaceJob {
  id: string;
  title: string;
  seniority: string | null;
}

export interface WorkspaceInvitation {
  status: string;
  expiresAt: string;
  sentAt: string | null;
}

export interface StepProgress {
  order: number;
  title: string;
  type: string;
  status: 'LOCKED' | 'AVAILABLE' | 'IN_PROGRESS' | 'COMPLETED' | 'EXPIRED';
  completedAt: string | null;
}

export interface WorkspaceAssessment {
  status: 'READY' | 'IN_PROGRESS' | 'COMPLETED' | 'EXPIRED';
  startedAt: string | null;
  completedAt: string | null;
  expiresAt: string | null;
  steps: StepProgress[];
}

export interface WorkspaceScoreSummary {
  state: WorkspaceScoreState;
  verdict: Verdict | null;
  overriddenVerdict: Verdict | null;
  totalPercent: number | null;
  totalRaw: number | null;
  totalMax: number | null;
  evaluatedPercent: number | null;
  skillCount: number;
  evaluatedSkillCount: number;
  pendingReviewCount: number;
  calculatedAt: string | null;
}

export interface DecisionView {
  id: string;
  decision: DecisionType;
  reason: string | null;
  decidedBy: string | null;
  createdAt: string;
}

export interface DecisionState {
  current: DecisionView | null;
  blocked: boolean;
  blockedReason: string | null;
}

export interface WorkspaceView {
  id: string;
  status: ApplicationStatus;
  source: string;
  createdAt: string;
  updatedAt: string | null;
  candidate: WorkspaceCandidate;
  job: WorkspaceJob;
  invitation: WorkspaceInvitation | null;
  assessment: WorkspaceAssessment | null;
  score: WorkspaceScoreSummary | null;
  decision: DecisionState;
  noteCount: number;
}

export interface NoteView {
  id: string;
  body: string;
  authorName: string | null;
  editable: boolean;
  createdAt: string;
  updatedAt: string | null;
}

export interface TimelineEvent {
  type: string;
  summary: string;
  detail: string | null;
  actorName: string | null;
  at: string;
}

export interface DecisionInput {
  decision: DecisionType;
  reason?: string | null;
  expectedCurrent?: string | null;
}

// ---------------------------------------------------------------------
// Job workspace applications area
// ---------------------------------------------------------------------

export interface JobApplicationMetrics {
  applications: number;
  completedAssessments: number;
  manualReviews: number;
  averageScorePercent: number | null;
  hired: number;
  rejected: number;
}

export interface ApplicationRowView {
  id: string;
  candidateName: string;
  candidateEmail: string;
  status: ApplicationStatus;
  assessmentStatus: string | null;
  lastActivityAt: string | null;
  scoreState: WorkspaceScoreState | null;
  scorePercent: number | null;
  verdict: Verdict | null;
  decision: DecisionType | null;
  createdAt: string;
}

export type WorkspaceListSort =
  | 'createdAt'
  | 'candidateName'
  | 'lastActivity'
  | 'completedAt'
  | 'score'
  | 'reviewFirst';

export interface WorkspaceListQuery {
  page?: number;
  size?: number;
  sort?: WorkspaceListSort;
  direction?: 'asc' | 'desc';
  status?: ApplicationStatus;
  q?: string;
  assessment?: 'NONE' | 'READY' | 'IN_PROGRESS' | 'COMPLETED' | 'EXPIRED';
  decision?: 'NONE' | DecisionType;
  needsReview?: boolean;
  minScore?: number;
  maxScore?: number;
}

// ---------------------------------------------------------------------
// Presentation maps
// ---------------------------------------------------------------------

/** Human labels for decisions. */
export const DECISION_LABELS: Record<DecisionType, string> = {
  HIRE: 'Hire',
  MAYBE: 'Maybe',
  NO_HIRE: 'No hire',
};

/** `rc-badge--*` modifier per decision (meaning-only color). */
export const DECISION_BADGES: Record<DecisionType, string> = {
  HIRE: 'rc-badge--open',
  MAYBE: 'rc-badge--paused',
  NO_HIRE: 'rc-badge--closed',
};

/** Human labels for the assessment session status. */
export const ASSESSMENT_STATUS_LABELS: Record<string, string> = {
  READY: 'Ready to start',
  IN_PROGRESS: 'In progress',
  COMPLETED: 'Completed',
  EXPIRED: 'Expired',
};

/** Human labels for the workspace score state ("evaluation completeness"). */
export const SCORE_STATE_LABELS: Record<WorkspaceScoreState, string> = {
  NOT_STARTED: 'Not evaluated yet',
  COMPLETED: 'Evaluation complete',
  MANUAL_REVIEW_REQUIRED: 'Manual review required',
  FAILED: 'Evaluation failed',
};

/** `rc-badge--*` modifier per score state. */
export const SCORE_STATE_BADGES: Record<WorkspaceScoreState, string> = {
  NOT_STARTED: 'rc-badge--draft',
  COMPLETED: 'rc-badge--open',
  MANUAL_REVIEW_REQUIRED: 'rc-badge--paused',
  FAILED: 'rc-badge--closed',
};
