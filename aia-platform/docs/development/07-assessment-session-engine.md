# 07 — Assessment Session Engine

## 1. Scope

Prompt 07 turns an accepted invitation into a real, secure, resumable
assessment session driven by the activated pipeline:

- a dedicated `session` module (api / application / domain / infrastructure),
- one session per application, created at invitation acceptance and
  immutably pinned to the pipeline version active at that moment,
- session steps as full runtime snapshots (order, type, title, duration,
  configuration, frozen question version references),
- server-authoritative timers for the session and every timed step,
- idempotent answer autosave (one row per step + question),
- strict sequential step progression, confirmed submission, completion,
- the public candidate assessment runtime (`/candidate/sessions/:token`)
  with rendering for QCM, QROC, SYSTEM_DESIGN and a CODE/DEBUG editor
  foundation (no execution),
- recruiter session inspection (progress only, no answer content).

Explicitly out of scope (later phases): scoring, code execution/runners,
AI evaluation, reports, fraud detection, adaptive/live interviews.

## 2. Database model (`V6__assessment_sessions.sql`)

| Table | Purpose |
| --- | --- |
| `sessions` | One per application (**unique `application_id`**): `pipeline_version_id` pin, `invitation_id`, `status`, `started_at`, `expires_at`, `completed_at`, `last_activity_at`, `optimistic_lock` |
| `session_steps` | Immutable snapshot per step: `session_id`, `pipeline_step_id`, `step_order` (unique per session), `type`, `title`, `duration_sec`, `status`, own timer columns, `config_json`, `question_refs_json` |
| `answers` | One row per **(session_step, question)** (unique): `question_id` + `question_version_id` pins, `answer_type`, `payload_json`, `version_no` (autosave counter), `submitted_at` |

Design rules applied:

- The session references the immutable `pipeline_versions` row, while
  each `session_steps` row carries everything the runtime needs — the
  engine **never** reads the live pipeline after creation.
- `question_refs_json` freezes the exact `question_version_id`s (and
  their order) at creation time. Steps with pool-based selection draw
  their random subset **once**, with `SecureRandom`, at snapshot time.
- Answers pin `question_version_id`, so later question edits can never
  change historical candidate evidence.
- V1–V5 migrations untouched.

## 3. Lifecycles

**Session** (`SessionStatus`): `READY → IN_PROGRESS → COMPLETED`, with
`EXPIRED` as the terminal timeout exit. `READY` is set at creation
(acceptance); `IN_PROGRESS` requires an explicit candidate start — the
timer never starts by merely opening the page. The requested `ABANDONED`
state was deliberately not persisted: nothing distinguishes it from an
expired session at MVP scope, and the smallest lifecycle wins.

**Session step** (`SessionStepStatus`): `LOCKED → AVAILABLE →
IN_PROGRESS → COMPLETED`, with `EXPIRED` as the timeout exit. Session
start unlocks step 1 only; submitting step N unlocks step N+1; the final
submission completes the whole session in the same transaction.

Every transition is a **conditional UPDATE** (`WHERE status = expected`)
via `@Modifying` repository methods returning the affected row count:
concurrent duplicates lose the race and simply re-read state, which makes
start / step-start / submit / complete idempotent and retry-safe.

## 4. Timer model

- The backend clock is the only authority. `started_at`/`expires_at` are
  set server-side at start time; every read **and** every mutation first
  runs `refreshTimers`, which lazily finalizes overdue steps (freeze
  answers, `EXPIRED`, cascade) and overdue sessions before acting.
- Session deadline = sum of step `duration_sec` + a 300 s per-step
  transition allowance (`STEP_ALLOWANCE_SEC`); with no timed step at all
  the fallback is 48 h. A step deadline is always bounded by the session
  deadline.
- Client timestamps are ignored everywhere — extra fields in request
  bodies are discarded by the DTOs; tests assert a manipulated payload
  cannot move any timer.
- The frontend receives `serverTime` with every state payload, computes
  a display offset once, and when its local countdown reaches zero it
  **refetches state** — the UI never decides expiry itself.

## 5. Session access security

No new token was introduced (spec §19: reuse the existing credential).
The **consumed invitation token is the session credential**: 256-bit
CSPRNG value, stored only as a SHA-256 hash (Prompt 06), resolved by hash
on every call. Guards on every request, in order:

