/**
 * Analytics API shapes (phase P11) — mirrors of the backend
 * `AnalyticsDtos`. Nullable fields mean "no data for this metric";
 * the UI renders them as "—" or "No data", never as a fabricated 0.
 */

export interface AnalyticsPeriod {
  from: string;
  to: string;
}

export interface AnalyticsComparison {
  applications: number;
  completed: number;
  averageScore: number | null;
}

export interface CompletionTime {
  completedCount: number;
  averageSeconds: number | null;
  medianSeconds: number | null;
  p90Seconds: number | null;
}

export interface AnalyticsOverview {
  period: AnalyticsPeriod;
  hasAnyData: boolean;
  applications: number;
  invited: number;
  started: number;
  completed: number;
  expired: number;
  evaluated: number;
  manualReviewPending: number;
  decided: number;
  completionRate: number | null;
  evaluationRate: number | null;
  decisionRate: number | null;
  averageScore: number | null;
  completionTime: CompletionTime;
  previousPeriod: AnalyticsComparison;
}

export interface FunnelStage {
  key: string;
  label: string;
  count: number;
  conversionPercent: number | null;
}

export interface StepStat {
  order: number;
  title: string;
  type: string;
  reached: number;
  completed: number;
}

export interface AnalyticsFunnel {
  period: AnalyticsPeriod;
  stages: FunnelStage[];
  steps: StepStat[] | null;
}

export interface ScoreBucket {
  label: string;
  fromInclusive: number;
  toInclusive: number;
  count: number;
}

export interface TrendPoint {
  weekStart: string;
  averageScore: number;
  count: number;
}

export interface ScoreAnalytics {
  period: AnalyticsPeriod;
  evaluatedApplications: number;
  averageScore: number | null;
  buckets: ScoreBucket[];
  trend: TrendPoint[];
}

export interface DecisionAnalytics {
  period: AnalyticsPeriod;
  decided: number;
  hire: number;
  maybe: number;
  noHire: number;
  hireRate: number | null;
  noHireRate: number | null;
  decisionRate: number | null;
}

export interface SkillRow {
  slug: string;
  name: string;
  averagePercent: number | null;
  evaluatedCount: number;
}

export interface SkillAnalytics {
  period: AnalyticsPeriod;
  skills: SkillRow[];
}

export interface ActivityItem {
  at: string;
  type: 'ASSESSMENT_COMPLETED' | 'DECISION_MADE' | 'INVITATION_SENT' | 'SCORE_CALCULATED';
  candidateName: string;
  jobTitle: string;
  detail: string;
}

export interface JobPerformanceRow {
  id: string;
  title: string;
  status: string;
  applications: number;
  completed: number;
  completionRate: number | null;
  evaluated: number;
  averageScore: number | null;
  manualReviews: number;
  hired: number;
  rejected: number;
  lastActivityAt: string | null;
}

/** Date presets of the analytics toolbar (default: last 30 days). */
export type DateRangePreset = 'today' | '7d' | '30d' | '90d' | 'year' | 'custom';

export const DATE_PRESET_LABELS: Record<DateRangePreset, string> = {
  today: 'Today',
  '7d': 'Last 7 days',
  '30d': 'Last 30 days',
  '90d': 'Last 90 days',
  year: 'This year',
  custom: 'Custom',
};

export type JobTableSort = 'applications' | 'completion' | 'score' | 'hires' | 'recent';

/** Shared query of every analytics endpoint. */
export interface AnalyticsQuery {
  from?: string;
  to?: string;
  jobId?: string;
}
