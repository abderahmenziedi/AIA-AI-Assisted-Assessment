/**
 * One audit trail entry, as served by GET /orgs/{orgId}/audit-logs. The
 * backend never returns metadata or internal row ids: an entry is the action,
 * who did it (display name, null for system actions), what it touched and
 * when.
 */
export interface AuditEntry {
  action: string;
  actorType: 'USER' | 'SYSTEM' | string;
  actorName: string | null;
  entityType: string | null;
  entityId: string | null;
  /** ISO timestamp (UTC). */
  createdAt: string;
  correlationId: string | null;
}

/** Plain-language labels for the audit actions shown in the console. */
const ACTION_LABELS: Record<string, string> = {
  USER_REGISTERED: 'Account created',
  LOGIN_SUCCESS: 'Signed in',
  LOGIN_FAILURE: 'Failed sign-in',
  LOGOUT: 'Signed out',
  TOKEN_REFRESH: 'Session renewed',
  TOKEN_REUSE_DETECTED: 'Reused session token detected',
  ACCOUNT_DISABLED: 'Account disabled',
  ACCOUNT_SUSPENDED: 'Account suspended',
  SSO_LOGIN_SUCCESS: 'Signed in with SSO',
  SSO_FAILURE: 'SSO sign-in failed',
  JOB_CREATED: 'Job created',
  JOB_UPDATED: 'Job updated',
  JOB_STATUS_CHANGED: 'Job status changed',
  JOB_ARCHIVED: 'Job archived',
  JOB_RESTORED: 'Job restored',
  PIPELINE_ACTIVATED: 'Pipeline activated',
  PIPELINE_VERSION_CREATED: 'Pipeline version created',
  PIPELINE_TEMPLATE_CREATED: 'Pipeline template saved',
  PIPELINE_TEMPLATE_DELETED: 'Pipeline template deleted',
  QUESTION_CREATED: 'Question created',
  QUESTION_PUBLISHED: 'Question published',
  QUESTION_ARCHIVED: 'Question archived',
  SKILL_CREATED: 'Skill created',
  CANDIDATE_CREATED: 'Candidate added',
  APPLICATION_CREATED: 'Application created',
  APPLICATION_STATUS_CHANGED: 'Application status changed',
  INVITATION_CREATED: 'Invitation sent',
  INVITATION_RESENT: 'Invitation resent',
  INVITATION_REVOKED: 'Invitation revoked',
  INVITATION_EXPIRED: 'Invitation expired',
  INVITATION_ACCEPTED: 'Invitation accepted',
  SESSION_CREATED: 'Assessment session created',
  SESSION_COMPLETED: 'Assessment completed',
  SESSION_EXPIRED: 'Assessment expired',
  CODE_RUN_COMPLETED: 'Code run completed',
  CODE_RUN_FAILED: 'Code run failed',
  SCORE_CALCULATED: 'Score calculated',
  SCORE_RECALCULATED: 'Score recalculated',
  MANUAL_SCORE_OVERRIDE: 'Verdict overridden',
  SCORING_CONFIG_UPDATED: 'Scoring configuration updated',
};

/** Human label for an audit action; unknown codes are shown as written. */
export function auditActionLabel(action: string): string {
  return ACTION_LABELS[action] ?? action.replace(/_/g, ' ').toLowerCase();
}