1. unknown token → neutral 404 (no enumeration);
2. revoked invitation → 410; not-yet-accepted → 409;
3. application no longer `ACCEPTED` (withdrawn) → 410;
4. tenant ownership is derived internally (session → application → job →
   org) — never from the request;
5. state guards: locked/future steps 409, overdue step or session 410,
   completed session immutable, questions outside the running step 404.

A consumed invitation can no longer be revoked (409, by design): access
to an accepted assessment is controlled through the application, not the
dead invitation link. Public state lookups are rate limited per IP
(`session-lookup-ip`, 240/15 min); mutations are protected by the token
itself plus state guards.

## 6. API surface

Public candidate runtime (`permitAll`, marked unauthenticated in
OpenAPI; steps addressed by 1-based order, questions by public ULID):

```
GET  /api/v1/candidate/sessions/{token}                          runtime state (resume-safe)
POST /api/v1/candidate/sessions/{token}/start                    READY → IN_PROGRESS
POST /api/v1/candidate/sessions/{token}/steps/{order}/start      AVAILABLE → IN_PROGRESS
PUT  /api/v1/candidate/sessions/{token}/steps/{order}/answers/{questionId}
                                                                 idempotent autosave upsert
POST /api/v1/candidate/sessions/{token}/steps/{order}/submit     freeze + unlock next / complete
POST /api/v1/candidate/sessions/{token}/complete                 retry-safe completion
```

Recruiter inspection (tenant-scoped, existing `SESSION_READ` permission):

```
GET /api/v1/orgs/{orgId}/applications/{applicationId}/session
```

The recruiter view exposes lifecycle, timing and per-step progress
(question count, answered count) — **never** answer content; evidence
review belongs to the scoring/report phases.

## 7. Candidate content shaping

`SessionContentAssembler` builds the candidate view from the pinned
question versions and strips everything sensitive: no correct options,
no explanations, no grading data, no test-bundle references, no internal
ids. QCM options are exposed as stable ids + text only. Answer payloads
are validated server-side per type (existing option ids for QCM; text
length caps 20 k / 50 k for QROC / SYSTEM_DESIGN; language + 100 k code
cap for CODE/DEBUG) and re-serialized canonically before storage.

## 8. Autosave

- `PUT …/answers/{questionId}` upserts the single answer row and bumps
  `version_no`; the response returns `savedAt` + `serverVersion`.
- The frontend debounces edits (2.5 s), and flushes immediately on blur,
  on tab visibility change, before submission and warns via
  `beforeunload` when local edits are unsaved.
- The status pill is honest: `Saving… / Saved / Unable to save (Retry)` —
  "Saved" only after backend confirmation.
- Audit records `SESSION_ANSWER_SAVED` only on the **first** save per
  step+question (no autosave noise), and never the payload.

## 9. Audit events

`SESSION_CREATED`, `SESSION_STARTED`, `SESSION_RESUMED` (first state read
after a start), `SESSION_STEP_STARTED`, `SESSION_ANSWER_SAVED` (first
save only), `SESSION_STEP_SUBMITTED`, `SESSION_COMPLETED`,
`SESSION_EXPIRED`. Metadata carries public ids, orders and counts —
never answer contents or source code (verified live against
`audit_logs`).

## 10. Frontend architecture

Public assessment runtime (under `features/candidate/`, lazy-loaded
route `/candidate/sessions/:token`, no recruiter chrome — the app shell
treats the route as a public surface):

- `data/candidate-session.api.ts` — typed client over `ApiService`
  mirroring the runtime DTOs (`SessionRuntimeState`, `StepDetail`,
  `SessionQuestion`, typed `AnswerPayload` union…).
- `session/assessment-session.store.ts` — component-provided signals
  store: view state machine (`loading / ready / running / completed /
  expired / not-ready / revoked / invalid / network-error`),
  server-anchored countdown (offset from `serverTime`, 1 s ticker only
  while running, refetch on zero), draft layer over confirmed answers,
  debounced idempotent autosave queue, submit-after-flush.
