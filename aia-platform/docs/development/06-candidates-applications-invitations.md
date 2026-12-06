# 06 — Candidates, Applications & Secure Invitations

## 1. Scope

Prompt 06 delivers the candidate lifecycle that bridges Jobs/Pipelines to
the future assessment engine:

- a dedicated `candidate` module (api / application / domain / infrastructure),
- global candidate identities (normalized unique email, no org column),
- tenant-scoped applications linking candidate ↔ job, unique per pair,
- single-use assessment invitations secured by SHA-256-hashed tokens,
- the platform's first public (unauthenticated) candidate surface:
  invitation resolution + acceptance by raw token,
- recruiter UI: job Candidates tab, org-wide candidate list, candidate
  detail, invitation panel (create / copy link / resend / revoke),
- real counts everywhere placeholders existed (job lists, dashboard).

Explicitly out of scope (later phases): assessment sessions, QCM/QROC/code
execution, scoring, reports, fraud detection, real email providers.

## 2. Database model (`V5__candidates_applications_invitations.sql`)

| Table | Purpose |
| --- | --- |
| `candidates` | Global person record: unique normalized `email`, `full_name`, optional `phone`, optional future `user_id` link; soft-delete column reserved |
| `applications` | Tenant row (`org_id`) linking `job_id` + `candidate_id`; `status`, `source`; **unique `(job_id, candidate_id)`** |
| `invitations` | Tenant row per application: unique `token_hash` (SHA-256 hex, `VARCHAR(64)`), `status`, `expires_at`, `sent_at`, `opened_at`, `consumed_at`, `revoked_at`, `created_by` |

Design rules applied:

- **Candidates are platform-global**, not org rows. An organization only
  "sees" a candidate through its own applications — every recruiter query
  joins through `applications.org_id`. This keeps tenant isolation strict
  while allowing one person to apply at several organizations without
  duplicate identities (and prepares a future candidate profile).
- Reapplication policy: `unique(job_id, candidate_id)` — a second add of
  the same email to the same job returns 409 `APPLICATION_EXISTS`. The
  recruiter can instead reopen a `WITHDRAWN` application. Historical
  reapplication (new attempt after completion) is deferred to the session
  phase where "attempt" becomes a first-class concept.
- Indexes: candidate email (unique), applications by `(org_id, job_id)`
  and by `candidate_id`, invitations by token hash (unique), by
  application, and by `(status, expires_at)` for expiry sweeps.
- V1–V4 migrations untouched.

## 3. Lifecycles

**Application** (`ApplicationStatus`): `APPLIED → INVITED → ACCEPTED`,
plus `WITHDRAWN` reachable from any pre-terminal state and re-openable to
`APPLIED` (the only recruiter-driven backward transition). Acceptance only
happens through invitation consumption — recruiters cannot set `ACCEPTED`
manually. The lifecycle is intentionally minimal; session-era states
(in-progress, completed, hired…) belong to Prompt 07+.

**Invitation** (`InvitationStatus`): `PENDING → SENT → OPENED → CONSUMED`
with `EXPIRED` and `REVOKED` as terminal exits from any active state.
Expiry is evaluated lazily (`effectiveStatus(now)`) on every read and
persisted opportunistically; the `consume` operation is a single guarded
UPDATE (`status IN active AND expires_at > now`), so double-acceptance is
impossible even under concurrency.

Invariants enforced in services (and covered by tests):

- at most **one active invitation per application** — creating a second
  returns 409 `INVITATION_ALREADY_ACTIVE`; resend revokes the previous
  invitation and issues a fresh token (Option A of the spec);
- a revoked/expired/consumed invitation can never become active again;
- withdrawing an application revokes its live invitation;
- an `ACCEPTED` application cannot be re-invited;
- invitations cannot be created for archived jobs' applications.

## 4. Token security

`InvitationTokens` centralizes all token material:

- raw token = 32 CSPRNG bytes, URL-safe Base64 (43 chars, 256 bits of
  entropy) — never derived from any id;
- **only the SHA-256 hex digest is persisted or compared**; the raw token
  exists in memory just long enough to build the URL;
- the URL (`{aia.public-base-url}/candidate/invitations/{token}`) is
  returned **once** in the create/resend response; subsequent reads expose
  metadata only;
