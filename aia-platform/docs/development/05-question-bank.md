# 05 — Question Bank, Skills Taxonomy & Versioned Assessment Content

## 1. Scope

Prompt 05 delivers the assessment-content core of AIA:

- a dedicated `question` module (api / application / domain / infrastructure),
- five question types: `QCM`, `QROC`, `CODE`, `DEBUG`, `SYSTEM_DESIGN`,
- head/version model with immutable published content,
- a data-driven, organization-scoped skill taxonomy with weighted mappings,
- controlled difficulty (1–4), normalized tags, anti-cheat level foundation,
- paginated, filterable question search on MySQL,
- relational question ↔ pipeline-step binding with exact version pinning,
- recruiter UI: Question Bank, question editor + preview, skill management,
  question selection inside the Pipeline Builder.

Explicitly out of scope (later phases): candidate sessions, code execution,
AI/semantic grading, randomized pool draws at session time, fraud detection.

## 2. Database model (`V4__question_bank.sql`)

New tables (all tenant rows carry `org_id`, ULIDs in `public_id` where the
entity is externally addressable):

| Table | Purpose |
| --- | --- |
| `skills` | Taxonomy entries; unique `(org_id, slug)`; archive semantics |
| `questions` | Logical head: type, anti-cheat level, pointer to current published version, optimistic lock |
| `question_versions` | Immutable content units: title, statement, difficulty (1–4 CHECK), duration hint, `options_json`, `answer_key_json`, `grading_spec_json` |
| `question_version_skills` | Weighted skill links per version, unique `(question_version_id, skill_id)` |
| `question_tags` | Normalized lowercase tags on the head, unique `(question_id, tag)` |
| `code_tasks` | Per-language material for CODE/DEBUG versions: starter code, test bundle ref, limits, hidden-test flag |
| `pipeline_step_questions` | Binding rows: step → question + **pinned** version + order; `ON DELETE RESTRICT` on question/version FKs |

Design rules applied:

- Relational structures for core concepts; JSON only for genuinely
  extensible payloads (QCM options/answer key, grading spec, code limits,
  selection config `question_selection_json` on the step).
- No hard deletes anywhere: questions, versions and skills archive; the
  `RESTRICT` FKs on `pipeline_step_questions` make it impossible to destroy
  content referenced by a pipeline.
- V1–V3 migrations untouched.

## 3. Question lifecycle & versioning

Head lifecycle: `DRAFT → ACTIVE → ARCHIVED` (restore allowed). The head is
`ACTIVE` as soon as it has a published version.

Version states: `DRAFT → PUBLISHED → ARCHIVED(historical)`.

Invariants enforced in `QuestionService` (and covered by tests):

- at most one draft version and at most one current published version;
- a published version is never mutated — `PATCH` on it returns
  `VERSION_IMMUTABLE` (409); editing published content requires
  `POST /versions`, which copies the content into draft v(n+1);
- publishing is transactional: the previous published version becomes
  historical (`archiveSuperseded`), the new one becomes current, the head
  pointer moves; the head's `@Version` optimistic lock serializes
  concurrent publishes;
- historical versions stay readable forever
  (`GET /versions/{versionNo}`) — a future candidate session referencing
  `question_id + question_version_id` always retrieves the exact content
  that was presented.

## 4. Type-specific content

`QuestionContentValidator` distinguishes structural checks (every save)
from completeness checks (publish only) so recruiters can save partial
drafts but can never publish an invalid question:

| Type | Publish requirements |
| --- | --- |
| QCM | ≥ 2 options, no duplicates, ≥ 1 valid correct reference, exactly 1 in SINGLE mode |
| QROC | expected answer or ≥ 1 accepted answer |
| CODE | ≥ 1 code task, valid language enum, test bundle reference |
| DEBUG | same structures as CODE + buggy starter code required |
| SYSTEM_DESIGN | statement, ≥ 1 requirement, ≥ 1 allowed submission type |

Content blocks that do not match the question type are rejected at save
time (422 `TYPE_MISMATCH`). Answer keys (`answer_key_json`) are stored
server-side and only exposed on recruiter endpoints.

## 5. Skills, difficulty, tags, anti-cheat

- `Skill` is data-driven (no hardcoded taxonomy), org-owned, slug-unique
  per org, archive/restore only. Flat for now — hierarchy is a documented
  extension point, not premature structure.
- Versions map to skills with optional integer weights; when any weight is
  provided, all must be provided and sum to 100 (deterministic, validated
  server- and client-side).
- Difficulty is a controlled `1..4` integer (Beginner → Expert) with a DB
  CHECK constraint; arbitrary strings are impossible.
- Tags normalize to lowercase slugs and deduplicate; search filters on them.
- `anti_cheat_level` (`LOW | MEDIUM | HIGH`) lives on the head as metadata
  for the future session/fraud modules — nothing consumes it yet.

## 6. API surface

All endpoints under `/api/v1/orgs/{orgId}/…`, tenant-checked against the
authenticated membership (never the body), DTO-only:

```
GET/POST            /skills                    QUESTION_READ / QUESTION_MANAGE
PATCH               /skills/{id}               QUESTION_MANAGE
POST                /skills/{id}/archive|restore

GET/POST            /questions
GET/PATCH           /questions/{id}            (PATCH = head metadata: anti-cheat, tags)
POST                /questions/{id}/publish|archive|restore
POST/GET            /questions/{id}/versions
GET/PATCH           /questions/{id}/versions/{versionNo}
POST                /questions/{id}/versions/{versionNo}/publish
```

