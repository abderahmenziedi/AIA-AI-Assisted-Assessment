# 10 - Application / Candidate Workspace

Phase P10 is an **integration phase**: it composes the existing candidate
(P6), session (P7), execution (P8) and scoring (P9) modules into one
coherent recruiter decision surface — the candidate workspace — and adds
only the two record types that genuinely did not exist yet: internal
application notes and the append-only hiring decision history.

Core philosophy: less noise, more signal. Every score has evidence, every
decision has context, every action is auditable.

## 1. Scope

- `workspace` backend module: workspace read model, derived timeline,
  application notes, append-only decisions, enriched job application list
  with honest metrics.
- Recruiter APIs under
  `/api/v1/orgs/{orgId}/applications/{applicationId}/…` (workspace,
  timeline, notes, decisions) and
  `/jobs/{jobId}/applications/…` (workspace list, metrics).
- Migration `V9__application_workspace.sql`: `application_notes`,
  `application_decisions` + the `APPLICATION_NOTE_READ`,
  `APPLICATION_NOTE_WRITE`, `DECISION_MAKE` permissions.
- Frontend: the canonical candidate workspace at
  `/recruiter/applications/:applicationId` (header, summary, pipeline
  progress, skills, evidence explorer, notes, decision panel, timeline)
  and the reworked Applications area of the Job Workspace.

Out of scope (explicitly): analytics dashboards, fraud signals, offer
management, interview scheduling. The workspace **never** re-implements
scoring, session or evidence logic — every number it serves comes from
the P7–P9 tables through their own repositories.

## 2. Architecture

```
workspace  (P10)                      ── integration layer, nothing
  ├── api/          ApplicationWorkspaceController + WorkspaceDtos
  ├── application/  WorkspaceQueryService   (composed read + list)
  │                 TimelineService         (derived event merge)
  │                 NoteService             (notes CRUD, author-only edit)
  │                 DecisionService         (append-only decisions + guards)
  ├── domain/       ApplicationNote, ApplicationDecision, DecisionType
  └── infrastructure/ ApplicationNoteRepository,
                      ApplicationDecisionRepository,
                      JobApplicationSearchRepository (enriched list)
```

Dependency direction: `workspace → candidate / session / scoring /
question / common`. Nothing depends on the workspace module, so the
module graph stays acyclic (enforced by ArchUnit).

The workspace read (`GET …/workspace`) is one composed query set: the
application + candidate + job (through the existing tenant-isolated
`ApplicationService.requireApplication`), the latest invitation, the
assessment session with its **snapshotted** pipeline steps, a compact
projection of the latest immutable P9 score result, the current decision
with availability, and the note count. The full score breakdown and
evidence stay on the P9 endpoints — the frontend calls them directly and
nothing is duplicated.

## 3. Score integration (P9, reused)

The summary carries `state` (`NOT_STARTED`, `COMPLETED`,
`MANUAL_REVIEW_REQUIRED`, `FAILED` — the states a persisted result can
actually be in), the verdict, the override if any, totals, evaluation
completeness (`evaluatedPercent`, `evaluatedSkillCount / skillCount`,
`pendingReviewCount`) and the calculation timestamp. When no session
exists the whole score block is `null` and the UI says "Not evaluated
yet" — **never 0%**.

Manual review runs through the P9 services untouched: the workspace UI
submits the rubric to the P9 `manual-evaluation` endpoint, then triggers
the P9 recalculation, then refreshes score, evidence, workspace and
timeline. Nothing bypasses `RubricEvaluationService` or
`ScoreCalculationService`.

## 4. Notes

`application_notes` (V9): `public_id` (ULID), `org_id`, `application_id`,
`author_user_id`, `body` (≤ 4000 chars), `created_at`, `updated_at`.

- Recruiter-internal — never serialized into any candidate-facing
  response (the candidate surface authenticates by invitation token and
  has no route to notes at all).
- A note is a signed statement: **only its author** can edit or delete
  it, regardless of role (`403 NOTE_NOT_EDITABLE` otherwise). `NoteView`
  carries an `editable` flag so the UI only offers actions the backend
  would accept.
- Reads require `APPLICATION_NOTE_READ` (all four system roles), writes
  `APPLICATION_NOTE_WRITE` (all four roles — interviewers legitimately
  leave evaluation notes).
- Audited as `APPLICATION_NOTE_CREATED / _UPDATED / _DELETED` — metadata
  carries public ids only, never the note text.

