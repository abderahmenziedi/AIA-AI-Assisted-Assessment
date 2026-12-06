# 08 - Secure Code Execution & Runner

Phase P8 adds asynchronous, sandboxed execution of candidate code to the
assessment runtime: a candidate working on a `CODE`/`DEBUG` question presses
**Run**, the backend authorizes and enqueues the job, an isolated runner
service executes the code in an ephemeral Docker container against a
server-side test bundle, and the normalized result flows back to the
candidate UI — visible tests in detail, hidden tests as counters only.

## 1. Scope

- `execution` backend module: run orchestration, policy, result ingestion.
- `runner/` service (Node.js 22 + TypeScript): queue consumer, Docker
  sandbox, language profiles, result normalization.
- Frontend: lazy Monaco editor, Run button, live result panel, run history.
- New public API under the session runtime
  (`/api/v1/candidate/sessions/{token}/steps/{order}/code-runs`).
- Migration `V7__code_execution.sql` (`code_runs` table).

Out of scope (later phases): scoring of runs (P9), recruiter-side run
review (P10), languages beyond PYTHON/JAVASCRIPT/JAVA.

## 2. Architecture & authority split

```
Candidate UI ──POST run──▶ Backend (execution module)
                             │ 1. session module authorizes (token → step → question)
                             │ 2. policy: in-flight / cooldown / budget
                             │ 3. source → MinIO  aia-code/runs/<runId>/source
                             │ 4. code_runs row (QUEUED)
                             │ 5. publish ExecutionRequestV1 ──▶ aia.execution.request
                             ▼
                          RabbitMQ ◀── ExecutionResultV1 ── Runner
                                        (RUNNING marker + terminal outcome)
Runner: fetch source+bundle from MinIO → ephemeral Docker sandbox
        (network=none, ro rootfs, caps dropped, cpu/mem/pids/time limits)
        → compare stdout per test case → publish normalized result
```

Authority is deliberately split:

- The **session module** decides *who may run what* —
  `SessionRuntimeService.authorizeCodeRun` re-resolves token → session →
  step → question on every request, requires the step to be `IN_PROGRESS`
  and the question to be `CODE`/`DEBUG`, and **saves the submitted source
  through the same idempotent answer upsert as autosave** before anything
  executes. The run and the saved answer can never diverge.
- The **execution module** decides *how often and how* — policy, staging,
  queueing, ingestion. It never re-implements session rules.
- The **runner** decides nothing: it is stateless, holds no database
  access, sees only public ULIDs, storage references and limits.

## 3. Database model (`V7__code_execution.sql`)

`code_runs` — one row per run (evidence for P9 scoring):

| column | notes |
| --- | --- |
| `public_id` | ULID, the only id that leaves the backend |
| `org_id`, `session_id`, `session_step_id`, `question_id`, `question_version_id`, `answer_id` | ownership + evidence chain |
| `language`, `source_object_key`, `source_hash` (SHA-256), `test_bundle_ref` | exactly what ran |
| `status` | `QUEUED → RUNNING → terminal` (see §4) |
| `exit_class`, `compile_result_json`, `test_result_json`, `log_object_key` | normalized outcome |
| `duration_ms`, `memory_kb`, `message`, `correlation_id` | diagnostics |

Sources are stored in MinIO (`aia-code/runs/<runId>/source`), never inline
in the row; the hash makes the executed source tamper-evident.

## 4. Run lifecycle

`CodeRunStatus`: `QUEUED`, `RUNNING`, then exactly one terminal state —
`COMPLETED`, `COMPILE_ERROR`, `TEST_FAILURE`, `TIME_LIMIT_EXCEEDED`,
`MEMORY_LIMIT_EXCEEDED`, `OUTPUT_LIMIT_EXCEEDED`, `RUNTIME_ERROR`,
`SYSTEM_ERROR`, `CANCELLED`.

All transitions after enqueue are **conditional bulk updates**
(`WHERE status IN (QUEUED, RUNNING)`), which makes result ingestion
idempotent: duplicate or late messages update zero rows and are acked
without effect. A scheduled sweeper (`CodeRunSweeper`, TTL
`aia.execution.stuck-run-ttl-sec`) moves runs stranded by a crashed runner
to `SYSTEM_ERROR` so no candidate waits on an infinite spinner.

