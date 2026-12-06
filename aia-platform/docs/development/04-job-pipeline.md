# 04 — Job Management & Pipeline Builder

> Phase P2 implementation record. Baselines: `docs/architecture/01-product-system-architecture.md`
> (§7 domain model, §11 database architecture, §11.6 versioning, §11.10 deviations D3/D4)
> and `docs/development/03-identity-authentication.md` (tenant context, RBAC, audit).

## 1. Scope

Implemented in this phase:

- `Job` domain: create, list (paginated/filtered/sorted/searchable), retrieve, update,
  controlled status transitions, archive/restore
- `Pipeline` domain: one pipeline per job, **immutable versioning** (head/version pattern),
  draft editing, transactional activation, historical read-back
- Pipeline steps with structured fields (`order_idx`, `type`, `title`, `duration_sec`)
  plus reserved JSON for genuinely extensible configuration
- Pipeline templates: "save as template" (snapshot) + "create from template" (independent clone)
- Audit events for all job/pipeline mutations through the P1 audit infrastructure
- Recruiter Portal: Jobs list, Create Job, Job Workspace (Overview / Pipeline /
  Candidates / Analytics / Settings), visual Pipeline Builder

Explicitly **not** implemented: question bank, candidates, applications, sessions,
assessments, scoring, reports, analytics. Candidates/Analytics tabs are honest
"coming in a later phase" states — no fake data.

## 2. Database model (`V3__job_and_pipeline.sql`)

| Table | Purpose | Notes |
|---|---|---|
| `jobs` | Tenant-owned job openings | ULID `public_id`, `org_id` FK, `status`, orthogonal `archived_at`, `stack_json`, `salary_range_json`, `created_by` FK |
| `pipelines` | Head record, one per job | `job_id` **unique** (one pipeline per job), `active_version_id` FK → versions, `optimistic_lock` for concurrency |
| `pipeline_versions` | Immutable version history | Unique `(pipeline_id, version_no)`, status `DRAFT/PUBLISHED/ARCHIVED`, `published_at/by` |
| `pipeline_version_steps` | Ordered steps of one version | Unique `(pipeline_version_id, order_idx)`, `duration_sec > 0` check, `config_json` reserved |
| `pipeline_templates` | Reusable snapshots | `definition_json` snapshot; `org_id` nullable for future system templates |

Design choices:

- **No cascading deletes** except steps of a *deleted draft* version — published versions and
  their steps are never deleted, preserving historical evidence for reproducible scoring.
- `stack_json` / `salary_range_json` are JSON because they are value objects with no
  relational queries against them at this stage (architecture §11 JSON policy). Core
  queryable fields (`status`, `title`, `created_at`) stay relational and indexed.
- Indexes: `(org_id, status, archived_at)`, `(org_id, created_at)`, `(org_id, title)` cover
  the list/filter/search/sort paths.

## 3. Job lifecycle

```
DRAFT ──► OPEN ◄──► PAUSED
            │
            ▼
          CLOSED ──► (reopen) OPEN
```

- Transitions are enforced in the `Job` entity (`JobStatus.LEGAL_TRANSITIONS`);
  illegal ones return `409 INVALID_STATUS_TRANSITION`.
- **Archiving is orthogonal to status** (`archived_at` timestamp, not a status value):
  only `DRAFT` or `CLOSED` jobs can be archived; restore brings the job back with its
  previous status intact. Archived jobs reject all content/status/pipeline mutations
  (`409 JOB_ARCHIVED`).

## 4. API surface

All endpoints are tenant-scoped under `/api/v1/orgs/{orgId}/…`; the `orgId` path segment is
validated by the P1 `OrganizationContextFilter` against the caller's memberships before any
controller runs. Lookups are always `findByPublicIdAndOrgId` — a foreign ID yields `404`,
preventing IDOR and cross-tenant probing.

| Endpoint | Method | Permission |
|---|---|---|
| `/jobs` | POST | `JOB_CREATE` |
| `/jobs` (page, size≤100, sort=createdAt/updatedAt/title/status, direction, status, q, archived) | GET | `JOB_READ` |
| `/jobs/{jobId}` | GET | `JOB_READ` |
| `/jobs/{jobId}` | PATCH | `JOB_UPDATE` |
| `/jobs/{jobId}/status` | POST | `JOB_UPDATE` |
| `/jobs/{jobId}/archive`, `/restore` | POST | `JOB_DELETE` |
| `/jobs/{jobId}/pipelines` | POST | `PIPELINE_MANAGE` |
| `/jobs/{jobId}/pipelines` | GET | `PIPELINE_READ` |
| `/jobs/{jobId}/pipelines/{pipelineId}` | GET | `PIPELINE_READ` |
| `/jobs/{jobId}/pipelines/{pipelineId}/versions/{versionNo}` | GET | `PIPELINE_READ` |
| `/jobs/{jobId}/pipelines/{pipelineId}/draft` | PUT / DELETE | `PIPELINE_MANAGE` |
| `/jobs/{jobId}/pipelines/{pipelineId}/versions/{versionNo}/activate` | POST | `PIPELINE_MANAGE` |
| `/pipeline-templates` | GET / POST | `PIPELINE_READ` / `PIPELINE_MANAGE` |

DTOs (`CreateJobRequest`, `UpdateJobRequest`, `JobResponse`, `JobSummaryResponse`,
`PipelineDtos.*`, `PageResponse<T>`) are the only shapes crossing the API boundary — JPA
entities are never serialized. Bean Validation enforces title 3–160 chars, description
≤ 20 000, ≤ 30 stack tags, ISO-4217 currency, `min ≤ max` salary, enum-typed status/level.