## 5. Decisions

`application_decisions` (V9) is **append-only**: rows are only ever
inserted; the current decision is the row with the highest id; history
is never mutated or deleted. Columns: `public_id`, `org_id`,
`application_id`, `decision` (`HIRE | MAYBE | NO_HIRE`), `reason`
(≤ 1000, nullable), `actor_user_id`, `created_at`.

Guard rails in `DecisionService.decide` (all server-side):

1. `NO_HIRE` requires a reason → `422 DECISION_REASON_REQUIRED`.
2. A score currently in `MANUAL_REVIEW_REQUIRED` blocks decisions →
   `409 DECISION_BLOCKED` ("Decision unavailable until required
   evaluations are completed."). The same rule feeds the
   `DecisionState.blocked` flag of the workspace read so the UI explains
   instead of failing.
3. Optimistic concurrency: the request carries `expectedCurrent` (the
   decision the recruiter was looking at, `"NONE"` when none). A
   mismatch → `409 DECISION_CONFLICT` — two recruiters can never
   silently overwrite each other.
4. Recording the identical current decision again → `409` (no no-op
   history spam).

`DECISION_MAKE` is granted to OWNER / ADMIN / RECRUITER (not
INTERVIEWER). Audited as `APPLICATION_DECISION_MADE` with the decision
value and the previous one — the free-text reason stays
recruiter-internal and out of the audit trail.

The decision is deliberately **not** an application status: the
`applications.status` lifecycle (APPLIED → INVITED → ACCEPTED /
WITHDRAWN) keeps describing process participation, exactly as designed in
P6 ("hiring outcomes live in the future decisions table").

## 6. Timeline

`GET …/timeline` derives events from **real persisted records only** —
nothing is fabricated and no second event store exists:

| Source                      | Events                                          |
|-----------------------------|--------------------------------------------------|
| application row + audit     | `APPLICATION_CREATED`, `STATUS_CHANGED`          |
| invitations                 | `INVITATION_SENT / _ACCEPTED / _REVOKED / _EXPIRED` |
| assessment session          | `ASSESSMENT_STARTED / _COMPLETED / _EXPIRED`     |
| score results (immutable)   | `SCORE_CALCULATED` / `SCORE_RECALCULATED`        |
| manual evaluations          | `MANUAL_EVALUATION`                              |
| verdict overrides           | `VERDICT_OVERRIDDEN`                             |
| decisions                   | `DECISION_MADE`                                  |
| notes                       | `NOTE_ADDED`                                     |

Events are merged newest-first; actors are resolved through the existing
`UserDirectory` port (safe read-only names, no identity internals).

## 7. Stage movement

Stage movement reuses the existing application lifecycle unchanged: the
workspace header offers only the transitions
`ApplicationStatus.canTransitionTo` allows, the server re-validates
(`409` on an invalid transition), the change is audited
(`APPLICATION_STATUS_CHANGED`) and withdrawal keeps revoking active
invitations — all P6 behavior, reused not rebuilt. The assessment's own
progress is displayed from the **snapshotted** session steps
(`SessionStep`), never from a hardcoded stage list.

## 8. Enriched job application list + metrics

`GET /jobs/{jobId}/applications/workspace` is server-side filtered,
sorted and paginated (`JobApplicationSearchRepository`, JPQL over the
existing tables with correlated "latest row" subqueries — no N+1):

- Row: candidate, status, assessment status, last activity, latest score
  (state / percent / verdict), current decision.
- Filters: `status`, `q` (name/email), `assessment`
  (`NONE|READY|IN_PROGRESS|COMPLETED|EXPIRED`), `decision`
  (`NONE|HIRE|MAYBE|NO_HIRE`), `needsReview`, `minScore`, `maxScore`.
- Sorts (whitelisted): `createdAt`, `candidateName`, `lastActivity`,
  `completedAt`, `score`, `reviewFirst` — nulls last on the enriched
  keys so unevaluated applications never fake a position.

`GET /jobs/{jobId}/applications/metrics` returns only honestly computable
aggregates: application count, completed assessments, pending manual
reviews, average current score, hired / rejected (current decisions).
Advanced analytics stay a later phase.

## 9. API contracts

| Method | Path | Permission |
|---|---|---|
| GET | `/orgs/{orgId}/applications/{id}/workspace` | `CANDIDATE_READ` |
| GET | `/orgs/{orgId}/applications/{id}/timeline` | `CANDIDATE_READ` |
| GET | `/orgs/{orgId}/applications/{id}/notes` | `APPLICATION_NOTE_READ` |
| POST | `/orgs/{orgId}/applications/{id}/notes` | `APPLICATION_NOTE_WRITE` |
| PATCH | `/orgs/{orgId}/applications/{id}/notes/{noteId}` | `APPLICATION_NOTE_WRITE` + author |
| DELETE | `/orgs/{orgId}/applications/{id}/notes/{noteId}` | `APPLICATION_NOTE_WRITE` + author |
| GET | `/orgs/{orgId}/applications/{id}/decisions` | `CANDIDATE_READ` |
| POST | `/orgs/{orgId}/applications/{id}/decision` | `DECISION_MAKE` |
| GET | `/orgs/{orgId}/jobs/{jobId}/applications/workspace` | `CANDIDATE_READ` |
| GET | `/orgs/{orgId}/jobs/{jobId}/applications/metrics` | `CANDIDATE_READ` |

All endpoints are documented in OpenAPI with security requirements and
404/403/409/422 responses. Error codes added in P10:
`NOTE_NOT_EDITABLE`, `DECISION_REASON_REQUIRED`, `DECISION_BLOCKED`,
`DECISION_CONFLICT`.

## 10. Security & tenant isolation

Every endpoint requires authentication, a permission and the validated
org context; every lookup resolves the application (or job) **inside**
the caller's organization (`application → job → organization`). A
foreign id is indistinguishable from a missing one (404, no existence
hints); a foreign org path fails outright (403). Responses carry public
ULIDs, names and states only — no internal ids, no token material, no
security metadata. Candidate-facing responses (invitation-token surface)
have no route to notes, decisions, verdicts or recruiter identities.

## 11. Frontend

`frontend/src/app/features/recruiter/application-workspace/`:

- `application-workspace-page` — shell: header (identity, status badges,
  current stage, move menu, actions), summary card (score / verdict /
  evaluation completeness / decision), pipeline progress from the real
  snapshotted steps, clickable skill cards.
- `application-workspace.store` — one injectable signal store per page:
  parallel initial load (workspace + P9 score + notes + timeline), lazy
  evidence load on first drill-down, all write flows (notes, decisions,
  rubric → P9 recalculate → refresh).
- `evidence-explorer` — SKILL → QUESTION → ANSWER → EVALUATION →
  EVIDENCE: skill filter chips, expandable question rows, frozen answer
  preview (QCM labels / text / code), rule detail, code-run summaries,
  and the rubric editor for reviewable questions.
- `recruiter-notes` — professional notes list + composer; edit/delete
  only on own notes; inline delete confirmation.
- `decision-panel` — current decision with context, HIRE / MAYBE /
  NO_HIRE behind an accessible confirmation dialog (reason required for
  NO_HIRE, recommended otherwise, `expectedCurrent` guard), blocked
  notice while review is pending, append-only history.
- `application-timeline` — quiet chronology with typed dots (color never
  the only signal).

UX decisions: skeletons mirror the final layout; empty states are honest
("Not evaluated yet", "No recruiter notes yet", "No activity recorded
yet"); errors reuse the `ErrorEnvelope` → `ApiError` mapping and the
existing notification service; the dialog and drawers trap Escape and
restore focus; `prefers-reduced-motion` disables the transitions. The
Job Workspace "Candidates" tab became the **Applications** area: metrics
strip, enriched columns, server-side search/filters/sort presets
(highest/lowest score, recent activity, recently completed, manual
review first) and row links into the workspace; invitation management
stays available through the lazily loaded row expansion.

## 12. Tests & validation

- Backend: `ApplicationWorkspaceTest` — composed read, timeline, notes
  CRUD + author-only rules, decision guards (reason, blocking, conflict,
  identical), enriched list filters/sorts, metrics, RBAC, tenant
  isolation (404/403), audit events. Full `mvnw verify` green
  (tests, Checkstyle, SpotBugs, JaCoCo, ArchUnit).
- Frontend: `application-workspace-page.spec.ts` (rendering, no-0%,
  skills → evidence, rubric → recalculation, notes, decision dialog +
  validation + conflict, blocked state, stage movement, error state) and
  the reworked `candidates-tab.spec.ts` (enriched rows, metrics,
  server-side filters/sorts, workspace links, lazy invitation flow).
- Live validation: `infrastructure/scripts/live-validation-p10.ps1` —
  38 checks against the real Docker stack, all passing.