Run creation is deliberately **not** one transaction: source object and
QUEUED row are committed before the message is published, so the runner can
never observe a job whose row/source does not exist. A publish failure
immediately finalizes the run as `SYSTEM_ERROR` and returns 503.

## 5. Run policy (server-authoritative)

Configured under `aia.execution.*`; the browser can influence none of it:

- one in-flight run per question (`409 RUN_IN_PROGRESS`),
- cooldown between runs (`429 RUN_COOLDOWN`, default 5 s),
- bounded budget per question per step (`409 RUN_LIMIT_EXCEEDED`,
  default 20),
- language must be offered by the pinned code task
  (`422 INVALID_ANSWER_PAYLOAD`) **and** enabled for the deployed runner
  (`aia.execution.supported-languages`, `422 EXECUTION_UNAVAILABLE`),
- question-level time/memory limits are clamped to backend ceilings
  (`max-time-limit-sec`, `max-memory-limit-mb`) so a misconfigured
  question can never grant unbounded resources.

## 6. Messaging contract (`ExecutionMessages` / `runner/src/contract.ts`)

Versioned JSON records over RabbitMQ (`aia.execution.request` /
`aia.execution.result`, DLQs declared by both sides):

- `ExecutionRequestV1`: version, runId, language, source bucket/key,
  bundle bucket/key, resolved limits, correlationId. **No PII, no internal
  ids, no source text.**
- `ExecutionResultV1`: a `RUNNING` progress marker, or the terminal
  outcome — status, exitClass, compile result, test summary, duration,
  memory, log key. Per-case detail exists for **visible tests only**;
  hidden tests are aggregate counters (`hiddenTotal`/`hiddenPassed`).

Any change to these records is a contract change and must bump `version`.

## 7. The runner service (`runner/`)

Node.js 22 + TypeScript, ~1400 lines, no framework:

- `queue.ts` — amqplib consumer/publisher, idempotent topology assertion,
  auto-reconnect, publishes `RUNNING` before executing.
- `storage.ts` — S3 client (MinIO) for source/bundle download and log
  upload (`runs/<runId>/log.txt`).
- `bundle.ts` — `aia-tests-v1` parsing (defensive, BOM-tolerant) and
  deterministic stdout comparison (trailing whitespace/newlines ignored).
- `sandbox.ts` — Docker Engine API (dockerode). Every run gets a fresh
  container: `NetworkMode=none`, read-only rootfs, tmpfs `/work` + `/tmp`,
  `CapDrop=ALL`, `no-new-privileges`, non-root user, memory/swap cap,
  fractional CPU, `PidsLimit`, wall-clock timeout and output byte cap
  (container killed on breach), OOM detection via inspect.
- `executor.ts` — compile (if the profile requires it) then one `exec` per
  test case with stdin piped; classifies TLE/OOM/output-cap/non-zero exit;
  never leaks hidden case content into results or logs.
- `languages.ts` — profiles: PYTHON (`python:3.12-alpine`), JAVASCRIPT
  (`node:22-alpine`), JAVA (`eclipse-temurin:21-jdk-alpine`, compile
  step). Images overridable per env var; pre-pulled at startup.
- `health.ts` — `/healthz` reporting Docker + queue connectivity (used by
  the compose healthcheck).

Compose: service `runner` behind the `runner` profile. The docker socket
mount and `user: root` are a **local development trade-off**; production
must use a scoped socket proxy or a dedicated engine (see
`runner/README.md`).

## 8. API surface (public, token-authenticated)

Under `/api/v1/candidate/sessions/{token}/steps/{order}/code-runs`:

- `POST` — save source as answer + enqueue one run; `202` with the QUEUED
  run view.
- `GET /{runId}` — poll one run of the candidate's own step; readable
  after submission too (results are evidence), neutral `404` otherwise.
- `GET ?questionId=` — newest-first history (max 10) + remaining budget.

The `RunView` DTO is candidate-safe by construction: no bundle refs, no
storage keys, no internal ids, no hidden-test content. The backend
re-sanitizes runner results on ingestion (defense in depth: output/message
truncation, case caps).

## 9. Frontend