## 5. Pipeline versioning & activation

Head/version pattern (architecture §11.6, deviation D4):

- `pipelines.active_version_id` points at the currently published version.
- Editing **never** touches a published version. `PUT …/draft` writes to the single
  `DRAFT` version, creating it (as `max(version_no) + 1`) if none exists.
- Activation (`POST …/versions/{n}/activate`) is one transaction: validate steps
  (≥ 1 step, contiguous unique ordering, positive durations, known types, titles present)
  → archive the previously published version → publish the draft → repoint
  `active_version_id` → audit `PIPELINE_ACTIVATED`. Failures return
  `422 PIPELINE_NOT_ACTIVATABLE` with field-level details.
- Published versions are immutable at three layers: entity guard
  (`409 VERSION_IMMUTABLE`), service routing (edits only ever address the draft), and the
  unique `(pipeline_id, version_no)` constraint.
- Concurrency: `@Version optimistic_lock` on the head record means two simultaneous
  activations/draft-saves cannot interleave — the loser gets `409 CONFLICT` (mapped from
  `ObjectOptimisticLockingFailureException`) and must reload. There is exactly one
  `active_version_id`, so "two active versions" is structurally impossible.

Step types (architecture catalog): `SCREENING`, `QCM`, `QROC`, `CODE`, `DEBUG`,
`SYSTEM_DESIGN`, `LIVE_CODING`, `CULTURE_FIT`. Steps describe what will happen later;
no assessment engines exist yet. Per-step weights intentionally do **not** live here —
they belong to the future scoring configuration (deviation D3).

## 6. Templates

- **Save as template**: snapshots the chosen version's steps into
  `pipeline_templates.definition_json` — a copy, never a shared reference.
- **Create from template**: pipeline creation accepts a `templateId`; steps are cloned
  into the new pipeline's draft. Mutating either side never affects the other
  (covered by `PipelineTemplateAndAuditTest`).

## 7. Audit events

`AuditService.recordEntityEvent` (same transaction as the mutation, so audit and change
commit or roll back together): `JOB_CREATED`, `JOB_UPDATED`, `JOB_STATUS_CHANGED`,
`JOB_ARCHIVED`, `JOB_RESTORED`, `PIPELINE_CREATED`, `PIPELINE_VERSION_CREATED`,
`PIPELINE_DRAFT_SAVED`, `PIPELINE_ACTIVATED`, `PIPELINE_TEMPLATE_CREATED`.
Actor, organization and entity references come exclusively from `CurrentContext` /
server-side entities — client payloads cannot forge them.

## 8. Frontend architecture

```
features/recruiter/
  data/            job.models.ts, jobs.api.ts, pipelines.api.ts
  jobs-list/       paginated list: search (debounced), status filter, archived toggle,
                   skeleton loading, empty + error states
  job-form/        shared reactive form (create + settings), salary sub-form gated by
                   a checkbox (controls disabled ⇒ excluded from validation)
  job-create/      "New job" page
  job-workspace/   store (signals) + shell with tabs:
                   overview-tab, pipeline-tab (builder), settings-tab, coming-soon-tab
core/tenancy/      org-context.service.ts (active org derived from the auth session)
```

- `JobWorkspaceStore` (signal store, provided at the workspace route) owns the loaded job;
  tabs read from it and push refreshed jobs back after mutations.
- The Pipeline Builder is a keyboard-accessible workflow editor (move up/down buttons, no
  drag-and-drop dependency): add/edit/reorder/remove steps, save draft, activate, browse
  historical versions read-only, save as template. When a version is active, edits go to a
  draft and the UI states explicitly that the active version keeps serving new candidates.
- All states designed: loading skeletons, empty states with calls to action, inline server
  errors (including field-level activation errors), archived read-only mode, dark mode via
  the `--aia-*` token system.

## 9. Security review (performed)

- Every endpoint requires authentication + explicit permission (`@PreAuthorize`); the org
  path segment is validated by the tenant filter before controllers execute.
- IDOR: foreign or cross-tenant IDs return `404` (existence not revealed); verified by
  `JobAuthorizationTest` and `PipelineApiTest`.
- `createdBy`, `orgId`, actor IDs are never read from request bodies.
- Archived jobs and published versions reject mutation attempts (tests cover both).
- Audit rows are written server-side in the mutating transaction; no client-supplied
  audit fields exist.

## 10. Tests

Backend (all green, 60 tests): `JobApiTest` (CRUD, transitions, archive/restore,
pagination/filter/sort/search), `JobAuthorizationTest` (401/403/404 matrix, role
without permission), `PipelineApiTest` (draft lifecycle, activation, immutability,
validation failures, cross-job/cross-tenant isolation, archived-job freeze),
`PipelineTemplateAndAuditTest` (snapshot independence, audit trail).

Frontend (51 specs green): API request shapes (no client-supplied org/creator),
jobs list (skeleton/empty/error/retry/debounced search/status filter), job form
(validation, clean emission, salary gating, edit prefill), workspace shell (tabs, legal
transitions only, 404 state, archived state), pipeline builder (create, step editing,
reorder, save-draft ordering, activation + refresh, server validation errors,
immutability notice, archived read-only).

## 11. Future extension points

- `pipeline_version_steps.question_selection_json` / `config_json`: question-bank
  binding and per-type configuration (P3).
- `pipeline_templates.org_id NULL`: system-provided template library.
- `JobResponse.pipelineState`: already drives the list badge; candidate counts join in P4.
- Custom sort/filter combinations are index-backed; full-text search stays out of scope
  until MySQL `LIKE` becomes a measured bottleneck.
