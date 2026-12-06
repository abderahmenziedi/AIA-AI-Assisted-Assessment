/**
 * Frontend models of the organization API (settings surface, P14).
 * They mirror the backend DTOs one-to-one; ids are public ULIDs.
 */

/** Safe member projection (backend MemberQueryService.MemberView). */
export interface MemberView {
  /** Public ULID of the member's user account (null if unresolved). */
  userId: string | null;
  fullName: string | null;
  email: string | null;
  /** Organization role name: OWNER | ADMIN | RECRUITER | INTERVIEWER. */
  role: string;
  /** Membership lifecycle state (e.g. ACTIVE). */
  status: string;
  /** ISO timestamp of membership creation (UTC). */
  joinedAt: string;
}

/** Response of PATCH /orgs/{orgId}. */
export interface OrganizationView {
  id: string;
  name: string;
  slug: string;
}

/** Human labels for organization roles. */
export const ORG_ROLE_LABELS: Record<string, string> = {
  OWNER: 'Owner',
  ADMIN: 'Admin',
  RECRUITER: 'Recruiter',
  INTERVIEWER: 'Interviewer',
};

/** `rc-badge--*` modifier per organization role (meaning-only color). */
export const ORG_ROLE_BADGES: Record<string, string> = {
  OWNER: 'rc-badge--active-version',
  ADMIN: 'rc-badge--open',
  RECRUITER: 'rc-badge--draft',
  INTERVIEWER: 'rc-badge--paused',
};