- `aia.public-base-url` comes from `AIA_PUBLIC_BASE_URL` (local default
  `http://localhost:4200`; **required** in `application-prod.yml`);
- the dev delivery adapter (`InvitationLogNotifier`) logs the link only
  when `aia.invitations.log-links=true`, which is enabled solely in
  `application-local.yml` and forced off in prod;
- unknown/foreign tokens return 404 with a neutral body — resolution never
  confirms whether an invitation ever existed.

## 5. API surface

Recruiter endpoints, tenant-checked against the authenticated membership,
DTO-only, under `/api/v1/orgs/{orgId}/…`:

```
GET  /candidates                    CANDIDATE_READ   (page,size,search,sort)
GET  /candidates/stats              CANDIDATE_READ   (dashboard counters)
GET  /candidates/{candidateId}      CANDIDATE_READ   (identity + org applications)

POST /jobs/{jobId}/applications     CANDIDATE_MANAGE (find-or-create candidate by email)
GET  /jobs/{jobId}/applications     CANDIDATE_READ   (page,size,search,status,invitation,sort)
GET  /applications/counts?jobIds=…  CANDIDATE_READ   (real job-card counts)
GET  /applications/{applicationId}  CANDIDATE_READ
PATCH /applications/{applicationId} CANDIDATE_MANAGE (WITHDRAWN / reopen to APPLIED)

POST /applications/{id}/invitations CANDIDATE_MANAGE (expiresInDays 1–90, default 7)
GET  /applications/{id}/invitations CANDIDATE_READ
POST /invitations/{id}/resend       CANDIDATE_MANAGE
POST /invitations/{id}/revoke       CANDIDATE_MANAGE
```

Public endpoints (explicitly `permitAll` in `SecurityConfig`, marked as
unauthenticated in OpenAPI):

```
GET  /api/v1/candidate/invitations/{token}         resolve (marks OPENED)
POST /api/v1/candidate/invitations/{token}/accept  atomic consume → application ACCEPTED
```

The public response (`InvitationPublicResponse`) contains only:
organization name, job title, candidate display name, expiry, and an
assessment preview (step count + estimated duration derived from the
active pipeline). No internal ids, no questions, no recruiter data.

## 6. RBAC & tenancy

- Permissions reuse the existing catalog: `CANDIDATE_READ` (all member
  roles that can view hiring data) and `CANDIDATE_MANAGE` (mutations).
  No new role checks; `@PreAuthorize("hasAuthority(…)")` as everywhere.
- All repository reads are org-scoped; a valid ULID from another
  organization 404s (no existence leaking), matching Prompt 04/05
  conventions. Candidates are only resolvable when they have at least one
  application in the caller's org.
- `orgId`, actor id and `createdBy` always come from `CurrentContext` —
  never from request bodies.

## 7. Rate limiting

Reuses the existing Redis fixed-window limiter (`RateLimiterService`),
three new rules in `application.yml`:

| Rule | Default | Scope |
| --- | --- | --- |
| `invitation-lookup-ip` | 60 / 15 min | public token resolution, per IP |
| `invitation-accept-ip` | 15 / 15 min | public acceptance, per IP |
| `invitation-resend-user` | 30 / 1 h | recruiter resend, per user |

## 8. Audit events

Recorded through the existing `AuditService` with server-derived
actor/org: `CANDIDATE_CREATED`, `APPLICATION_CREATED`,
`APPLICATION_STATUS_CHANGED`, `INVITATION_CREATED`, `INVITATION_OPENED`,
`INVITATION_ACCEPTED`, `INVITATION_RESENT`, `INVITATION_REVOKED`,
`INVITATION_EXPIRED`. Public-endpoint events (opened/accepted) are
recorded without an actor user. Audit payloads carry public ids and
expiry metadata — **never token material**.

## 9. Email delivery abstraction

`InvitationNotificationPort` (hexagonal port) decouples the domain from
delivery. The only adapter today is `InvitationLogNotifier` (dev): it logs
recipient/job/expiry always, and the link only under the local profile
flag. A future prompt can add an SMTP/provider adapter without touching
`InvitationService`.

## 10. Frontend architecture

Recruiter (under `features/recruiter/`, standalone components, signals,
OnPush, shared `rc-*` primitives):