`GET /questions` supports `page,size,sort,direction,q,type,status,
difficulty,skillId,tag` — served by indexed MySQL queries (no
Elasticsearch, per the architecture's "search is optional" stance).
Skill/tag/code-task hydration for list rows is batched (`IN` queries), so
the list stays N+1-free.

## 7. Pipeline binding & version pinning

`question_selection_json` (reserved by Prompt 04) now stores only the
deterministic selection config `{mode, poolSize}`; the actual references
live relationally in `pipeline_step_questions`.

- Modes: `FIXED` (exact ordered set) and `POOL` (draw `poolSize` at
  session time — the draw itself is a future phase; configuration is
  stored deterministically now).
- On draft save, `QuestionBindingService.bind` resolves each reference:
  an explicit `versionNo` re-pins that exact version; `null` pins the
  **current published version at bind time**. Active pipelines therefore
  never resolve "latest" dynamically — a step bound to Question X v3
  keeps serving v3 even after v4 is published.
- Bindings only ever change through `PipelineService.saveDraft`, so
  Prompt 04's immutability holds: editing questions of an active pipeline
  transparently continues in a draft version.
- Activation re-validates bindings: archived questions block activation
  (422 with field-level messages).
- Binding rows restrict deletion of questions/versions; templates stay
  process-only (no question content), and selections re-bind when
  instantiating.

## 8. Audit events

Recorded through the existing `AuditService` with server-derived
actor/org: `QUESTION_CREATED`, `QUESTION_UPDATED`,
`QUESTION_VERSION_CREATED`, `QUESTION_PUBLISHED`, `QUESTION_ARCHIVED`,
`QUESTION_RESTORED`, `SKILL_CREATED`, `SKILL_UPDATED`, `SKILL_ARCHIVED`,
`SKILL_RESTORED`, `QUESTION_BOUND_TO_PIPELINE`,
`QUESTION_REMOVED_FROM_PIPELINE` (bind/remove are diffed before/after each
draft save). Audit payloads never include answer keys.

## 9. Frontend architecture

New recruiter screens (standalone components, signals, OnPush, shared
`rc-*` primitives):

- `question-bank/` — paginated list with debounced search and
  type/difficulty/skill/tag/status filters; rows show title, type,
  difficulty, skills, tags, version badges, updated date.
- `question-editor/` — type-first creation (progressive disclosure), then
  the matching editor (QCM options + answer key, QROC evaluation, code
  tasks per language, system-design brief), skills with weight validation,
  head metadata; candidate-style preview with `recruiter-only` markers on
  answer keys/hidden tests; version sidebar (published / draft /
  historical) and read-only version viewer; the immutability notice
  ("changes will create a new draft version") gates published content.
- `skills/` — list + inline create/edit form, archive/restore, client-side
  search, show-archived toggle.
- Pipeline Builder (`pipeline-tab`) — assessment steps expose a Question
  Selection panel: FIXED/POOL mode, pool size validation, bank browser
  filtered to the step's type and published questions, add/remove/reorder,
  pinned-version display (`v3 pinned` / `pins on save`).

## 10. Security review (performed)

- Every repository read is `…AndOrgId`; foreign ULIDs 404 inside your own
  org (no existence leaking), cross-org access with a foreign token is 403.
- `organizationId`, `createdBy`, actor ids always come from
  `CurrentContext` — request bodies carry none of them.
- Binding validation resolves question ids inside the caller's org only:
  Org A cannot bind Org B's questions (tested).
- Recruiters hold `QUESTION_READ` only; `QUESTION_MANAGE` (owner/admin/
  interviewer) gates all mutations. 401 unauthenticated, 403 without the
  permission (tested).
- Answer keys stay in recruiter DTOs; the future candidate API gets
  separate key-free views.

## 11. Tests

Backend (30 new, all green): `SkillApiTest`, `QuestionApiTest` (all five
types end-to-end, QCM/skill-weight/publish validation, search+filters,
archive/restore), `QuestionVersioningTest` (immutability, draft-per-edit,
history, org scoping), `QuestionAuthorizationAndAuditTest`,
`QuestionBindingTest` (fixed/pool, pinning across publishes, draft-only
edits, activation gate on archived questions, audit diffs).

Frontend (25 new, 78 total green): question bank list/search/filters/
pagination/empty/error, editor type chooser, QCM single/multi answer-key
handling, weight validation, publish 422 surfacing, preview markers,
immutability notice + new-draft flow, archived state, historical version
viewer, 404 tenant message, skills CRUD/conflict/archive/search, pipeline
question panel visibility, bank browsing + selection payloads, pool-size
validation, pinned-version display, selection cleanup on type change.

## 12. Important decisions

- **Head/version split** instead of copy-on-write rows: candidate sessions
  need a stable `question_id` for analytics across versions.
- **QCM answer keys reference generated option ids** (`opt-<n>`), not
  indices, so future option reordering cannot silently corrupt keys.
- **Draft saves are lenient, publishing is strict** — recruiters can save
  half-written content but never publish it.
- **Binding is relational** (`pipeline_step_questions`), not the reserved
  JSON blob; the JSON keeps only `{mode, poolSize}`. RESTRICT FKs give
  DB-level reproducibility guarantees.
- **Pin-on-bind**: `versionNo: null` in a selection means "pin the current
  published version now", never "resolve latest later".

## 13. Future extension points

- Candidate-facing key-free DTOs + session engine consuming
  `pipeline_step_questions` (Prompt 06+).
- Pool randomization at session time (config already stored).
- Skill hierarchy (parent link + cycle check) if reporting needs it.
- Test bundle upload to MinIO (references are stored as opaque keys today).
- Full-text search upgrade if MySQL LIKE-search becomes insufficient.