- `session/session-page.*` — focused assessment shell: header (AIA, job
  title, `Step X of Y`, timer with normal/warning/critical/expired
  states announced to screen readers, never color-only), ready overview
  (step outline without question content), step interstitial (explicit
  "Start step" — content hidden until the server starts the timer),
  question renderers (QCM single/multi, QROC with character count,
  SYSTEM_DESIGN brief + written workspace, CODE/DEBUG editor foundation
  with a disabled Run button and the honest "Code execution will be
  available when the assessment runner is enabled." note), sticky footer
  (save status + confirmed submission), polished completion/expired/
  error states.
- The invitation page hands off with the same token: acceptance returns
  `assessmentReady` and routes to the runtime; the already-used state
  offers "Continue to your assessment".

## 11. Security review (performed)

- IDOR/enumeration: unknown tokens → neutral 404; cross-tenant recruiter
  inspection → 404; unauthenticated inspection → 401.
- Step/question bypass: locked-step start and answers 409; questions
  from another step 404; option-id tampering 422.
- Timer integrity: client-supplied timestamps ignored (tested); overdue
  steps/sessions finalized server-side on the next touch; expired
  entities refuse every mutation with 410.
- Completed sessions are immutable; completion and start are idempotent
  under retries; duplicate session creation is impossible (unique
  `application_id` + on-conflict re-read).
- No answer content in audit metadata (checked in DB).

## 12. Tests

Backend (all green under `mvnw verify`): `SessionLifecycleTest`
(creation on acceptance, full two-step walkthrough with autosave
versioning, resume state, idempotent start/submit/complete, invalid
payloads, audit trail), `SessionSnapshotTest` (question edits and
pipeline re-activation don't touch running sessions, pool draws frozen,
forced step/session expiry finalizes server-side), `SessionSecurityTest`
(unknown/unaccepted/revoked tokens, sequential bypass, timestamp
manipulation, cross-tenant + RBAC matrix, acceptance without an active
pipeline → `assessmentReady=false`).

Frontend (all green): `session-page.spec.ts` (loading → ready overview,
start → QCM workspace, debounced QCM autosave payloads, QROC character
count + blur save, system design brief rendering, honest save-failure +
retry, resume restores answers and remaining time, confirmed submission
unlocking the next step, completion screen, expired/invalid/not-ready/
network states) plus the updated invitation handoff specs.

Live validation: `infrastructure/scripts/live-validation-p7.ps1` — 43
checks against real MySQL/Redis/RabbitMQ/MinIO covering the 18 required
scenarios (creation, pinning, duplicates, timers, persistence across
reloads, forced expiry via DB, snapshot immutability after question +
pipeline edits, completion immutability, token security, cross-tenant,
audit). Last run: **43/43 PASS**.

## 13. Important decisions

- **Invitation token as session credential** — the spec explicitly
  prefers reusing the Prompt 06 mechanism over a redundant second token;
  hash-resolved on every call, revocable pre-acceptance, application
  status controls post-acceptance access.
- **Snapshot in `session_steps`, pin to `pipeline_versions`** — the
  session survives any recruiter edit without re-reading the pipeline;
  `question_refs_json` freezes versions and pool draws at creation.
- **Conditional-UPDATE state machine** instead of pessimistic locks —
  races lose harmlessly and every critical operation is idempotent.
- **Lazy expiry on touch** instead of a scheduler — correctness never
  depends on a background job (same policy as invitations); a sweep can
  be added later as hygiene.
- **Strict sequential navigation, explicitly** — revisiting completed
  steps is not offered in the MVP; submitted steps are frozen evidence.
- **No `ABANDONED` status** — indistinguishable from `EXPIRED` at this
  scope; the smallest lifecycle compatible with the architecture won.
- **CODE/DEBUG rendered without execution** — the Run button is disabled
  with an honest message; no fake results.

## 14. Future extension points

- Prompt 08+: scoring consumes the immutable `answers` +
  `question_version_id` evidence; a code runner plugs into the saved
  CODE payloads (language + source already structured).
- Recruiter answer-review surface (needs its own permission decision).
- Session-level configuration (global time limits, navigation policy)
  can extend the snapshot without touching the runtime contract.
- Diagram uploads for SYSTEM_DESIGN once the question model defines
  them (the workspace already reserves the affordance).
