/**
 * Integrity (fraud-signal detection) models — mirror of the backend
 * IntegrityDtos. Alerts are decision-support evidence only: they never
 * alter deterministic scores, they surface context for the recruiter's
 * final decision.
 */

export type IntegritySeverity = 'LOW' | 'MEDIUM' | 'HIGH';
export type IntegrityAlertStatus = 'OPEN' | 'DISMISSED' | 'CONFIRMED';

export interface IntegrityAlertView {
  id: string;
  ruleType: string;
  severity: IntegritySeverity;
  status: IntegrityAlertStatus;
  count: number;
  createdAt: string;
  resolvedAt: string | null;
  resolutionNotes: string | null;
}

export interface SessionIntegrityView {
  sessionId: string;
  openAlerts: number;
  dismissedAlerts: number;
  confirmedAlerts: number;
  /** 0 = clean, 1 = signals observed, 2 = confirmed fraud. */
  riskLevel: 0 | 1 | 2;
  alerts: IntegrityAlertView[];
}

export interface IntegrityResolutionInput {
  decision: 'DISMISSED' | 'CONFIRMED';
  notes?: string;
}
