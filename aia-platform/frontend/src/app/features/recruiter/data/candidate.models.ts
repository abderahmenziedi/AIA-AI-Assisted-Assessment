/**
 * Frontend models of the candidate / application / invitation API (phase
 * P3/P4). These mirror the backend DTOs one-to-one; ids are public ULIDs
 * and token material never appears outside the direct create/resend
 * response (`InvitationView.invitationUrl`).
 */

export type ApplicationStatus = 'APPLIED' | 'INVITED' | 'ACCEPTED' | 'WITHDRAWN';

export type ApplicationSource = 'RECRUITER';

export type InvitationStatus = 'PENDING' | 'SENT' | 'OPENED' | 'CONSUMED' | 'EXPIRED' | 'REVOKED';

/** Current-invitation filter of the job candidate list. */
export type InvitationFilter = 'ACTIVE' | 'CONSUMED' | 'EXPIRED' | 'REVOKED' | 'NONE';

export interface CandidateSummary {
  id: string;
  fullName: string;
  email: string;
  applicationCount: number;
  lastActivityAt: string | null;
  createdAt: string;
}

export interface CandidateDetail {
  id: string;
  fullName: string;
  email: string;
  phone: string | null;
  createdAt: string;
  applications: ApplicationView[];
}

export interface CandidateStats {
  candidates: number;
  pendingInvitations: number;
  acceptedApplications: number;
}

export interface ApplicationView {
  id: string;
  candidate: { id: string; fullName: string; email: string };
  job: { id: string; title: string };
  status: ApplicationStatus;
  source: ApplicationSource;
  invitation: InvitationSummary | null;
  createdAt: string;
  updatedAt: string | null;
}

/** Latest invitation of an application — effective status, no token data. */
export interface InvitationSummary {
  id: string;
  status: InvitationStatus;
  expiresAt: string;
  sentAt: string | null;
}

export interface CreateApplicationInput {
  email: string;
  fullName: string;
  phone?: string | null;
}

export interface JobApplicationCount {
  jobId: string;
  count: number;
}

/**
 * Recruiter view of one invitation. `invitationUrl` is non-null only in
 * the direct response of a create/resend call — it is never stored and
 * can never be shown again.
 */
export interface InvitationView {
  id: string;
  applicationId: string;
  status: InvitationStatus;
  expiresAt: string;
  sentAt: string | null;
  openedAt: string | null;
  consumedAt: string | null;
  revokedAt: string | null;
  createdAt: string;
  invitationUrl: string | null;
}

export interface CandidateListQuery {
  page?: number;
  size?: number;
  sort?: 'createdAt' | 'fullName' | 'email';
  direction?: 'asc' | 'desc';
  q?: string;
}

export interface JobApplicationListQuery {
  page?: number;
  size?: number;
  sort?: 'createdAt' | 'updatedAt' | 'candidateName';
  direction?: 'asc' | 'desc';
  status?: ApplicationStatus;
  invitation?: InvitationFilter;
  q?: string;
}

/** Human labels for application statuses. */
export const APPLICATION_STATUS_LABELS: Record<ApplicationStatus, string> = {
  APPLIED: 'Applied',
  INVITED: 'Invited',
  ACCEPTED: 'Accepted',
  WITHDRAWN: 'Withdrawn',
};

/** Human labels for invitation statuses. */
export const INVITATION_STATUS_LABELS: Record<InvitationStatus, string> = {
  PENDING: 'Pending',
  SENT: 'Sent',
  OPENED: 'Opened',
  CONSUMED: 'Accepted',
  EXPIRED: 'Expired',
  REVOKED: 'Revoked',
};

/** `rc-badge--*` modifier per application status (meaning-only color). */
export const APPLICATION_STATUS_BADGES: Record<ApplicationStatus, string> = {
  APPLIED: 'rc-badge--draft',
  INVITED: 'rc-badge--active-version',
  ACCEPTED: 'rc-badge--open',
  WITHDRAWN: 'rc-badge--archived',
};

/** `rc-badge--*` modifier per invitation status. */
export const INVITATION_STATUS_BADGES: Record<InvitationStatus, string> = {
  PENDING: 'rc-badge--draft',
  SENT: 'rc-badge--draft',
  OPENED: 'rc-badge--paused',
  CONSUMED: 'rc-badge--open',
  EXPIRED: 'rc-badge--closed',
  REVOKED: 'rc-badge--closed',
};

/** Invitation statuses in which the token is still usable. */
export const ACTIVE_INVITATION_STATUSES: InvitationStatus[] = ['PENDING', 'SENT', 'OPENED'];

export function isInvitationActive(invitation: InvitationSummary | null): boolean {
  return (
    invitation !== null &&
    ACTIVE_INVITATION_STATUSES.includes(invitation.status) &&
    new Date(invitation.expiresAt).getTime() > Date.now()
  );
}