- `core/monaco/` — lazy Monaco loader (own chunk, local worker bundle,
  `.ttf` loader in `angular.json`) and `AiaCodeEditor`, a standalone
  component with a permanent `<textarea>` fallback so a candidate can
  always write code even if Monaco cannot load. Theme follows
  `data-theme`.
- `assessment-session.store.ts` — per-question run state (current run,
  remaining budget, requesting flag, policy notice), 1.5 s polling while a
  run is in flight, history restore on reload, poller cleanup on step
  change/destroy.
- Session page — Run button with honest states (Sending…/Running…/budget
  exhausted), result panel: status family (pending/pass/fail/system),
  duration, compile output on compile errors, per-case results for visible
  tests, aggregate hidden counters, policy notices. Live region for
  screen readers; pass/fail never color-only.

## 10. Audit & observability

- Audit: `CODE_RUN_REQUESTED`, `CODE_RUN_COMPLETED`, `CODE_RUN_FAILED`,
  `CODE_RUN_CANCELLED` — metadata carries ids/language/status only, never
  source code.
- Metrics: `aia.execution.runs.requested` (by language),
  `aia.execution.runs.finished` (by status).
- Correlation: the API request's `X-Request-Id` travels through the queue
  messages and the runner logs back to result ingestion.

## 11. Security review (performed)

- Hostile code isolation: no network, no persistent filesystem, dropped
  capabilities, non-root, cgroup memory/CPU/pids caps, wall-clock kill,
  output cap — verified live (TLE kill, OOM classification).
- Hidden tests: bundle ref never serialized to the candidate (session
  content, run views, OpenAPI examples); runner reports hidden cases as
  counters only; backend re-sanitizes.
- Token model: identical to the session runtime; every run operation
  re-resolves ownership; cross-session polling is a neutral 404.
- The runner has no DB credentials and receives no PII.
- Fail-closed: storage down → 503 before any row; broker down → row
  finalized `SYSTEM_ERROR` + 503; runner crash → sweeper.

## 12. Tests

- Backend `CodeExecutionTest` (12 tests): queue/publish/answer persistence,
  in-flight/cooldown/budget policy, language gating (both layers),
  submitted-step rejection, ingestion mapping + sanitization + idempotency,
  unknown runner status → `SYSTEM_ERROR`, cross-session isolation, broker
  and storage outages, sweeper. Broker/storage are mocked at the port
  boundary; H2 in-memory DB.
- Runner unit tests (vitest, 15): bundle parsing (incl. BOM), output
  normalization, language profiles + image overrides.
- Frontend (Karma, 135 total): code workspace rendering, history restore,
  run request → poll → terminal result, budget display, policy notices.
- Live validation `infrastructure/scripts/live-validation-p8.ps1`
  (27 checks, all passing): real end-to-end through RabbitMQ, MinIO and
  Docker sandboxes — COMPLETED / TEST_FAILURE / RUNTIME_ERROR /
  TIME_LIMIT_EXCEEDED, policy, privacy, isolation, persistence, audit,
  OpenAPI.

## 13. Important decisions

1. **Node.js + dockerode for the runner** (ADR-7 direction): the runner is
   I/O orchestration, not computation; the Docker Engine API gives exact
   control over sandbox flags that CLI wrappers obscure.
2. **Program-I/O testing** (`aia-tests-v1` stdin/stdout cases) as the one
   language-agnostic test format — no per-language test frameworks inside
   the sandbox, deterministic comparison, hidden tests trivially
   enforceable.
3. **Run = saved answer**: the run endpoint persists the source through
   the autosave upsert before enqueueing. What was executed is exactly
   what will be scored.
4. **Queue-based decoupling** (not HTTP): the runner can restart, scale or
   fall behind without losing jobs; DLQs + conditional updates + sweeper
   cover every message-loss mode.
5. **Monaco with a permanent fallback**: the editor is an enhancement, not
   a dependency — the assessment remains usable when the chunk cannot
   load.

## 14. Future extension points

- More languages = one profile + one image (runner) + enum/config entry
  (backend).
- Scoring (P9) reads `code_runs` evidence: latest terminal run per
  question, hidden-test pass ratio.
- A socket-proxy or Firecracker-style engine can replace the raw socket
  mount without touching runner code (config only).
- `CANCELLED` status and the repository `cancel` operation are ready for a
  future candidate-facing cancel button.