- `data/candidate.models.ts` + `candidates.api.ts` / `applications.api.ts`
  / `invitations.api.ts` — typed API clients mirroring the DTOs.
- `job-workspace/candidates-tab` — the Candidates tab is now real:
  debounced search, status/invitation filters, inline "Add candidate" form
  (full name + email), paginated table, per-row expandable
  `invitation-panel`.
- `candidates/invitation-panel` — shared panel used in the job tab and the
  candidate detail page: shows the latest invitation status/expiry,
  create/resend with expiration presets, one-time link display with
  copy-to-clipboard, revoke with confirmation.
- `candidates/candidates-list-page` (`/recruiter/candidates`) and
  `candidates/candidate-detail-page` (`/recruiter/candidates/:candidateId`)
  — org-wide list with search/pagination and the per-candidate view of all
  applications; future assessment sections show honest "Not assessed yet"
  placeholders.
- Jobs list and dashboard now show **real** application counts and
  candidate/invitation stats (`/applications/counts`, `/candidates/stats`).

Candidate (under `features/candidate/`, mobile-first, no recruiter
chrome — the app shell renders brand-only chrome on public surfaces):

- `invitation/invitation-page` (`/candidate/invitations/:token`) —
  resolves the token, shows organization, job, assessment preview, expiry
  and preparation checklist, and offers acceptance; dedicated polished
  states for invalid, expired, revoked, already-used and network errors
  with a retry action.

## 11. Security review (performed)

- No raw token in MySQL (verified live against the DB by hash lookup);
  no raw token in non-local logs.
- Cross-tenant candidate/application/invitation access 404s; foreign
  membership 403s (tested in `CandidateSecurityTest`).
- Enumeration: unknown tokens and foreign resources return identical
  neutral 404s; public payloads contain no internal ids.
- Expired, revoked and consumed tokens are rejected at accept time by the
  guarded UPDATE, not just by UI state.
- Public endpoints are rate-limited per IP; resend per user.

## 12. Tests

Backend (all green under `mvnw verify`): `CandidateApplicationApiTest`
(creation, email normalization + identity reuse, duplicate application
409, search/filter/pagination, candidate list/detail, status transitions,
counts/stats), `InvitationLifecycleTest` (hashing, one-active-invitation
rule, public resolve marks OPENED, atomic accept, expired/revoked/used
rejection, resend supersedes, withdrawal revokes, audit trail),
`CandidateSecurityTest` (401/403/404 matrix, tenant isolation).

Frontend (all green): API clients, candidates list page, job candidates
tab (add flow, invitation create/copy/resend/revoke, one-time link
preserved across reloads), public invitation page (active, accepted,
expired, revoked, invalid, network error, accept flow), plus updated
jobs-list / overview / app-shell specs.

Live validation: `live-validation-p6.ps1` runs the full recruiter →
candidate → recruiter flow against real MySQL/Redis (tenants, jobs,
pipeline, candidate reuse, token security via direct DB inspection,
resend/revoke/expiry semantics, cross-tenant checks, audit rows, rate
limits, pagination, counts).

## 13. Important decisions

- **Global candidate identity, org-visible through applications** — no
  `org_id` on `candidates`; strict scoping happens at the application
  join. Avoids per-org duplicate people and prepares cross-org profiles.
- **Candidates are not Users** — no account, no password, no
  `role=CANDIDATE`. The invitation token *is* the access credential.
- **Resend = revoke + reissue** (Option A): exactly one live link at any
  time, simplest mental model for recruiters and cleanest audit trail.
- **Lazy expiry + guarded consume** instead of a scheduler: correctness
  does not depend on a background job; a sweep can be added later purely
  as hygiene.
- **Minimal application lifecycle** (`APPLIED/INVITED/ACCEPTED/WITHDRAWN`):
  session-era states arrive with the session engine that gives them
  meaning.

## 14. Future extension points

- Prompt 07: `Application → Session → Session Steps`; acceptance already
  leaves the application in the exact state the session engine consumes.
- Email provider adapter behind `InvitationNotificationPort`.
- Candidate profile enrichment (headline, location) if the product needs
  it — deliberately not added now.
- Scheduled expiry sweep + `INVITATION_EXPIRED` batch audit if analytics
  require eager status persistence.
