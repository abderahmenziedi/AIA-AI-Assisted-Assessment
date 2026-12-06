# Acadelys Interview Automator (AIA)

## 01 — Product & System Architecture

| | |
|---|---|
| **Document** | 01-product-system-architecture.md |
| **Status** | Approved baseline — all implementation prompts must conform to this document |
| **Source of truth** | `Cahier des charges — Plateforme "Acadelys Interview Automator" (AIA)` (PDF) |
| **Scope** | Product, domain, technical, security, data, UX architecture. **No implementation.** |
| **Stack (imposed)** | Angular 17+, Spring Boot 3, MySQL 8, WebSocket/STOMP, Redis + RabbitMQ, S3/MinIO |

---

## Table of Contents

1. [Executive Summary](#1-executive-summary)
2. [Product Vision](#2-product-vision)
3. [Product Principles](#3-product-principles)
4. [Requirements Analysis](#4-requirements-analysis)
5. [Actors & Permissions](#5-actors--permissions)
6. [Functional Modules](#6-functional-modules)
7. [Domain Model](#7-domain-model)
8. [System Architecture](#8-system-architecture)
9. [Frontend Architecture](#9-frontend-architecture)
10. [Backend Architecture](#10-backend-architecture)
11. [Database Architecture](#11-database-architecture)
12. [Evidence Architecture](#12-evidence-architecture)
13. [Scoring Architecture](#13-scoring-architecture)
14. [Code Runner Architecture](#14-code-runner-architecture)
15. [Real-Time Architecture](#15-real-time-architecture)
16. [Async Processing Architecture](#16-async-processing-architecture)
17. [Storage Architecture](#17-storage-architecture)
18. [Security Architecture](#18-security-architecture)
19. [Event Architecture](#19-event-architecture)
20. [API Architecture](#20-api-architecture)
21. [UX Architecture](#21-ux-architecture)
22. [Deployment Architecture](#22-deployment-architecture)
23. [Development Roadmap](#23-development-roadmap)
24. [Architectural Decision Records](#24-architectural-decision-records)
25. [Risks & Mitigations](#25-risks--mitigations)
26. [Open Questions / Assumptions](#26-open-questions--assumptions)

Companion visuals: [architecture diagrams (Mermaid)](diagrams.md) — system context, containers, authentication, session, sandbox, scoring.

---

## 1. Executive Summary

Acadelys Interview Automator (AIA) is a multi-tenant SaaS platform for **evidence-first technical hiring**. It automates the technical interview lifecycle — job definition, versioned interview pipelines, question banks, asynchronous candidate assessments with sandboxed code execution, optional live interviews, deterministic skill-based scoring, integrity/fraud signals, and recruiter decision intelligence.

**Architecture style chosen:** a **modular monolith** built on Spring Boot 3 with **one genuinely isolated service: the code runner** (hostile-code execution boundary). Angular 17+ delivers four portal experiences (Candidate, Recruiter, Interviewer/Live, Admin) from a single application shell with lazy-loaded feature areas. MySQL 8 is the single source of truth; Redis provides caching, presence, and rate limiting; RabbitMQ carries asynchronous workloads (code execution, report generation, exports, fraud analysis, notifications); MinIO/S3 stores binary artifacts; WebSocket/STOMP powers live interviews and real-time session telemetry.

The defining architectural commitments are:

1. **Evidence-first traceability** — every score decomposes into skill scores, every skill score decomposes into evidence records, and every evidence record points at an immutable original source (answer, code run, replay event, interviewer note). The recruiter can always navigate Score → Skill → Evidence → Source.
2. **Deterministic, reproducible scoring** — scoring is a pure function of `(session snapshot, question versions, rubric version, scoring config version)`. Historical results never silently change; sessions pin the exact versions they were evaluated against.
3. **Immutable versioning** — questions, pipelines, and rubrics are versioned append-only. Active sessions reference frozen versions.
4. **Security isolation of code execution** — candidate code is treated as hostile. It never executes inside the API process; it runs in ephemeral, resource-capped, network-less containers managed by a separate runner service that communicates only through the queue.
5. **Organization isolation** — strict row-level multi-tenancy (`organization_id` on every tenant-owned table), enforced in a single infrastructure layer, never left to individual query authors.

The roadmap is 16 incremental phases, each leaving the system runnable, aligned with the PDF's MVP acceptance criteria (job + pipeline + questions + invitation → candidate passes QCM + code task → score + report → funnel + ranking + audit + ≥2 fraud rules → reproducible docker-compose demo).

---

## 2. Product Vision

AIA is a **technical interview intelligence platform**, not an applicant tracking system and not a quiz tool. Its promise, per the cahier des charges: *"moins de bruit, plus de signal"* — turn an interview into exploitable, defensible data without dehumanizing hiring.

### 2.1 Core product flow

```
Job
 └─ Interview Pipeline (versioned flow: steps, timers, rubrics, weights)
     └─ Assessment (what a candidate is invited to)
         └─ Candidate Session (secured, tokenized, timed)
             └─ Answers / Code / Behavioral Events
                 └─ Evidence (immutable, source-linked)
                     └─ Skill Evaluation (deterministic rules per evidence type)
                         └─ Scoring (weighted, versioned config)
                             └─ Integrity Signals (rule-based anomaly detection)
                                 └─ Candidate Intelligence (report, strengths/weaknesses)
                                     └─ Recruiter Decision (hire / maybe / no-hire)
```

### 2.2 What AIA refuses to be

- **Not** `Candidate → AI → mysterious score`. The PDF explicitly scopes "IA" to *rules + weighted scoring + heuristics + anomaly rules* — no opaque ML in the scoring path.
- **Not** a generic CRUD dashboard. Every module exists to produce, transport, or explain evidence.
- **Not** an impression-based evaluation tool. Skills are scored; "gut feeling" is captured only as structured interviewer input attached to skills and rubrics, and it becomes evidence like everything else.

### 2.3 Differentiators

1. **Explainable scoring drill-down** (flagship experience, §21.5): from a candidate's total score, click through to skill scores, then to the evidence items, then to the original answer, code diff, execution log, or replay moment.
2. **Reproducibility guarantee**: same inputs + same scoring configuration + same question versions ⇒ same result, verifiable at any time.
3. **Integrity intelligence, not surveillance theater**: soft signals (paste bursts, tab blur, abnormal speed, repetitive patterns, multi-session attempts) surfaced as reviewable signals with severity — never auto-rejection.

---

## 3. Product Principles

These principles are binding on all future implementation prompts.

| # | Principle | Consequence |
|---|-----------|-------------|
| P1 | **Evidence before score** | No score value may exist in the system without at least one linked evidence record explaining it (or an explicit "no evidence / manual override" marker that is itself audited). |
| P2 | **Determinism in scoring** | The scoring engine is a pure, side-effect-free function. Randomness, wall-clock reads, and external calls are forbidden inside scoring. |
| P3 | **Immutability of history** | Submitted answers, code runs, events, evidence, published scores, and audit logs are append-only. Corrections create new versions/records, never updates in place. |
| P4 | **Versions are pinned, never floating** | A session references pipeline version X, question versions, and rubric version Y at creation/publication time. Later edits create new versions that affect only future sessions. |
| P5 | **Hostile code never touches the trusted zone** | Candidate code executes only in the isolated runner. The API never `exec`s, `eval`s, or compiles candidate input. |
| P6 | **Tenant isolation is infrastructural** | Organization scoping is enforced by a shared mechanism (tenant filter + authorization layer), not by each developer remembering a `WHERE org_id = ?`. |
| P7 | **Fail explainably** | Errors carry stable machine codes and human messages. A candidate mid-assessment must never lose work due to a transient failure (auto-save, resumability). |
| P8 | **Async when the user isn't waiting** | Queue work that has no immediate-response requirement; keep synchronous anything the user perceives as an interaction. |
| P9 | **Boring where possible, sophisticated where it pays** | One database, one API deployable, one queue. Complexity budget is spent on evidence, scoring, and the runner — not on infrastructure sprawl. |
| P10 | **Premium, dense, readable UX** | Linear-grade precision; no decorative noise. Empty/loading/error states are designed, not defaulted. |

---

## 4. Requirements Analysis

### 4.1 Explicit requirements (from the PDF)

- Auth: registration/login, optional SSO (Google/Microsoft), 4 roles (CANDIDATE, RECRUITER, INTERVIEWER, ADMIN), fine-grained RBAC per module (§5.1 PDF).
- Jobs CRUD (title, description, stack, level, location, optional salary); pipelines with steps (screening, test, live coding, system design, culture fit); unique invitation links with expiration and reminders; reusable pipeline templates (§5.2 PDF).
- Question bank: QCM / QROC / Code (unit tests) / Debug / System Design (diagram); tags (techno, difficulty, skill, duration, anti-cheat level); versioning with auditable old versions; CSV/JSON import-export; optional variant generator (§5.3 PDF).
- Async candidate session: secured token, soft device fingerprint, per-step timer, auto-save, Monaco editor, Docker-sandboxed execution, file upload, replay timeline of actions (§5.4 PDF).
- Live interview (advanced option): WebRTC video, collaborative code, chat, timer, structured per-skill notes, guided rubric scoring, hire/no-hire/maybe decision (§5.5 PDF).
- Automated scoring: code auto-correction via tests + metrics (approximate complexity, lint style), QCM/QROC scoring, structured strengths/weaknesses synthesis, fraud signals (abnormal speed, repetitive patterns, multi-sessions) (§5.6 PDF).
- Recruiter dashboard: funnel (completion, abandonment, average duration, score distribution), fit-score ranking with skill weighting, PDF/CSV exports, full candidate report, audit trail of rubric changes (§5.7 PDF).
- Business rules: no two active sessions per candidate per job (admin reset excepted); total = weighted skill sum; verdict via thresholds + fraud penalties; reproducible reports (§10 PDF).
- DevOps: docker-compose (angular, spring-api, mysql, redis, runner), CI (lint/tests/build both stacks, Flyway/Liquibase), JSON structured logs, metrics (§11 PDF).
- MVP acceptance criteria (§12 PDF) and deliverables including OpenAPI docs, runner with example tests, CI YAML (§13 PDF).

### 4.2 Implicit requirements (derived)

| Implicit requirement | Derived from |
|---|---|
| Multi-tenancy with strict org isolation | `organizations`, `org_members`, `orgs/{orgId}` API paths |
| Candidate accounts are org-independent identities; applications bind them to org jobs | `candidates` table separate from `users`; candidate "suit sa progression" |
| Session resumability & crash tolerance | auto-save + timers + async passation |
| Server-authoritative timers | anti-cheat requirement — client clocks cannot be trusted |
| Immutable snapshots of what the candidate saw | reproducibility rule + question versioning |
| Evidence storage as a first-class entity | "chaque score est relié à une preuve" |
| Scoring configuration versioning (rubrics, weights, thresholds) | audit "qui a modifié quoi, quand, sur quel barème" + reproducibility |
| Notification delivery (email at minimum) | invitations, reminders ("relances"), report readiness |
| Object storage for tests blobs, replays, exports | `tests_blob_ref`, replay storage, PDF/CSV exports |
| Public (unauthenticated-role) candidate session API surface | `GET /api/candidate/sessions/{token}` |
| Rate limiting & abuse protection | public token endpoints, code execution costs |
| Anti-cheat behavioral event capture in the browser | replay + fraud detection features |
| Idempotent submission handling | auto-save + retry on flaky candidate networks |

### 4.3 Feature dependency graph (build-order constraints)

```
Auth ─┬─► Organizations ─► Users/Members ─► Jobs ─► Pipelines ◄─ Pipeline Templates
      │                                      │          │
      │                     Question Bank ◄──┘          │
      │                     (versions, variants,        │
      │                      skills, code tasks)        │
      │                                                 ▼
      └─► Candidates ─► Applications ─► Invitations ─► Sessions ─► Session Steps
                                                          │
                              ┌───────────────────────────┼──────────────────┐
                              ▼                           ▼                  ▼
                        Answers/Uploads             Code Execution      Behavioral Events
                              │                     (Runner + Queue)         │
                              └────────────┬─────────────┘                   │
                                           ▼                                 ▼
                                       Evidence ◄──────────────────── Integrity Signals
                                           │
                                           ▼
                                  Scoring (rubric versions)
                                           │
                              ┌────────────┼────────────┐
                              ▼            ▼            ▼
                          Reports     Analytics    Decision Center
Live Interviews ──► (notes/rubric scores become Evidence; events feed Sessions)
Audit Logs / Notifications / Storage / Observability = cross-cutting from Phase 1
```

### 4.4 Missing architectural decisions in the PDF (decided here)

| Gap in PDF | Decision (detail in ADRs, §24) |
|---|---|
| No auth token strategy | JWT access (short) + rotating refresh token (httpOnly cookie); candidate sessions use dedicated scoped session tokens (ADR-13) |
| No multi-tenancy model | Shared schema, `organization_id` row-level isolation (ADR-12) |
| `users.role` single column contradicts fine RBAC | Roles live on org membership + permission catalog; global platform-admin flag only (§5, §11.4) |
| No skill entity despite skill-based scoring | First-class `skills` taxonomy per organization (§7, §11) |
| No evidence table despite evidence-first philosophy | `evidence` + `evidence_source` polymorphic model (§12) |
| No rubric/scoring-config tables | `rubrics`, `rubric_versions`, `scoring_configs` (§13) |
| Pipeline versioning semantics undefined | Draft → published(immutable) → archived lifecycle (§11.6) |
| `pipeline_steps.weight_json` conflates structure and scoring | Weights move to rubric/scoring config; steps keep structure only (§11, deviation D3) |
| No replay/event storage model | Hot events in MySQL during session, compacted replay artifact in S3 after (§12.4, ADR-11) |
| WebRTC signaling/media undefined | STOMP-based signaling, P2P media via public STUN for MVP-scope live room; SFU deferred (§15.6) |
| Kafka vs RabbitMQ left open | RabbitMQ (ADR-4); Kafka rejected as over-scale |
| Elasticsearch optional | Deferred; MySQL FULLTEXT covers question/feedback search initially (§26) |

### 4.5 Potential contradictions detected & resolutions

1. **PDF §8 `users(role)` vs §5.1 "RBAC fin"** — a single role column cannot express per-module permissions or multi-org membership. *Resolution:* role assignment on `organization_members`, permission catalog resolved server-side (§5.4).
2. **PDF §8 `scores` mutable-looking table vs §10 reproducibility** — recalculation would overwrite history. *Resolution:* `score_reports` are immutable published records; recalculation creates a new report version (§13.6).
3. **PDF §8 `questions.version` as an int column vs §5.3 "anciennes versions restent auditables"** — an in-place version counter destroys old versions. *Resolution:* `question_versions` append-only table; `questions` is the logical head (§11.7).
4. **`sessions(application_id, pipeline_id)` vs pipeline mutability** — if the pipeline changes mid-session the session becomes incoherent. *Resolution:* sessions reference an immutable `pipeline_version_id` and freeze a step snapshot (§11.8).
5. **PDF endpoint `POST /api/questions` (global) vs org isolation** — questions must be org-scoped (with optional global/system templates). *Resolution:* org-scoped question bank + platform-level template library (§6.9).

### 4.6 Classification of features

**MVP (matches PDF §12 acceptance criteria):**
Auth + RBAC core, Organizations, Jobs, Pipelines (+1 template), Question Bank (QCM, QROC, Code), Invitations, Candidate async session (timer, auto-save, Monaco, code run), Runner (1–2 languages), Evidence, deterministic Scoring + report, Recruiter funnel + ranking, PDF/CSV export, Audit logs, ≥2 rule-based fraud signals, docker-compose demo.

**Advanced (post-MVP):**
Live interview room (WebRTC + collab code + chat), Debug & System Design question types with diagram upload flows, question variants (rule/AI), adaptive interview, SSO, advanced integrity analytics, replay UI polish, Elasticsearch, notifications beyond email, decision center workflows, granular custom permission sets UI.

**Requires asynchronous processing:** code execution, report generation, PDF/CSV export, analytics aggregation, scoring recalculation, fraud analysis batch rules, notification dispatch, replay compaction, question import.

**Requires real-time communication:** live interview (presence, chat, collab code, timer), candidate session (timer sync, execution status, auto-save acks), recruiter live monitoring, in-app notifications.

**Security-sensitive components:** code runner (hostile code), invitation/session tokens (unauthenticated surface), auth & RBAC, file uploads, exports (PII egress), audit logs, WebSocket auth.

**Data-sensitive components:** candidate PII (email, name, CV/attachments), answers & code (candidate IP), fraud signals (reputational risk), interviewer notes, audit logs.

**Components requiring isolation:** code runner (mandatory — separate service, separate network zone); object storage access (via signed URLs only); scoring engine (logical isolation as a pure library module for testability, not a separate service).

---

## 5. Actors & Permissions

### 5.1 Actor definitions

| Actor | Identity type | Description |
|---|---|---|
| **CANDIDATE** | Lightweight account (email-verified) or token-only session | Takes assessments, uploads artifacts, sees own progress/feedback where the org permits. Never sees other candidates, internal notes, fraud detail, or rubric internals. |
| **RECRUITER** | Org member | Owns jobs, pipelines, invitations, candidate funnel, reports, exports, decisions. |
| **INTERVIEWER / TECH LEAD** | Org member | Owns skills taxonomy, question bank content, rubric design, live interviews, structured evaluation. Interprets reports. |
| **ADMIN (org admin)** | Org member | Governance inside one organization: members, roles, templates, org settings, fraud review, org audit. |
| **PLATFORM ADMIN (Acadelys)** | Global staff account | Cross-org governance: organizations lifecycle, system templates, compliance, system status. Not a business actor inside org data except for support/audit workflows (every access audited). |

The PDF lists four actors; PLATFORM ADMIN is split out from ADMIN because "Admin Acadelys : gouvernance, templates, rôles, audit, conformité" mixes org-level and platform-level duties that must not share one privilege level in a multi-tenant SaaS.

### 5.2 Capability matrix (V=view, C=create, M=modify, D=delete/archive, E=evaluate, X=export, R=review, A=administer)

| Resource | CANDIDATE | RECRUITER | INTERVIEWER | ORG ADMIN | PLATFORM ADMIN |
|---|---|---|---|---|---|
| Own profile / own session & progress | V, M(profile), C(answers) | — | — | — | audited V |
| Organization settings | — | V | V | V, M, A | V, C, M, A |
| Members & roles | — | V | V | V, C, M, D, A | audited A |
| Jobs | V (public info of applied job) | V, C, M, D | V | V, C, M, D | audited V |
| Pipelines & templates | — | V, C, M, D(draft), activate | V, C(propose), M(draft) | all + org templates A | system templates A |
| Skills taxonomy | — | V | V, C, M, D | V, C, M, D | — |
| Questions & versions | sees only rendered step content | V | V, C, M(new version), D(archive) | all | system library A |
| Invitations | consume own | V, C, M(revoke, remind) | V | all | — |
| Candidate applications | own status | V, C, M(stage/status) | V | all | audited V |
| Sessions (others') | — | V, monitor | V, monitor | V, reset, invalidate | audited V, R |
| Answers / code / events | C (own, during session) | V | V | V | audited V |
| Evidence | — | V | V, C(manual note evidence) | V | audited V |
| Rubrics & scoring configs | — | V, M(weights → new version) | V, C, M(new version) | all + activate | — |
| Scores / reports | org-configurable candidate feedback view | V, X, C(request recalculation) | V, E (rubric scoring, notes) | V, X, M(override → audited) | audited V |
| Live interview room | join own | V, join(observer) | V, C, E (host) | all | — |
| Fraud / integrity signals | — | V (summary) | V | V, R (dismiss/confirm, audited) | V, R |
| Decisions (hire/maybe/no-hire) | — | C, M (audited) | recommend | all | — |
| Analytics | — | V, X | V (question/skill analytics) | V, X | platform metrics |
| Audit logs | — | — | — | V (own org), X | V (all), X |
| Exports (PDF/CSV) | own report if org enables | C, V, X | V | all | — |
| System administration | — | — | — | org config | A (full) |

### 5.3 Authorization model

Designed for **granular permissions later, simple roles now**:

- **Permission catalog**: stable string constants of form `module:action[:scope]`, e.g. `jobs:create`, `questions:publish`, `reports:export`, `sessions:reset`, `fraud:review`, `scores:override`. The catalog is code-defined (enum), versioned with the application.
- **Role = named permission bundle.** MVP ships four built-in org roles (RECRUITER, INTERVIEWER, ORG_ADMIN + implicit CANDIDATE) mapping to fixed permission sets. The persistence model (`roles`, `role_permissions`, `organization_members.role_id`) already supports custom org roles so granular RBAC is a data change, not a schema change.
- **Enforcement layers** (all three required):
  1. **Route/method guard** — `@PreAuthorize("hasPermission('jobs:create')")`-style annotation on application services/controllers.
  2. **Tenant filter** — every org-scoped query constrained by the authenticated org context (§11.4).
  3. **Resource ownership check** — candidate endpoints verify the token's session/application binding; recruiter endpoints verify the entity belongs to their active org.
- **Candidate authorization is token-scoped, not role-scoped**: an assessment session token grants exactly `{read own session, submit own steps, run own code, upload to own session}` — nothing else, regardless of any account the candidate may hold.

---

## 6. Functional Modules

AIA is decomposed into bounded modules. Each maps to a backend package (`com.acadelys.aia.<module>`) and, where user-facing, an Angular feature area. Legend for sensitivity: 🔴 critical, 🟠 elevated, 🟢 standard.

### 6.1 Module catalog

| # | Module | Purpose | Primary entities | Depends on | Sensitivity | Sync/Async |
|---|--------|---------|------------------|------------|-------------|------------|
| 1 | **Identity & Auth** | Authentication, tokens, password lifecycle, (later SSO) | User, RefreshToken, PasswordResetToken | — | 🔴 | Sync |
| 2 | **Organizations** | Tenant lifecycle, settings, branding | Organization, OrgSettings | Identity | 🟠 | Sync |
| 3 | **Members & Roles** | Org membership, role assignment, permission resolution | OrganizationMember, Role, RolePermission | Organizations | 🔴 | Sync |
| 4 | **Jobs** | Job postings CRUD & lifecycle | Job | Members | 🟢 | Sync |
| 5 | **Pipelines** | Versioned interview flows; step structure; templates | Pipeline, PipelineVersion, PipelineStep, PipelineTemplate | Jobs, Questions, Skills | 🟢 | Sync |
| 6 | **Skills** | Org skill taxonomy used by questions, rubrics, evidence | Skill | Organizations | 🟢 | Sync |
| 7 | **Question Bank** | Authoring, versioning, variants, tagging, import/export, code task definitions | Question, QuestionVersion, QuestionVariant, CodeTask, QuestionSkill | Skills, Storage | 🟠 (leak risk) | Sync (import/export async) |
| 8 | **Candidates & Applications** | Candidate identity, application to jobs, stage tracking | Candidate, Application | Jobs | 🟠 (PII) | Sync |
| 9 | **Invitations** | Unique tokenized invites, expiry, reminders, revocation | Invitation | Applications, Notifications | 🔴 (unauth surface) | Sync + async reminders |
| 10 | **Assessment Sessions** | Session lifecycle, step state machine, server timers, auto-save, snapshots | Session, SessionStep, SessionSnapshot, SessionToken | Invitations, Pipelines, Questions | 🔴 | Sync + WS |
| 11 | **Answers & Submissions** | QCM/QROC/design answers, file uploads, submission idempotency | Answer, AnswerRevision, Upload | Sessions, Storage | 🟠 | Sync |
| 12 | **Code Execution (orchestration)** | Execution requests, queueing, result ingestion, normalization | CodeRun, CodeRunResult | Sessions, Runner, Queue | 🔴 | Async (WS status) |
| 13 | **Code Runner (separate service)** | Isolated hostile-code execution in containers | (stateless; consumes ExecutionJob) | Queue, Storage | 🔴🔴 | Async |
| 14 | **Behavioral Events & Replay** | Capture editor/tab/run events; build replay timeline; compaction | BehavioralEvent, ReplayArtifact | Sessions, Storage | 🟠 | Sync ingest, async compaction |
| 15 | **Live Interviews** | Live room, presence, chat, collab code, structured notes, guided rubric scoring | LiveRoom, LiveParticipant, InterviewNote, RubricScore | Sessions, Realtime, Rubrics | 🟠 | WS-dominant |
| 16 | **Evidence** | Immutable evidence records linking sources to skills | Evidence, EvidenceSourceRef | Answers, CodeRuns, Events, LiveInterviews, Skills | 🔴 (integrity of truth) | Sync writes |
| 17 | **Scoring** | Deterministic evaluation engine; rubric & config versioning; verdicts | Rubric, RubricVersion, ScoringConfig, ScoreReport, SkillScore | Evidence, Skills | 🔴 (correctness) | Async compute, sync read |
| 18 | **Integrity / Fraud** | Rule-based signal detection, severity, review workflow, penalties | IntegritySignal, IntegrityReview | Events, Sessions, Scoring | 🔴 | Async rules + sync review |
| 19 | **Reports** | Candidate report assembly, PDF generation, share tokens | ReportDocument, ReportExport | Scoring, Evidence, Storage | 🟠 (PII egress) | Async generation |
| 20 | **Analytics** | Funnel, score distributions, ranking, question quality stats | AnalyticsSnapshot (materialized) | Sessions, Scoring | 🟢 | Async aggregation |
| 21 | **Decision Center** | Ranking, comparison, decision recording, stage moves | Decision | Applications, Scoring, Reports | 🟠 | Sync |
| 22 | **Notifications** | Email + in-app; templates; delivery tracking | Notification, NotificationDelivery | Queue | 🟢 | Async |
| 23 | **Audit** | Append-only governance log of privileged actions | AuditLog | all modules (AOP) | 🔴 | Sync write (same tx) |
| 24 | **File Storage** | S3/MinIO abstraction, signed URLs, validation, retention | StoredObject | — | 🟠 | Sync URL issuance |
| 25 | **System Administration** | Platform admin: orgs, system templates, feature flags, status | FeatureFlag, SystemTemplate | all | 🔴 | Sync |
| 26 | **Observability** | Structured logs, metrics, tracing, health | — (infra) | all | 🟢 | — |
| 27 | **Realtime Gateway** | STOMP broker config, channel auth, event fan-out | — (infra) | Identity, Sessions | 🔴 (auth) | WS |

### 6.2 API & frontend ownership

| Module | API ownership (URL prefix) | Frontend ownership |
|---|---|---|
| Identity & Auth | `/api/v1/auth/**` | shared auth screens (all portals) |
| Organizations, Members | `/api/v1/orgs/{orgId}/**`, `/api/v1/orgs/{orgId}/members/**` | Admin console; org switcher in shell |
| Jobs, Pipelines, Templates | `/api/v1/orgs/{orgId}/jobs/**`, `.../pipelines/**`, `.../pipeline-templates/**` | Recruiter portal (Job Workspace) |
| Skills, Question Bank | `.../skills/**`, `.../questions/**` | Interviewer portal (Question Studio) + Recruiter read |
| Candidates, Applications, Invitations | `.../candidates/**`, `.../applications/**`, `.../invitations/**` | Recruiter portal |
| Candidate session surface | `/api/v1/candidate/**` (token-auth) | Candidate portal |
| Sessions monitoring, evidence, scoring, reports, decisions, analytics | `.../sessions/**`, `.../evidence/**`, `.../scoring/**`, `.../reports/**`, `.../decisions/**`, `.../analytics/**` | Recruiter portal (Candidate Intelligence, Decision Center) |
| Live interviews | `.../live/**` + WS topics | Interviewer portal (Live Room) + candidate live view |
| Integrity | `.../integrity/**` | Admin + recruiter summary widgets |
| Audit | `.../audit/**` (org), `/api/v1/admin/audit/**` (platform) | Admin console |
| System admin | `/api/v1/admin/**` | Admin console (platform area) |
| Notifications | `/api/v1/notifications/**` + WS `/user/queue/notifications` | shell-level (all portals) |

---

## 7. Domain Model

### 7.1 Aggregate map

```
IDENTITY & TENANCY                      ASSESSMENT CONTENT
┌──────────────┐                        ┌─────────────────────────────┐
│ User         │                        │ Skill                       │
│ Organization │◄── OrganizationMember  │ Question ─► QuestionVersion │
│ Role         │        (role)          │              ├─ QuestionVariant
└──────────────┘                        │              └─ CodeTask    │
                                        │ Rubric ─► RubricVersion     │
HIRING FLOW                             │ ScoringConfig (versioned)   │
┌───────────────────────────┐           └─────────────────────────────┘
│ Job ─► Pipeline ─► PipelineVersion ─► PipelineStep (ordered, typed) │
│ PipelineTemplate                                                    │
└───────────────────────────┘
CANDIDATE FLOW
┌────────────────────────────────────────────────────────────────────┐
│ Candidate ─► Application(job) ─► Invitation(token, expiry)         │
│    Application ─► Session(pipeline_version pinned)                 │
│       Session ─► SessionStep(step snapshot, server timer)          │
│          SessionStep ─► Answer / AnswerRevision / Upload           │
│          SessionStep ─► CodeRun ─► CodeRunResult                   │
│          Session ─► BehavioralEvent ─► ReplayArtifact              │
│          Session ─► LiveRoom ─► InterviewNote / RubricScore        │
└────────────────────────────────────────────────────────────────────┘
INTELLIGENCE
┌────────────────────────────────────────────────────────────────────┐
│ Evidence(source_ref, skill, value, weight_hint) ── immutable       │
│ ScoreReport(config versions pinned) ─► SkillScore ─► EvidenceLink  │
│ IntegritySignal ─► IntegrityReview                                 │
│ ReportDocument / ReportExport                                      │
│ Decision(hire|maybe|no_hire, rationale)                            │
│ AuditLog ── append-only                                            │
└────────────────────────────────────────────────────────────────────┘
```

### 7.2 Aggregate roots & consistency boundaries

| Aggregate root | Members | Invariants enforced inside the aggregate |
|---|---|---|
| **Organization** | settings, members | unique member per user per org; at least one org admin |
| **Job** | — | status lifecycle DRAFT → OPEN → CLOSED → ARCHIVED |
| **Pipeline** | versions, steps | only one ACTIVE version per pipeline; published versions immutable; steps ordered, unique `order_idx` |
| **Question** | versions, variants, code tasks, skill links | published versions immutable; every version has ≥1 skill mapping; code questions have a valid CodeTask per supported language |
| **RubricVersion / ScoringConfig** | criteria, weights, thresholds | weights normalize to 1.0 (or are normalized deterministically); published versions immutable |
| **Application** | invitations, decisions | ≤1 ACTIVE session per (candidate, job) — PDF business rule; stage transitions valid |
| **Session** | steps, answers, code runs, events, snapshot | pinned pipeline_version; state machine (§7.3); server-authoritative timing; steps complete in allowed order |
| **ScoreReport** | skill scores, evidence links | immutable once PUBLISHED; pins rubric/config/question versions; totals equal deterministic recomputation |
| **IntegritySignal** | reviews | severity from rule table; review actions audited |
| **AuditLog** | — | append-only, no update/delete path exists in code |

Cross-aggregate references are **by ID only**; cross-aggregate consistency uses domain events + transactional outbox where async (§16.5).

### 7.3 Key state machines

**Session:** `CREATED → IN_PROGRESS → (PAUSED_BY_SYSTEM) → SUBMITTED → EVALUATING → EVALUATED → REPORTED` with terminal branches `EXPIRED`, `INVALIDATED` (admin/integrity), `ABANDONED`. Reset (admin-only, audited) creates a **new** session; it never rewinds an old one (immutability P3).

**SessionStep:** `PENDING → ACTIVE → SUBMITTED → EVALUATED`, terminal `SKIPPED`, `TIMED_OUT` (server timer authoritative; grace window of 5s for in-flight auto-saves).

**Invitation:** `PENDING → SENT → OPENED → CONSUMED`, terminal `EXPIRED`, `REVOKED`. Consumption is single-use and atomic (unique constraint + conditional update).

**Question / Pipeline / Rubric version:** `DRAFT → PUBLISHED → ARCHIVED`; only DRAFT is editable; PUBLISHED is frozen forever; ARCHIVED hides from pickers but remains referencable by history.

**ScoreReport:** `PENDING → COMPUTED → PUBLISHED`, plus `SUPERSEDED` when a recalculation publishes a newer report version (old one remains readable).

---

## 8. System Architecture

### 8.1 Topology

```
                        ┌──────────────────────────────────────────────┐
                        │              Angular 17+ SPA                 │
                        │  Candidate │ Recruiter │ Interviewer │ Admin │
                        └───────┬───────────────────────┬──────────────┘
                          HTTPS REST (JSON)       WSS (STOMP)
                                │                       │
                        ┌───────▼───────────────────────▼──────────────┐
                        │        Spring Boot 3 — Modular Monolith      │
                        │  API │ AuthZ │ Domain modules │ WS broker    │
                        │  Scoring engine (pure lib) │ Outbox          │
                        └──┬────────┬──────────┬──────────┬────────────┘
                           │        │          │          │
                     ┌─────▼──┐ ┌───▼───┐ ┌────▼─────┐ ┌──▼──────────┐
                     │MySQL 8 │ │ Redis │ │ RabbitMQ │ │ MinIO / S3  │
                     │ truth  │ │cache/ │ │  queues  │ │  objects    │
                     └────────┘ │presence│ └────┬─────┘ └─────▲───────┘
                                └───────┘       │             │ artifacts
                                     ┌──────────▼──────────┐  │ (signed access)
                                     │  Code Runner Service │──┘
                                     │  (isolated network,  │
                                     │  ephemeral containers│
                                     │  no DB access)       │
                                     └──────────────────────┘
```

### 8.2 Trust zones

| Zone | Contents | Rules |
|---|---|---|
| **Public** | Browser, candidate token endpoints | Rate-limited, minimal surface, no PII beyond necessity |
| **Trusted application** | Spring Boot API, MySQL, Redis, RabbitMQ | Only zone with DB credentials; all business logic |
| **Hostile execution** | Runner host + execution containers | No DB access, no inbound connections, egress only to RabbitMQ result queue and S3 test-bundle bucket (read) / result prefix (write); execution containers have **no network at all** |
| **Storage** | MinIO/S3 | Accessed only via API-issued signed URLs or runner service credentials scoped by bucket policy |

### 8.3 What stays in the monolith vs. what is isolated

**Inside the Spring Boot monolith:** everything except execution — auth, tenancy, jobs, pipelines, questions, sessions, evidence, scoring engine, integrity rules, reports, analytics, notifications, audit, WebSocket broker. Rationale: single team, single deployable, transactional integrity across the domain, dramatically simpler operations (ADR-1).

**Isolated:** the **code runner** — separate process, separate container/host, separate (or no) network, communicating exclusively via RabbitMQ messages and S3 objects. This is a security boundary, not a scalability whim.

**Logically isolated inside the monolith** (separate Gradle/Maven module, no Spring dependencies): the **scoring engine** — a pure JVM library taking value objects in, returning score objects out. This guarantees determinism and enables golden-file regression tests (§13.7).

---

## 9. Frontend Architecture

### 9.1 Application structure — one Angular workspace, one app, four portal areas

A single Angular application with **standalone components** and **lazy-loaded feature areas** per portal. Separate deployed apps per portal were considered and rejected for MVP: they quadruplicate auth, theming, and infra with no isolation benefit (the API is the security boundary, not the bundle). The router enforces portal boundaries; lazy loading keeps candidate bundle lean.

```
src/app/
├── core/                        # singletons, provided in app config
│   ├── auth/                    # token store, auth service, interceptor
│   ├── http/                    # ApiClient wrapper, error mapping, retry policy
│   ├── realtime/                # StompService: connect, auth, resubscribe, heartbeat
│   ├── permissions/             # PermissionService (resolved permission set)
│   ├── tenancy/                 # active-org context
│   ├── notifications/           # toast + in-app inbox stream
│   └── config/                  # runtime env, feature flags
├── shared/                      # stateless, reusable
│   ├── ui/                      # design system: button, table, badge, dialog, empty-state,
│   │                            #   skeleton, tabs, score-ring, evidence-chip, timeline…
│   ├── pipes/  directives/  utils/
│   └── monaco/                  # Monaco loader + wrapper (lazy)
├── features/
│   ├── auth/                    # login, register, invite-accept, reset
│   ├── candidate/               # invitation → verification → instructions →
│   │                            #   assessment player → coding env → progress → completion
│   ├── recruiter/               # overview, jobs, job-workspace, pipeline-designer,
│   │                            #   candidates, candidate-intelligence, decision-center,
│   │                            #   analytics, reports
│   ├── interviewer/             # dashboard, question-studio, live-room, scorecard
│   └── admin/                   # org, members, permissions, audit, integrity, system
└── app.routes.ts                # portal-level lazy routes + guards
```

### 9.2 State management

**Signals-first, no NgRx.** Angular 17 signals + lightweight signal stores per feature:

- **Server state**: per-feature `*Store` services owning signals + `httpResource`-style fetch/invalidate helpers; entity caches keyed by ID with explicit invalidation on mutations. No global normalized store — the domains are workflow-shaped, not graph-shaped.
- **Session-critical state** (assessment player): a dedicated `AssessmentSessionStore` acting as a client-side mirror of the server state machine — current step, server-offset-corrected timer, dirty answer buffer, auto-save queue, execution status. It is the only store allowed to buffer unsent writes, and it persists its buffer to `sessionStorage` for crash recovery.
- **Realtime state**: StompService exposes typed observables per subscribed topic; feature stores project them into signals.
- **Derived UI state** via `computed()`; effects only at boundaries (persistence, analytics).

### 9.3 API & WebSocket communication

- One generated, typed API client layer (OpenAPI-generated services in later prompts) behind a thin `ApiClient` that injects the base URL, org context header/path, and correlation ID.
- **HTTP interceptors** (ordered): auth token → tenant context → correlation ID → error normalization (maps backend error envelope §20.4 to a typed `ApiError`) → retry (idempotent GETs only, jittered backoff).
- **StompService** (singleton): connects lazily on first subscription, authenticates via CONNECT header token, auto-reconnects with exponential backoff, **resubscribes and re-synchronizes** — after reconnect, each feature re-fetches authoritative state via REST before trusting new WS events (events carry sequence numbers; gaps trigger re-fetch, §15.8).
- **Auto-save protocol**: debounced (2s) PATCH of answer drafts with client-generated revision ID; server acks with the persisted revision; conflicts impossible (single writer per session token).

### 9.4 Routing, guards, error/loading strategy

- **Guards**: `authGuard` (authenticated), `portalGuard` (membership/actor type matches portal), `permissionGuard(perm)` (fine-grained, data-driven from route config), `activeSessionGuard` (candidate cannot exit assessment accidentally — confirmation + state preservation), `pendingChangesGuard` for editors.
- **Error handling**: global `ErrorHandler` → structured log + user-facing toast for unexpected errors; typed `ApiError` handled locally where actionable (validation → inline field errors; 403 → contextual "no access" state; 404 → designed not-found panel; network → retry affordance). The assessment player has its own resilience layer: failures never discard the local answer buffer.
- **Loading**: skeleton screens (not spinners) for primary surfaces; `defer` blocks for heavy panels (Monaco, charts, replay timeline); route-level resolvers only for tiny critical data — otherwise render-then-fetch with skeletons.
- **Caching**: entity stores cache per org context; invalidation on mutation and on relevant WS events; HTTP `ETag`/`If-None-Match` honored for heavy list endpoints; Monaco and chart libs lazy-loaded once and reused.

### 9.5 Design-system foundation

A small internal UI kit (`shared/ui`) implements the AIA visual language (§21): design tokens (CSS custom properties: color, spacing, typography, radius, elevation, motion durations), light/dark themes from day one, dense-table and form primitives, and the signature components: **score ring**, **skill bar with evidence count**, **evidence chip** (click-through affordance), **session timeline**, **integrity badge**, **verdict tag**. No Bootstrap; Angular CDK for overlays/a11y primitives; charts via a single lightweight library (decided in the frontend prompt).

---

## 10. Backend Architecture

### 10.1 Style — modular monolith, clean architecture per module

One Spring Boot 3 deployable. Each module (§6) is a package with enforced internal layering:

```
com.acadelys.aia.<module>/
├── api/            # controllers, request/response DTOs, mappers — thin
├── application/    # use-case services, transactions, authorization, orchestration
├── domain/         # entities/aggregates, value objects, domain services, domain events, ports
└── infrastructure/ # JPA repositories/adapters, queue publishers, storage clients, external adapters
```

Rules (enforced with ArchUnit tests from Phase 1):

- `api` → `application` → `domain`; `infrastructure` implements `domain` ports. No layer skipping upward; controllers never touch repositories.
- **Cross-module calls only through the target module's `application` API or via domain events.** No module imports another module's `domain` internals or repositories.
- Entities never cross the API boundary — DTOs everywhere, mapped explicitly (MapStruct).
- The **scoring engine** is a separate build module (`aia-scoring-engine`) with zero Spring/JPA dependencies (§8.3).

### 10.2 Cross-cutting infrastructure

| Concern | Design |
|---|---|
| **Validation** | Bean Validation on DTOs (syntactic) + domain invariant checks in aggregates (semantic). Validation errors → 422 with field map (§20.4). |
| **Error handling** | Single `@RestControllerAdvice`: domain exceptions carry stable error codes (`AIA-SESSION-002`); unexpected exceptions → 500 with correlation ID, never stack traces. |
| **Transactions** | `@Transactional` at application-service boundary only. Domain event publication via **transactional outbox** (§16.5) — no dual-write between MySQL and RabbitMQ. |
| **Authorization** | Method security with a custom `PermissionEvaluator` resolving `module:action` against the caller's org membership; tenant context established by a filter from the JWT + path org ID (must match, §18.6). |
| **Auditing** | Declarative `@Audited(action=…)` AOP on privileged application services → `audit_logs` insert **in the same transaction** as the change. |
| **Time** | Injected `Clock` everywhere; no static `Instant.now()` in domain code (testability, scoring determinism). |
| **IDs** | ULIDs (sortable, non-enumerable) as public identifiers; `BIGINT` surrogate PKs internal (§11.2). |
| **Observability** | JSON structured logs (logstash encoder) with correlationId/orgId/userId MDC; Micrometer metrics (latency, error rate, session durations, completion, queue depth, runner timings); Actuator health; OpenTelemetry tracing-ready. |
| **API docs** | springdoc-openapi; annotations on controllers are part of the definition of done. |

### 10.3 What is synchronous vs. delegated

Application services execute synchronously: CRUD, session state transitions, answer persistence, evidence writes, report reads. They **publish work** for: code execution, scoring computation, report/PDF generation, exports, fraud batch analysis, notifications, replay compaction, analytics aggregation (§16). WebSocket fan-out happens in listeners on domain events, never inline in request threads.

### 10.4 Module-to-deployable mapping

| Deployable | Contents |
|---|---|
| `aia-api` (Spring Boot) | all modules §6 except runner; embedded STOMP broker (simple broker MVP; relay-ready, ADR-5) |
| `aia-runner` | queue consumer + container orchestration + result normalization; **no MySQL dependency** |
| `aia-scoring-engine` (library) | consumed by `aia-api`; independently versioned & golden-tested |

---

## 11. Database Architecture

MySQL 8 (InnoDB, `utf8mb4`), migrations via **Flyway** (append-only migration history). The PDF's minimal table set (§8 PDF) is accepted as a starting skeleton and **deliberately improved**; all deviations documented in §11.10.

### 11.1 Conventions

- Tables `snake_case` plural; PK `id BIGINT UNSIGNED AUTO_INCREMENT`; public identifier `public_id CHAR(26)` (ULID, unique, indexed) — external APIs never expose numeric PKs (enumeration resistance).
- Timestamps: `created_at DATETIME(3) NOT NULL`, `updated_at DATETIME(3)` on mutable tables; all UTC.
- Soft delete `deleted_at DATETIME(3) NULL` **only** on operator-managed catalog entities (jobs, questions-head, pipelines-head, skills, candidates, users, organizations). **Never** on historical/immutable records (versions, answers, code runs, events, evidence, score reports, audit logs) — those are governed by retention policy, not deletion flags.
- Optimistic locking `version INT` on concurrently edited aggregates (drafts, session, application).
- FKs `ON DELETE RESTRICT` by default (history must not cascade away); `CASCADE` only inside strict composition (e.g., `pipeline_version_steps` → `pipeline_versions`).
- JSON columns only for genuinely polymorphic payloads (answer payloads, event payloads, rule metadata, config documents); never for data that needs relational querying (skills, weights per skill in reports are relational).

### 11.2 Entity catalog (logical schema)

**Identity & tenancy**

```
users(id, public_id, email UNIQUE, password_hash, full_name, status,
      is_platform_admin BOOL, last_login_at, created_at, updated_at, deleted_at)
organizations(id, public_id, name, slug UNIQUE, status, settings_json, created_at, …)
roles(id, org_id NULL→system role, name, is_system BOOL)            UNIQUE(org_id, name)
role_permissions(role_id FK, permission VARCHAR)                    UNIQUE(role_id, permission)
organization_members(id, org_id FK, user_id FK, role_id FK, status, created_at)
                                                                    UNIQUE(org_id, user_id)
refresh_tokens(id, user_id FK, token_hash UNIQUE, expires_at, revoked_at, created_at)
```

**Jobs & pipelines**

```
jobs(id, public_id, org_id FK, title, description, stack_json, seniority_level,
     location, salary_range_json NULL, status, created_by FK users, timestamps, deleted_at)
pipelines(id, public_id, org_id FK, job_id FK, name, active_version_id FK NULL, timestamps)
pipeline_versions(id, pipeline_id FK, version_no, status ENUM(DRAFT,PUBLISHED,ARCHIVED),
     published_at, published_by, created_at)                        UNIQUE(pipeline_id, version_no)
pipeline_version_steps(id, pipeline_version_id FK, order_idx, type ENUM(SCREENING,QCM,QROC,
     CODE, DEBUG, SYSTEM_DESIGN, LIVE_CODING, CULTURE_FIT), title, duration_sec,
     question_selection_json, config_json)                          UNIQUE(pipeline_version_id, order_idx)
pipeline_templates(id, org_id FK NULL→system template, name, description,
     definition_json, created_by, timestamps)
```

**Skills & question bank**

```
skills(id, public_id, org_id FK, name, category, description, timestamps, deleted_at)
                                                                    UNIQUE(org_id, name)
questions(id, public_id, org_id FK, type ENUM(QCM,QROC,CODE,DEBUG,SYSTEM_DESIGN),
     current_version_id FK NULL, anti_cheat_level TINYINT, timestamps, deleted_at)
question_versions(id, question_id FK, version_no, status, title, statement MEDIUMTEXT,
     difficulty TINYINT, duration_hint_sec, options_json NULL(QCM), answer_key_json NULL,
     grading_spec_json, created_by, published_at, created_at)       UNIQUE(question_id, version_no)
question_version_skills(question_version_id FK, skill_id FK, weight DECIMAL(5,4))
                                                                    UNIQUE(question_version_id, skill_id)
question_tags(question_id FK, tag VARCHAR)                          UNIQUE(question_id, tag), INDEX(tag)
question_variants(id, question_version_id FK, statement MEDIUMTEXT, seed VARCHAR, created_at)
code_tasks(id, question_version_id FK, language, starter_code MEDIUMTEXT,
     test_bundle_ref VARCHAR→S3, test_visibility_json, limits_json, created_at)
                                                                    UNIQUE(question_version_id, language)
```

**Candidates, applications, invitations**

```
candidates(id, public_id, email, full_name, phone NULL, user_id FK NULL,
     timestamps, deleted_at)                                        UNIQUE(email) globally—see §11.5
applications(id, public_id, org_id FK, job_id FK, candidate_id FK, stage, status,
     source, timestamps)                                            UNIQUE(job_id, candidate_id)
invitations(id, public_id, application_id FK, token_hash UNIQUE, status,
     expires_at, sent_at, opened_at, consumed_at, revoked_at, reminder_count,
     created_by, created_at)
decisions(id, application_id FK, decided_by FK, decision ENUM(HIRE,MAYBE,NO_HIRE),
     rationale TEXT, score_report_id FK NULL, created_at)           append-only
```

**Sessions**

```
sessions(id, public_id, org_id FK, application_id FK, pipeline_version_id FK,
     status, integrity_status, started_at, submitted_at, expires_at,
     device_fingerprint_hash NULL, snapshot_ref VARCHAR NULL→S3, version INT, timestamps)
     -- ≤1 active session per application enforced via
     -- UNIQUE(application_id, active_flag) pattern (active_flag NULL when inactive)
session_tokens(id, session_id FK, token_hash UNIQUE, scope, expires_at, revoked_at, created_at)
session_steps(id, public_id, session_id FK, pipeline_version_step_id FK,
     question_version_id FK NULL, question_variant_id FK NULL, order_idx, status,
     started_at, submitted_at, deadline_at, time_spent_sec, created_at)
                                                                    UNIQUE(session_id, order_idx)
```

**Answers, code runs, uploads, events**

```
answers(id, public_id, session_step_id FK, question_version_id FK,
     payload_json, is_final BOOL, revision_no INT, client_revision_id CHAR(26),
     created_at)                        append-only; UNIQUE(session_step_id, revision_no)
uploads(id, session_step_id FK NULL, org_id FK, object_key VARCHAR, filename,
     content_type, size_bytes, checksum_sha256, scan_status, uploaded_by_ref, created_at)
code_runs(id, public_id, session_step_id FK, code_task_id FK, kind ENUM(RUN,SUBMIT),
     language, source_ref VARCHAR→S3, status ENUM(QUEUED,RUNNING,SUCCEEDED,FAILED,
     TIMED_OUT,KILLED,INFRA_ERROR), queued_at, started_at, finished_at, created_at)
code_run_results(id, code_run_id FK UNIQUE, tests_total, tests_passed,
     test_results_json, stdout_ref, stderr_ref, duration_ms, memory_peak_kb,
     metrics_json(lint, complexity), normalized_at)                 immutable
behavioral_events(id, session_id FK, session_step_id FK NULL, seq BIGINT,
     type VARCHAR, occurred_at DATETIME(3), payload_json)
     INDEX(session_id, seq); UNIQUE(session_id, seq)                append-only, hot table
replay_artifacts(id, session_id FK UNIQUE, object_key→S3, event_count,
     from_seq, to_seq, compacted_at)
```

**Live interviews**

```
live_rooms(id, public_id, session_id FK, status, scheduled_at, started_at, ended_at, config_json)
live_participants(id, live_room_id FK, participant_ref, role ENUM(HOST,OBSERVER,CANDIDATE),
     joined_at, left_at)
interview_notes(id, live_room_id FK, author_id FK, skill_id FK NULL, body TEXT,
     occurred_at, created_at)                                       append-only
rubric_scores(id, live_room_id FK, rubric_version_id FK, criterion_key, skill_id FK,
     scorer_id FK, value DECIMAL(5,2), comment TEXT, created_at)    append-only
```

**Evidence, scoring, integrity** — detailed in §12/§13; tables: `evidence`, `rubrics`, `rubric_versions`, `rubric_criteria`, `scoring_configs`, `score_reports`, `skill_scores`, `skill_score_evidence`, `integrity_signals`, `integrity_reviews`.

**Reports, analytics, audit, notifications**

```
report_documents(id, public_id, score_report_id FK, kind ENUM(CANDIDATE_REPORT),
     object_key→S3, status, generated_at, created_at)
report_exports(id, org_id FK, requested_by FK, kind ENUM(PDF,CSV), params_json,
     object_key NULL, status, expires_at, created_at)
analytics_snapshots(id, org_id FK, scope ENUM(JOB,ORG), scope_id, metric_set_json,
     computed_at)                                                   replaceable materialization
audit_logs(id, org_id FK NULL, actor_user_id FK NULL, actor_type, action VARCHAR,
     entity_type, entity_id VARCHAR, before_json NULL, after_json NULL,
     correlation_id, ip_hash, created_at)   append-only; INDEX(org_id, created_at),
                                            INDEX(entity_type, entity_id)
notifications(id, org_id NULL, recipient_ref, channel ENUM(EMAIL,IN_APP), template_key,
     payload_json, status, sent_at, read_at, created_at)
outbox_events(id, aggregate_type, aggregate_id, event_type, payload_json,
     status, created_at, dispatched_at)     transactional outbox (§16.5)
```

### 11.3 Index strategy (beyond FKs/uniques above)

- `sessions(org_id, status)`, `sessions(expires_at)` (expiry sweeper), `applications(org_id, job_id, stage)`, `invitations(expires_at, status)` (reminder job), `code_runs(status, queued_at)` (stuck-job sweeper), `questions` + `question_tags(tag)` + `question_versions(difficulty)` for bank filtering, `score_reports(application_id, created_at DESC)`, `integrity_signals(org_id, severity, status)`, FULLTEXT on `question_versions(title, statement)` (search until/unless Elasticsearch).
- `behavioral_events` is the highest-write table: minimal indexes (PK + `(session_id, seq)`), rows deleted after replay compaction (§12.4) to keep it small.

### 11.4 Organization isolation

- Every tenant-owned table carries `org_id` **denormalized even where derivable** (e.g., on `sessions`, `answers`-parents, `audit_logs`) so isolation never requires joins.
- A request-scoped `TenantContext` (from JWT + validated path org) is applied by a repository-layer guard: org-scoped repositories extend a base that appends the tenant predicate; ArchUnit forbids raw `EntityManager` usage in tenant modules. Candidate-token requests derive tenancy from the session, never from client input.
- Cross-org access is impossible by construction for org members; platform-admin cross-org reads use an explicit, audited "support access" code path.

### 11.5 Candidate identity model

`candidates` is a **global identity** (unique email) so one person's cross-org duplication is avoidable and a future candidate account ("suit sa progression") attaches cleanly via `candidates.user_id`. Org-visible candidate data flows through `applications` (org-scoped): an org only ever sees candidates that applied to its jobs. PII minimization: orgs see name/email/attachments of their applicants only.

### 11.6 Versioning & immutable history

Uniform head/version pattern for the three versioned aggregates:

| Head (mutable pointer) | Versions (immutable once published) | Pinned by |
|---|---|---|
| `pipelines.active_version_id` | `pipeline_versions` + steps | `sessions.pipeline_version_id` |
| `questions.current_version_id` | `question_versions` (+ variants, code tasks, skill links) | `session_steps.question_version_id`, `evidence`, `score_reports` |
| `rubrics.active_version_id` / `scoring_configs` | `rubric_versions` + criteria; `scoring_configs` rows immutable | `score_reports.rubric_version_id`, `.scoring_config_id` |

Editing a published version is impossible at the application layer (no update path) and unattractive at the DB layer (published rows excluded from update statements; verified by tests).

### 11.7 Session snapshots

At session start, the exact rendered content the candidate will see (step order, question version texts/variants, timers) is frozen: relationally via pinned version FKs, plus a rendered JSON snapshot persisted to S3 (`sessions.snapshot_ref`) for byte-exact audit/reproduction even if rendering logic later changes. Cheap insurance, strong reproducibility story.

### 11.8 Audit strategy

Dual-layer: (a) `audit_logs` for governance actions (§19), written transactionally with the change, including before/after diffs for sensitive mutations (rubric weights, score overrides, role changes); (b) immutability of the evidence/scoring chain means the *data itself* is an audit trail. Audit logs are exportable (org admin, platform admin) and never deletable through application code; retention handled by ops policy.

### 11.9 JSON usage policy

Allowed: `answers.payload_json` (per-type schemas, validated server-side), `behavioral_events.payload_json`, `question_versions.options_json/grading_spec_json`, `pipeline_version_steps.config_json`, `integrity metadata`, `settings`, analytics materializations. Forbidden: skill weights per report (relational `skill_scores`), permission sets (relational), anything filtered/sorted/joined in queries.

### 11.10 Documented deviations from the PDF data model

| # | PDF | Deviation | Justification |
|---|---|---|---|
| D1 | `users.role` column | Roles on `organization_members` via `roles`/`role_permissions`; `is_platform_admin` flag | Fine RBAC (PDF §5.1) + multi-org membership impossible with one column |
| D2 | `questions.version` int, mutated in place | `question_versions` append-only + head pointer | PDF requires old versions auditable + reproducible scoring |
| D3 | `pipeline_steps.weight_json` | Weights move to rubric/scoring config; steps hold structure/timing only | Scoring config must be versioned & auditable independently of flow structure ("audit … sur quel barème") |
| D4 | `pipelines(version, is_active)` flat | Head + `pipeline_versions` + immutable steps per version | Session coherence; PDF: "flow versionné" |
| D5 | `skill_tags_json` on questions | First-class `skills` table + weighted join | Skill-based scoring needs referential integrity & aggregation |
| D6 | `scores` single mutable table | Immutable `score_reports` + relational `skill_scores` + evidence links | Reproducibility rule (PDF §10) forbids silent change |
| D7 | `session_steps.step_id` → live pipeline step | References immutable `pipeline_version_steps` + pinned `question_version_id` | Mid-session pipeline edits must not corrupt sessions |
| D8 | no evidence table | `evidence` + link tables | Core product concept (PDF §4 "Evidence-first") |
| D9 | `code_runs.result_json` blob | `code_run_results` structured + refs to S3 logs | Normalization, querying, large-log hygiene |
| D10 | no invitations table (endpoint only) | `invitations` with hashed single-use tokens, expiry, reminders | PDF §5.2 requires unique links + expirations + relances |
| D11 | `fraud_signals` kept | Renamed `integrity_signals` + `integrity_reviews` workflow | PDF §9 requires admin review endpoint; review must be stateful & audited |

---

## 12. Evidence Architecture

The defining principle: **every evaluative statement is backed by a navigable chain to its origin.**

### 12.1 Traceability chain

```
Candidate → Application → Session → SessionStep → QuestionVersion
   → Source record (Answer | CodeRun+Result | BehavioralEvent | InterviewNote | RubricScore | IntegritySignal)
      → Evidence (immutable, typed, skill-linked, valued)
         → SkillScore (aggregation, weighted)
            → ScoreReport (total, verdict)
               → Decision
```

Every arrow is a foreign key or an explicit link table — the recruiter UI walks this chain in reverse (Score → Skill → Evidence → Source).

### 12.2 Evidence model

```
evidence(
  id, public_id, org_id FK, session_id FK, session_step_id FK NULL,
  type ENUM(QCM_ANSWER, QROC_ANSWER, CODE_TEST_RESULT, CODE_EXECUTION_METRIC,
            CODE_QUALITY_SIGNAL, DESIGN_ARTIFACT, INTERVIEW_NOTE, INTERVIEWER_SCORE,
            REPLAY_OBSERVATION, INTEGRITY_SIGNAL),
  source_type VARCHAR, source_id BIGINT,          -- polymorphic ref to origin record
  question_version_id FK NULL,
  skill_id FK,                                     -- one evidence row per (source, skill)
  value_numerator DECIMAL(10,4), value_denominator DECIMAL(10,4),  -- normalized 0..1 raw signal
  polarity ENUM(POSITIVE, NEGATIVE, NEUTRAL),
  summary VARCHAR(500),                            -- human-readable one-liner for the UI
  detail_json,                                     -- type-specific structured detail
  producer VARCHAR, producer_version VARCHAR,      -- which evaluator produced it, at which version
  created_at
)  append-only; INDEX(session_id, skill_id), INDEX(source_type, source_id)
```

Design decisions:

- **One evidence row per (source, skill)**: a code run touching three skills yields three evidence rows, each independently weighable.
- **Evidence is produced by deterministic evaluators** (§13.3) at submission/execution time or at scoring time — but always *before* aggregation, and always recorded with `producer_version` so re-evaluation is diffable.
- **Human evidence** (interviewer notes/scores) enters the same table with `producer = human:<user_public_id>` — the scoring engine treats it as one more evidence source with rubric-defined weight.
- **Integrity signals become negative-polarity evidence** only when the scoring config says penalties apply; the signal itself lives in `integrity_signals` regardless (§18/§13.5).
- Evidence is **immutable**; a corrected evaluation writes new evidence rows under a new `producer_version` and a new score report — the old chain remains intact.

### 12.3 Evidence sources by question/step type

| Source | Evidence produced |
|---|---|
| QCM answer | correctness per question → per linked skill (weighted) |
| QROC answer | keyword/pattern rubric match score (deterministic grading spec); optional interviewer adjustment as separate evidence |
| Code run (SUBMIT) | per-test-group pass ratio → per skill; runtime/memory vs. limits |
| Code quality | lint findings count/severity, approximate complexity metric → "code quality" skill |
| Debug task | tests-fixed ratio, diff size sanity |
| System design | uploaded artifact existence/completeness + interviewer rubric scores |
| Live interview | rubric criterion scores, structured notes tagged to skills |
| Replay/behavioral | e.g., iteration cadence (neutral, contextual), paste-burst (feeds integrity, not skill) |
| Integrity | confirmed signals → penalty evidence (negative), controlled by scoring config |

### 12.4 Replay & behavioral event pipeline

1. **Capture** (client): assessment player batches events `{seq, type, ts, payload}` every 3s / 50 events; sequence per session guarantees ordering and idempotent ingest.
2. **Ingest** (API): validated, bulk-inserted into `behavioral_events` (hot MySQL table); relevant ones fan out to WS monitors and integrity rule stream.
3. **Compact** (async, on session submit): worker streams events → single compressed JSONL artifact in S3 (`replay_artifacts`), then purges hot rows past a retention window. Replay UI reads the artifact (or hot rows if not yet compacted).
4. **Replay rendering**: Monaco-based timeline scrubber reconstructing editor states from event deltas + run markers; keystroke-level fidelity is *not* required — edit-delta granularity (throttled ~1/s) balances fidelity, privacy, and volume.

---

## 13. Scoring Architecture

### 13.1 Determinism contract

```
ScoreReport = f(EvidenceSet, RubricVersion, ScoringConfig, QuestionVersionSet)
```

`f` is the pure `aia-scoring-engine` library: no I/O, no clock, no randomness, fixed-point decimal arithmetic (no floating-point drift), stable iteration order (sorted by public IDs). Same inputs ⇒ byte-identical output, guaranteed by golden-file tests.

### 13.2 Pipeline stages

```
1. COLLECT      evidence rows for the session (immutable set at compute time)
2. NORMALIZE    each evidence value → 0..1 via type-specific normalizer (declared in scoring config)
3. AGGREGATE    per skill: weighted mean of evidence (weights = question-skill weight ×
                evidence-type weight from rubric); record evidence coverage per skill
4. WEIGH        skill scores × rubric skill weights → weighted total (0..100)
5. PENALIZE     apply integrity penalties per scoring config (bounded, itemized)
6. VERDICT      thresholds from scoring config → HIRE / MAYBE / NO_HIRE
7. EXPLAIN      emit full computation trace (every intermediate value) into the report
```

### 13.3 Evaluators (evidence producers)

Deterministic, versioned evaluator components per evidence type (QCM matcher, QROC grading-spec matcher, code-test mapper, lint/complexity mapper, rubric-score mapper). Each stamps `producer_version`; upgrading an evaluator never rewrites old evidence — it enables an *optional, explicit* re-evaluation that produces a new report version.

### 13.4 Configuration model

```
rubrics(id, org_id, name, active_version_id)                 -- per job or org-level
rubric_versions(id, rubric_id, version_no, status, published_at, published_by)
rubric_criteria(id, rubric_version_id, skill_id, weight DECIMAL(6,5),
                evidence_type_weights_json, min_evidence_count)
scoring_configs(id, org_id, version_no, status,
                normalization_spec_json, penalty_rules_json,
                verdict_thresholds_json,   -- e.g. {hire:≥75, maybe:≥55}
                confidence_spec_json, published_at)          -- immutable rows
```

Weights are validated to sum to 1.0 at publication. Editing = new version; activation is audited with before/after diff.

### 13.5 Integrity penalties & confidence

- Penalties are **itemized line items** in the report (signal → rule → points), bounded by a config cap; a report is never silently reduced.
- **Evidence coverage / confidence**: each skill score carries `coverage = evidence_count / min_evidence_count` (capped at 1) and the report carries an aggregate confidence. A high score on thin evidence is visibly flagged — this operationalizes "explainable" beyond arithmetic.

### 13.6 Report persistence & reproducibility

```
score_reports(id, public_id, org_id, session_id FK, application_id FK,
   rubric_version_id FK, scoring_config_id FK, engine_version VARCHAR,
   report_version_no INT, status, total_score DECIMAL(6,2), verdict,
   confidence DECIMAL(4,3), penalty_total DECIMAL(6,2),
   computation_trace_json, published_at, created_at)
   UNIQUE(session_id, report_version_no)                     -- immutable once PUBLISHED
skill_scores(id, score_report_id FK, skill_id FK, raw DECIMAL(6,4),
   weighted DECIMAL(6,4), weight DECIMAL(6,5), coverage DECIMAL(4,3), evidence_count INT)
skill_score_evidence(skill_score_id FK, evidence_id FK, contribution DECIMAL(8,6))
```

Recalculation (recruiter changes rubric, evaluator upgraded, admin request) publishes report `n+1`, marks `n` SUPERSEDED — both remain readable; the UI defaults to latest and offers history. **Reproducibility check**: any report can be re-run through the engine with its pinned inputs and must reproduce exactly; this is exposed as an admin verification action and a CI test.

### 13.7 Testing strategy for scoring

Golden-file corpus (input evidence sets + configs → expected reports, committed to the repo), property tests (weight permutation invariance, monotonicity: more passed tests never lowers a skill score, penalty bounds), and mutation-style tests for the verdict thresholds. The engine's independence from Spring makes this cheap and fast.

---

## 14. Code Runner Architecture

**Threat model: every submission is a deliberate attack.** Assume attempts at container escape, resource exhaustion (fork bombs, memory bombs, infinite loops, disk filling), network exfiltration/SSRF, test tampering, and result forgery.

### 14.1 Execution flow

```
Angular (Monaco) 
  → POST /candidate/session-steps/{id}/code/run       (rate-limited, size-limited)
  → API validates session/step state, persists code_runs(QUEUED), stores source in S3
  → outbox → RabbitMQ aia.execution.request (message: run public_id, language,
       source ref, test bundle ref, limits — no PII, no DB ids)
  → Runner service consumes → provisions ephemeral container → injects source + tests
  → executes tests under hard limits → captures results/stdout/stderr
  → normalizes to ExecutionResultV1 → uploads logs to S3
  → publishes aia.execution.result
  → API consumes: persists code_run_results, produces evidence, emits WS status,
       updates session step
```

The candidate sees live status via WS (`QUEUED → RUNNING → …`); REST polling is the fallback.

### 14.2 Isolation requirements (binding for the implementation prompt)

| Dimension | Requirement |
|---|---|
| **Process** | One container per run, single-use, never reused; non-root UID, `no-new-privileges`, all capabilities dropped, seccomp default profile, PID limit (≈64) against fork bombs |
| **CPU** | Hard quota (e.g. 1 vCPU, cgroup-enforced); CPU-time rlimit inside container |
| **Memory** | Hard limit per language profile (e.g. 256–512 MB), swap disabled; OOM kill = `KILLED` result |
| **Time** | Wall-clock timeout per task (`code_tasks.limits_json`, default 10s run / 30s suite) enforced by the runner supervisor *outside* the container; overshoot ⇒ SIGKILL ⇒ `TIMED_OUT` |
| **Filesystem** | Read-only rootfs; tmpfs workdir with size cap (e.g. 64 MB); no host mounts; source+tests injected at start |
| **Network** | `network=none`. Absolute. Dependencies are pre-baked into per-language images |
| **Test isolation** | Hidden tests injected by the runner (never shipped to the client); test files read-only where the toolchain allows; framework output parsed from a structured reporter file, not trusted stdout, so printing fake "all tests passed" achieves nothing |
| **Container lifecycle** | Pull-once versioned images (`aia-runner-java:21-v3`); create → run → destroy; orphan sweeper kills anything older than max TTL |
| **Language support** | Profile-based: MVP = Java 21 + one of Python 3.12/JS Node 20 (per PDF example tests); adding a language = adding an image + profile, no code changes in the API |
| **Result normalization** | Single `ExecutionResultV1` schema regardless of language: status, per-test {id, name, passed, duration, message(truncated)}, stdout/stderr refs (size-capped, secrets-free), duration, peak memory, exit class |
| **Malicious code handling** | Any limit breach → deterministic terminal status (`TIMED_OUT`/`KILLED`), never `INFRA_ERROR`; repeated breaches emit integrity signals; runner host runs nothing else and holds no secrets beyond queue/storage credentials |

### 14.3 Runner service properties

Stateless consumer (horizontal scaling = more consumers), bounded concurrency per host, prefetch=1, idempotent by run ID (redelivery-safe: check-and-skip completed runs), dead-letter queue after N attempts → `INFRA_ERROR` surfaced honestly to the candidate with a free retry. The runner has **no MySQL access and no inbound API** — compromise of the runner yields queue/bucket credentials scoped to execution artifacts only.

---

## 15. Real-Time Architecture

WebSocket with STOMP over SockJS-free native WS (modern browsers only), single endpoint `/ws`, Spring's STOMP support. MVP uses the in-memory simple broker; the design is relay-compatible (Redis-backed or RabbitMQ STOMP relay) for multi-instance scaling (ADR-5).

### 15.1 Real-time use cases → channels

| Use case | Destination (topic) | Direction | Persistent? |
|---|---|---|---|
| Candidate session state & server timer sync | `/topic/sessions/{sessionId}/state` | S→C | derived from DB (re-fetchable) |
| Code execution status | `/topic/sessions/{sessionId}/executions` | S→C | yes (code_runs) |
| Auto-save acks | `/user/queue/session-acks` | S→C | yes (answers) |
| Live room presence | `/topic/live/{roomId}/presence` | S→C | transient |
| Live chat | `/app/live/{roomId}/chat` → `/topic/live/{roomId}/chat` | C↔S | persisted (interview record) |
| Collaborative code ops | `/app/live/{roomId}/code` → `/topic/live/{roomId}/code` | C↔S | periodic snapshots persisted |
| Live timer & room state | `/topic/live/{roomId}/state` | S→C | derived |
| WebRTC signaling (offer/answer/ICE) | `/app/live/{roomId}/signal` → `/user/queue/signal` | C↔S routed | transient |
| Recruiter session monitoring | `/topic/orgs/{orgId}/sessions/{sessionId}/monitor` | S→C | derived |
| In-app notifications | `/user/queue/notifications` | S→C | persisted (notifications) |

### 15.2 Event envelope

Every WS message uses one envelope:

```json
{ "type": "EXECUTION_STATUS_CHANGED", "v": 1, "seq": 1042,
  "ts": "2026-08-22T19:04:11.312Z", "correlationId": "…",
  "payload": { /* type-specific, minimal, IDs are public_ids */ } }
```

Principles: payloads carry **facts + IDs, not authorization-sensitive detail** (clients re-fetch rich data via REST where needed); `seq` is monotonic per topic-scope for gap detection; types share the domain-event vocabulary (§19).

### 15.3 Authorization

- CONNECT requires a valid JWT (org users) or session token (candidates) in the STOMP `Authorization` header, validated by a channel interceptor.
- SUBSCRIBE is authorized per destination: candidates only `sessions/{their sessionId}` topics; org users only `orgs/{their orgId}` and rooms they participate in; enforced server-side on every SUBSCRIBE frame — never assume topic obscurity.
- SEND destinations (`/app/**`) revalidate room membership and role (e.g., only HOST can send `timer:control`).

### 15.4 Reconnection & ordering

- Client reconnect: exponential backoff (1s → 30s cap, jitter), then **REST re-sync before trusting the stream** (fetch authoritative state, resubscribe, discard events with `seq ≤` synced point). Server keeps no per-client replay buffer in MVP — re-sync via REST is the recovery mechanism (simpler and sufficient because all persistent facts live in MySQL).
- Ordering: per-topic `seq` from a single producer path (the API); consumers treat out-of-order/gapped sequences as a re-sync trigger.
- Candidate timers are **server-authoritative**: WS pushes periodic `timeRemaining` corrections; the client clock only animates between corrections; expiry is enforced server-side regardless of client state.

### 15.5 Persistent vs transient

Rule: anything that affects evaluation or audit (chat in live interviews, code snapshots, execution results, notes) is persisted through the normal domain path and *then* broadcast; the WS layer itself is always a projection, never a source of truth. Presence, typing indicators, cursor positions, signaling are transient.

### 15.6 Live interview specifics (advanced phase)

- **Collaborative editing**: MVP-scope live coding uses a single-writer token model (one active writer at a time, explicit hand-off) — deliberately avoiding CRDT/OT complexity; upgrade path to Yjs documented if simultaneous editing becomes a requirement.
- **WebRTC**: STOMP carries signaling; media is P2P (1 host + 1 candidate + ≤2 observers) with public STUN; TURN/SFU deferred to production hardening. Video is **not recorded** in MVP scope (consent & storage complexity — flagged in §26).

---

## 16. Async Processing Architecture

### 16.1 Sync vs async decision table

| Workload | Mode | Rationale |
|---|---|---|
| CRUD, session transitions, answer save | Sync | user is waiting; single-DB transaction |
| Evidence writes at submission | Sync (same tx as submission) | must never be lost or lag the submission |
| **Code execution** | **Async (queue)** | seconds-long, hostile, isolated service |
| **Scoring computation** | **Async on session submit** | aggregates full evidence set; result pushed via WS/notification; typically sub-second but must survive retries |
| Report/PDF generation | Async | rendering is slow; user gets "generating…" then link |
| CSV exports | Async | potentially large; delivered via signed URL |
| Analytics aggregation | Async scheduled + event-triggered | dashboards read materialized snapshots |
| Fraud/integrity batch rules | Async (stream + on-submit sweep) | correlation across events/sessions |
| Notifications (email, reminders) | Async | external SMTP latency/failures must not block requests |
| Replay compaction | Async post-submit | pure housekeeping |
| Question CSV/JSON import | Async with progress | validation of large files |
| Invitation expiry / session expiry sweeps | Scheduled jobs | time-driven state transitions |

### 16.2 Roles of Redis vs RabbitMQ (strict separation)

- **RabbitMQ = work transport**: durable task queues with acknowledgment, retry, and dead-lettering. Topology: direct exchange `aia.direct` with queues `execution.request`, `execution.result`, `scoring.compute`, `report.generate`, `export.generate`, `notification.dispatch`, `integrity.analyze`, `replay.compact`, each with `…​.dlq`. Messages are versioned JSON (`messageVersion`), carry public IDs + correlation ID, and are **idempotently consumed** (dedup by message business key).
- **Redis = ephemeral speed layer**: permission-set cache, rate-limit counters (token bucket), WS presence registries, server-timer deadline cache, hot analytics counters, distributed locks for schedulers (Shedlock). **Redis is never a source of truth and never a queue** — losing Redis degrades performance, not correctness (ADR-3).

### 16.3 Reliability rules

Producers publish through the **transactional outbox** (`outbox_events` + poller) so a DB commit and its message can't diverge. Consumers are idempotent, use manual acks, bounded retries with backoff, then DLQ + alert. Every async job has a stuck-state sweeper (e.g., `code_runs` QUEUED > 5 min → retry or INFRA_ERROR).

### 16.4 What we deliberately do NOT queue

Auth, membership changes, question authoring, pipeline publication, decision recording — synchronous, transactional, simple. RabbitMQ exists for genuine background work, not architectural decoration.

### 16.5 Outbox & domain events

Domain modules raise domain events (§19) inside the transaction; an outbox dispatcher publishes them to RabbitMQ and/or the WS broadcaster. This single mechanism feeds async workers, real-time projections, and (later) analytics — one pipeline, three consumers.

---

## 17. Storage Architecture

S3-compatible object storage; MinIO in development; identical API in production. MySQL stores metadata + object keys; bytes live in objects only.

### 17.1 Buckets & naming

```
aia-uploads        candidate attachments, diagrams, documents
aia-code           code sources, test bundles, execution logs
aia-replays        compacted replay artifacts, session snapshots
aia-reports        generated PDFs, CSV exports
```

Key scheme (org-first for isolation & lifecycle): `org/{orgPublicId}/{domain}/{entityPublicId}/{artifact}`, e.g.
`org/01J…/sessions/01K…/uploads/01M…-architecture.png`, `org/01J…/code-runs/01N…/stdout.log`, `system/test-bundles/{codeTaskPublicId}.tar.gz`. Keys never contain user-supplied filenames (original name kept in `uploads.filename` metadata); no PII in keys.

### 17.2 Access control

- Browsers never receive bucket credentials. **Upload**: API validates (type/size/context) → issues pre-signed PUT (≤5 min TTL, content-type & length constrained) → client uploads → API confirms + records metadata (+ checksum). **Download**: pre-signed GET (≤15 min TTL) issued only after the standard permission check on the owning entity.
- Runner credentials: read `aia-code/system/test-bundles/*` + write `aia-code/…/results/*` only (bucket policy).
- Public access: none, on any bucket, ever.

### 17.3 Constraints & retention

| Content | Max size | Allowed types | Retention |
|---|---|---|---|
| Candidate attachments/diagrams | 10 MB | png, jpg, svg (sanitized), pdf, txt, md | with application, per org policy (default 24 months) |
| Code sources | 1 MB | text only | with session |
| Execution logs | 256 KB (truncated) | text | with session |
| Test bundles | 20 MB | tar.gz (authored by interviewers) | with question version (indefinite — needed for reproducibility) |
| Replay artifacts | 50 MB | jsonl.gz | with session |
| Reports/exports | 50 MB | pdf, csv | exports auto-expire 7 days; reports with application |

All uploads: extension + magic-byte validation, checksum recorded, `scan_status` field reserved for AV integration (hardening phase). Metadata (`uploads` table) is the authority for listing/authorization; lifecycle rules per bucket enforce expiry of exports and orphaned partial uploads.

---

## 18. Security Architecture

### 18.1 Authentication

- **Org users**: email+password → short-lived JWT access token (15 min; claims: `sub`, `orgId`, `roleId`, `tokenVersion`) + **rotating refresh token** in `httpOnly` `Secure` `SameSite=Strict` cookie, server-side hashed with reuse detection (stolen-token rotation replay revokes the family). Logout & role change bump `tokenVersion` (checked against a Redis-cached user record ⇒ near-immediate revocation despite stateless JWTs).
- **Passwords**: Argon2id (bcrypt fallback acceptable), pepper from secrets manager, breach-list check on set, generic error messages, constant-time comparisons, rate-limited login with progressive lockout + audit.
- **SSO (Google/Microsoft)**: post-MVP via Spring Security OIDC; account linking by verified email; architecture reserves `users.auth_provider`.
- **Candidates**: authenticate by **invitation → session token exchange**: invitation token (32B CSPRNG, stored hashed, single-use, expiring) is exchanged at session start for a scoped session token (also hashed, bound to the session, sliding expiry ≤ session window). Optional email OTP verification step before start (org-configurable, "verification" step of the candidate flow).

### 18.2 Authorization

Three mandatory gates per request (§5.3): permission check → tenant check → ownership check. WebSocket applies the same identity + per-destination checks (§15.3). Deny-by-default: unannotated endpoints fail closed (enforced by a startup check + ArchUnit).

### 18.3 Input & injection defenses

- SQL injection: JPA/parameterized queries only; ArchUnit bans string-concatenated queries and native queries outside vetted repositories.
- XSS: Angular auto-escaping; `bypassSecurityTrust*` banned by lint rule; question statements support a **sanitized markdown subset** rendered through a strict allowlist sanitizer (no raw HTML authoring); SVG uploads sanitized server-side; CSP: `default-src 'self'`, no inline scripts (hash allowances only for Angular needs), `frame-ancestors 'none'`.
- CSRF: the REST API is token-authenticated (Authorization header) ⇒ CSRF-immune by design; the **refresh-cookie endpoint is the exception** and is protected by `SameSite=Strict` + origin check + CSRF token double-submit.
- Uploads: §17.3 validation + size caps + no execution/serving from the app origin (signed S3 URLs on a distinct domain).
- JSON payloads: strict schema validation per answer/event type; unknown-field rejection on security-relevant DTOs; request size limits.

### 18.4 Rate limiting & abuse

Redis token buckets, keyed appropriately: login (per IP + per account), invitation token attempts (per IP, strict — this is a brute-forceable surface), code runs (per session: e.g. 20/hour + concurrency 1), event ingestion (per session), exports (per user). 429 with `Retry-After`.

### 18.5 Secrets & sensitive data

Secrets via environment/secret manager, never in the repo (dev `.env.example` only, docker-compose secrets); rotation-friendly (JWT keypair with `kid` rotation). PII inventory: candidate email/name/phone, attachments, answers/code, notes, fraud data — all org-scoped, minimized in logs (structured logging redacts email/token fields), encrypted in transit everywhere, at rest via storage/disk encryption; token columns store hashes only.

### 18.6 OWASP Top-10 mapping (AIA-relevant highlights)

| Risk | AIA exposure | Control |
|---|---|---|
| A01 Broken Access Control | multi-tenant, IDOR on public IDs, WS topics | 3-gate authz, tenant filter, ULIDs, per-SUBSCRIBE checks, negative tests in CI |
| A02 Crypto Failures | tokens, passwords, PII | Argon2id, hashed tokens, TLS, at-rest encryption |
| A03 Injection | SQL, XSS via question/statement/answers | §18.3 |
| A04 Insecure Design | scoring manipulation, timer trust, hidden test leakage | server-authoritative timers, runner-injected hidden tests, structured reporter parsing, immutability |
| A05 Misconfiguration | S3 public buckets, actuator exposure, CORS | private buckets + policy tests, actuator allowlist, exact-origin CORS |
| A07 AuthN failures | invitation token brute force, session fixation | 32B tokens hashed, strict rate limits, single-use consumption, rotation |
| A08 Integrity failures | queue message forgery, dependency risk | broker auth + vhost isolation, message schema validation, dependency scanning in CI |
| A09 Logging failures | missing forensic trail | audit logs + correlation IDs + security event alerts (lockouts, token reuse, cross-org attempts) |
| A10 SSRF | runner egress, URL-based imports | `network=none` containers, no user-supplied URL fetching in MVP |
| **AIA-specific** | hostile code execution | the entire §14 |

### 18.7 Audit logging (security view)

Every privileged mutation (role change, rubric activation, score override, session reset, export, fraud review, platform-admin org access) → `audit_logs` in-transaction, with actor, before/after, IP hash, correlation ID. Append-only; no delete/update code path; org admins see their org, platform admins see all.

---

## 19. Event Architecture

Three event families with distinct purposes, schemas, storage, and retention — never mixed in one table.

| Family | Purpose | Examples | Storage | Producer | Consumers |
|---|---|---|---|---|---|
| **Domain events** | Product facts; drive async work & real-time projections | `SESSION_STARTED`, `STEP_SUBMITTED`, `CODE_EXECUTION_COMPLETED`, `SCORE_REPORT_PUBLISHED`, `INVITATION_CONSUMED`, `INTERVIEW_COMPLETED`, `DECISION_RECORDED` | `outbox_events` (transport, pruned) — the domain tables themselves are the durable facts | aggregates via application services | RabbitMQ workers, WS broadcaster, analytics |
| **Audit events** | Governance/security record of *who did what* | `USER_ROLE_CHANGED`, `PIPELINE_VERSION_PUBLISHED`, `RUBRIC_ACTIVATED`, `SCORE_OVERRIDDEN`, `REPORT_EXPORTED`, `SESSION_RESET`, `FRAUD_SIGNAL_REVIEWED` | `audit_logs` append-only, long retention | `@Audited` AOP, same transaction | admin UIs, compliance export |
| **Behavioral events** | Raw candidate telemetry for replay & integrity | `EDITOR_CHANGED`, `CODE_RUN_TRIGGERED`, `PASTE_DETECTED`, `TAB_BLUR`, `TAB_FOCUS`, `FULLSCREEN_EXIT`, `STEP_OPENED`, `IDLE_RESUMED` | `behavioral_events` hot → compacted S3 artifact | assessment player (batched), validated server-side | replay renderer, integrity rules |

Distinctions that matter:

- A single user action can emit into multiple families (submitting a step: domain `STEP_SUBMITTED`; behavioral `STEP_SUBMIT_CLICKED` context; no audit event — candidates' normal actions are not audit events).
- **Audit answers "who changed the system"; domain answers "what happened in the product"; behavioral answers "what did the candidate physically do".**
- Behavioral events are *signals, not verdicts*: `PASTE_DETECTED` is data; only integrity rules (with thresholds, context, and review) turn patterns into `integrity_signals`.
- Naming: past-tense, `SCREAMING_SNAKE`, versioned payload schemas (`v` field); domain event vocabulary is shared with WS message types (§15.2) so the real-time layer is a projection of the same language.

---

## 20. API Architecture

### 20.1 Conventions

- Base path `/api/v1` (URI versioning; v2 only for breaking changes — additive evolution preferred).
- Resources: plural kebab-case nouns; hierarchy only where ownership is intrinsic: `/api/v1/orgs/{orgId}/jobs/{jobId}/pipelines`. Actions that aren't CRUD are explicit sub-resources or verbs-as-resources: `POST …/pipelines/{id}/versions/{v}/activation`, `POST …/sessions/{id}/reset`, `POST /candidate/session-steps/{id}/submission`.
- Methods: GET (safe), POST (create/actions), PUT (full replace, rare), PATCH (partial, JSON merge semantics), DELETE (archive/soft where applicable). No state changes on GET, ever.
- IDs in URLs are ULID public IDs.

### 20.2 Surface partitions

| Partition | Prefix | Auth |
|---|---|---|
| Org workspace | `/api/v1/orgs/{orgId}/…` | JWT + membership + permission |
| Candidate assessment | `/api/v1/candidate/…` | session token (scoped) |
| Invitation exchange | `/api/v1/invitations/{token}/…` | invitation token (pre-session) |
| Self | `/api/v1/auth/…`, `/api/v1/me/…` | JWT |
| Platform admin | `/api/v1/admin/…` | JWT + platform-admin |

(The PDF's endpoint sketch maps onto these partitions; e.g. `GET /api/candidate/sessions/{token}` becomes token-in-header `GET /api/v1/candidate/session` — tokens never in URLs, §26 note; `POST /api/jobs/{jobId}/invite` becomes `POST /api/v1/orgs/{orgId}/jobs/{jobId}/invitations`.)

### 20.3 Response envelopes

Success: the resource/collection directly (no wrapper). Collections:

```json
{ "items": [ … ],
  "page": { "number": 0, "size": 25, "totalElements": 312, "totalPages": 13 } }
```

Pagination: `?page=&size=` (size cap 100); cursor pagination reserved for event streams. Sorting: `?sort=createdAt,desc` (allowlisted fields). Filtering: documented flat params per endpoint (`?status=OPEN&tag=java&difficulty=2&q=…`) — no generic query language.

### 20.4 Errors

```json
{ "error": { "code": "AIA-SESSION-002", "message": "This assessment step has expired.",
    "correlationId": "…", "timestamp": "…",
    "fields": [ { "field": "email", "code": "INVALID_FORMAT", "message": "…" } ] } }
```

Status usage: 400 malformed, 401 unauthenticated, 403 forbidden (404 instead when existence itself is sensitive cross-tenant), 404, 409 state/version conflict, 410 expired invitation, 422 validation, 429 rate limit. Stable machine codes catalogued in a shared constants module used by both backend and frontend error mapping.

### 20.5 Idempotency & concurrency

- Candidate submissions and code-run requests accept an `Idempotency-Key` (client ULID); server dedupes and replays the original response — flaky-network safety on the most critical writes.
- Optimistic concurrency for edited drafts via `If-Match`/`ETag` (entity `version`); 409 on conflict with the current representation.
- All state-transition endpoints validate the state machine and return 409 with the actual state on illegal transitions.

### 20.6 Documentation

springdoc-openapi generates the spec; the OpenAPI file is a CI artifact and drives the generated Angular client. Every endpoint documents: permissions required, error codes emitted, idempotency behavior. (PDF deliverable: OpenAPI/Swagger — satisfied structurally.)

---

## 21. UX Architecture

### 21.1 Visual language — "AIA Signal"

Conceptual references (not copied): Linear (precision/density), Vercel (technical polish), Ashby (recruiting workflows), CodeSignal/HackerRank (assessment environments), Metaview (interview intelligence). AIA's own language:

- **Foundation**: near-monochrome neutral scale (warm graphite in light mode, deep slate in dark mode), one restrained accent (deep teal/petrol — deliberately *not* "AI purple"), and a strict **semantic signal palette** reserved for meaning only: evidence-positive green, evidence-negative amber/red, integrity violet-grey, neutral info. Color always encodes signal, never decoration.
- **Typography**: Inter (or equivalent grotesque) for UI; JetBrains Mono for code, IDs, scores, and metric values — monospace numerals give scoring surfaces their technical character. Tight, consistent type scale (12/13/14/16/20/28).
- **Density model**: two spatial modes — *dense* (tables, funnels, evidence lists, audit: compact rows, generous columns) and *focused* (assessment player, live room, report reading: generous whitespace, single-column rhythm). Never mixed within one surface.
- **Surfaces**: flat panels with hairline borders and subtle elevation on overlays only; radius 6–8px; no gradients except a single subtle brand moment on auth/invitation screens; zero fake 3D.
- **Motion**: 120–200ms ease-out transitions for state changes and drill-downs (the Score→Evidence traversal animates as a lateral descent to reinforce the chain); skeletons over spinners; no decorative animation.
- **States as first-class design**: every list/detail surface ships designed empty (with a helpful action), loading (skeleton), error (explanation + retry), and permission-denied states.
- Light and dark themes from day one via tokens; dark mode is the flagship mode for interviewer/coding surfaces, light for reading-heavy report surfaces — both fully supported everywhere.

### 21.2 Recruiter portal

| Area | UX architecture |
|---|---|
| **Overview** | Signal-dense home: active jobs strip, funnel deltas, sessions-in-progress live tile, awaiting-decision queue, integrity alerts. No vanity charts. |
| **Jobs** | Dense table (status, pipeline version, candidates by stage, completion rate), inline lifecycle actions, creation as a focused 2-step flow. |
| **Job Workspace** | The hub: tabs Pipeline / Candidates / Invitations / Analytics / Settings. Persistent header with job identity + pipeline version badge. |
| **Pipeline (designer)** | Vertical step list (not a gimmicky canvas): typed step cards with duration, question selection, ordering; version rail on the right (draft vs published, diff view); explicit "Publish version" with impact summary. |
| **Candidates** | Stage-grouped table with fit-score column (score ring micro-viz), integrity badge, session status; bulk invite; filters persistent per job. |
| **Candidate Intelligence** | See §21.5 — flagship. |
| **Decision Center** | Side-by-side comparison (up to 4 candidates), skill-by-skill deltas, evidence counts, decision recording with required rationale; decision history timeline. |
| **Analytics** | Funnel (invited→opened→started→completed→passed), score distribution histograms, per-question quality (discrimination, avg time), time-to-complete; export affordances on every view. |
| **Reports** | Generated-report library with status, share/export controls, version history of reports per candidate. |

### 21.3 Interviewer portal

| Area | UX architecture |
|---|---|
| **Interview Dashboard** | Today's schedule, assigned candidates with prep links (job, pipeline, prior evidence), pending scorecards queue. |
| **Question Studio** | Bank table (type, skills, difficulty, usage stats, version); editor with statement (markdown), skill weighting, grading spec; code-task sub-editor (starter code, test bundle upload, limits); version history rail with diff; import/export. |
| **Live Interview Room** | Three-zone layout: media strip (top/left), collaborative Monaco (center), tabbed right rail: Question Panel (script for current step) / Scorecard (rubric criteria as guided inputs, per skill) / Notes (timestamped, skill-taggable) / Evidence (auto-collected during the session). Timer and step controls in the room header, host-controlled. Post-interview: forced scorecard completion flow before the room "closes". |
| **Scorecard** | Rubric-guided: each criterion shows the skill, anchored scale descriptions, and a comment; the design makes skipping visible (coverage indicator) rather than blocking. |

### 21.4 Candidate portal

Designed to reduce anxiety and maximize fairness — calm, focused, zero dark patterns:

1. **Invitation** — branded landing: org, role, what to expect (steps, total time), deadline. One primary action.
2. **Verification** — email OTP (if org-enabled) + environment check (browser, screen, connection) presented as a friendly checklist.
3. **Instructions** — per-assessment rules, integrity notice (transparent about what is monitored — trust through honesty), practice sandbox for the editor.
4. **Assessment player** — persistent progress rail (steps, states), server-synced timer (calm until 20%, amber below), one step at a time, auto-save indicator ("Saved ✓ 12s ago"), explicit submit with confirmation.
5. **Coding environment** — Monaco full-height, language/theme controls, Run (visible tests) vs Submit distinction made explicit, test results panel with per-test status, execution status streamed live, output console.
6. **Session progress / interruption recovery** — reconnect banner with state preservation messaging; resuming lands exactly where the candidate left off.
7. **Submission & completion** — summary of completed steps, what happens next, org-configured feedback visibility. Never a dead end.

### 21.5 Flagship experience — Candidate Intelligence

One screen answering "should we hire this person?" with full traceability:

```
┌─ Identity bar: candidate, job, stage, session date, integrity badge, decision CTA ─┐
├─ Verdict strip: total score (ring) · verdict tag · confidence/coverage · rank      │
├────────────────────────┬───────────────────────────────────────────────────────────┤
│ SKILL PANEL            │ EVIDENCE PANEL (drill target)                             │
│ skill bars w/ weight,  │ level 1: skill summary + evidence list (chips: type,      │
│ score, coverage,       │          value, polarity, source step)                    │
│ evidence count —       │ level 2: evidence detail (normalized value, weight,       │
│ click drills right →   │          contribution to score)                           │
│                        │ level 3: ORIGINAL SOURCE inline: the answer as submitted, │
│ Strengths/weaknesses   │          the code diff + test results + output, the       │
│ (top/bottom evidence)  │          replay moment, the interviewer note verbatim     │
├────────────────────────┴───────────────────────────────────────────────────────────┤
│ Tabs: Scoring breakdown (full computation trace, penalties itemized)               │
│       Timeline (session events, runs, integrity signals in context)                │
│       Interview history (all sessions/rooms for this application)                  │
│       Report versions (reproducibility record: rubric vX, config vY, engine vZ)    │
└─────────────────────────────────────────────────────────────────────────────────────┘
```

The traversal **Score → Skill → Evidence → Source** is a stateful master-detail drill (breadcrumbed, URL-addressable at every level so any evidence view is shareable internally). This screen is specified first and built early (Phase 10) because it disciplines every upstream model.

### 21.6 Admin console

Organizations (platform) / Members & roles (permission matrix editor, dense) / Audit (filterable event table with before/after diff viewer) / Integrity review (signal queue: severity, session context, one-click jump into the session timeline, confirm/dismiss with rationale) / System status (queue depths, runner health, error rates) / Configuration (org settings, scoring config activation, retention).

---

## 22. Deployment Architecture

### 22.1 Environments

- **dev (docker-compose, PDF deliverable)**: `angular` (nginx dev or vite dev server), `spring-api`, `mysql`, `redis`, `rabbitmq`, `minio` (+console), `runner` (with access to a container engine — DinD or socket-scoped, hardened later), `mailhog` (email capture). One `docker compose up` = full runnable demo (MVP acceptance criterion).
- **production (target)**: same components; API horizontally scalable behind a load balancer (WS sticky sessions or STOMP relay per ADR-5); runner on dedicated host(s)/node-pool with no route to MySQL; managed MySQL/Redis/RabbitMQ/S3 where available; TLS termination at the edge; secrets from a manager.

### 22.2 CI/CD (per PDF §11)

Pipeline stages: frontend lint+test+build · backend test+Checkstyle+SpotBugs+build image · scoring-engine golden tests · Flyway migration validation against a disposable MySQL · ArchUnit architecture tests · OpenAPI artifact generation · dependency & image scanning · docker image publish · compose-based smoke test (create job → invite → submit QCM → run code → report exists).

### 22.3 Observability

JSON structured logs (correlationId, orgId, actor, module) shipped from all services; Micrometer/Prometheus metrics: API latency & error rate, session completion & duration, queue depth & consumer lag, runner execution time & failure classes, WS connection counts; alerting on DLQ growth, runner starvation, auth anomaly spikes; Actuator health per service; trace-ready via OpenTelemetry.

---

## 23. Development Roadmap

Sixteen phases; every phase ends with a runnable, demoable system. The PDF's suggested order is preserved with two deliberate changes: **Evidence lands before Scoring** (scoring consumes evidence; the reverse ordering in the prompt's example would force rework) and **Reports before Live Interview** (MVP acceptance criteria need reports; live is explicitly optional/advanced).

| Phase | Scope | Runnable outcome |
|---|---|---|
| **P0 Foundation** | Repo layout, docker-compose (MySQL/Redis/RabbitMQ/MinIO), Spring skeleton + Flyway + error/logging/OpenAPI infra, Angular workspace + design tokens + shell, ArchUnit, CI | Health checks green; empty shell deploys |
| **P1 Auth & Identity** | Users, JWT+refresh, login/register UI, `/me` | Users authenticate |
| **P2 Organizations & RBAC** | Orgs, members, roles/permissions, tenant filter, audit log core, admin member UI | Multi-tenant workspace with roles |
| **P3 Jobs** | Job CRUD + lifecycle, recruiter jobs UI | Recruiters manage jobs |
| **P4 Skills & Question Bank** | Skills, questions + versioning, QCM/QROC authoring, code-task authoring (bundle upload), import/export (async), Question Studio UI | Interviewers author versioned content |
| **P5 Pipelines** | Pipeline versions, steps, templates, designer UI, publication | Jobs get published interview flows |
| **P6 Candidates, Applications, Invitations** | Candidate/application model, invitation tokens + email (Mailhog), reminders job, recruiter candidate UI | Candidates can be invited |
| **P7 Assessment Sessions (QCM/QROC)** | Token exchange, session/step state machines, server timers, auto-save, snapshots, candidate player UI, behavioral event ingest | Candidate completes a non-code assessment |
| **P8 Code Runner** | Runner service, queue topology, one language image, Monaco environment, execution status via WS, result normalization, evidence from runs | Candidate solves a code task end-to-end |
| **P9 Evidence & Scoring** | Evidence writes for all types, rubric/scoring-config versioning, scoring engine + golden tests, score reports, verdicts | Submissions yield reproducible scored reports |
| **P10 Candidate Intelligence & Reports** | Flagship drill-down UI, report documents, PDF/CSV export (async), decision recording, **basic funnel + fit-score ranking** on the job workspace (simple aggregate queries; full analytics module in P12) | Recruiter sees funnel, ranking, and decides from evidence |
| **P11 Integrity** | Rule engine (≥2 rules: abnormal speed, paste bursts / multi-session), signals, review workflow, penalties into scoring, admin review UI | Fraud signals detectable & reviewable |
| **P12 Analytics & Decision Center** | Materialized funnel aggregation, score distributions, question quality stats, candidate comparison UI | Recruiter pilots the funnel at depth |
| **P13 Live Interviews** | Live room, presence/chat/collab code via STOMP, WebRTC signaling, scorecards → evidence | Live interview feeds the same evidence chain |
| **P14 Admin & Governance** | Platform admin console, audit UI, system templates, feature flags, retention jobs | Full governance surface |
| **P15 Production Hardening** | Replay UI polish, rate-limit tuning, pen-test fixes, SSO, STOMP relay, TURN, AV scanning, load tests, runbooks | Production-ready |

MVP acceptance (PDF §12) is fully met at **P11**: P10 delivers the end-to-end flow *including* the required funnel view, candidate ranking, and detailed report; P11 adds the required ≥2 fraud rules; audit logs have been live since P2; the docker-compose demo exists since P0.

### 23.1 Delivery status (as built)

The table above is the **original plan**. Delivery re-sequenced and re-scoped several phases; the authoritative as-built mapping is:

| Delivered phase | Actual scope | Original plan row(s) |
|---|---|---|
| **P2 Development Foundation** | P0 repo/compose/CI + P1 identity: users, Argon2id, JWT + rotating refresh, organizations, RBAC, tenant guard, audit, rate limiting, Angular auth | P0, P1, P2 |
| **P3 Jobs & Pipelines** | Jobs + immutably versioned pipelines, templates, pipeline builder UI | P3, P5 |
| **P4 Question Bank** | Skills taxonomy, versioned questions (QCM/QROC/CODE/DEBUG/SYSTEM_DESIGN), question ↔ step binding | P4 |
| **P5 Candidate Lifecycle** | Candidates, applications, secure invitations (hashed single-use tokens), recruiter candidate UI | P6 |
| **P6/P7 Assessment Session Engine** | Session snapshots pinned to pipeline versions, server timers, autosave, candidate player | P7 |
| **P8 Secure Code Execution** | Isolated Node.js runner, ephemeral no-network sandboxes, execution evidence | P8 |
| **P9 Deterministic Scoring** | Explicit rules, skill aggregation, verdicts, manual rubric review, immutable history | P9 |
| **P10 Application Workspace** | Recruiter decision surface: score + evidence explorer + notes + decisions + timeline | P10 (partial: drill-down UI, decisions) |
| **P11 Recruiter Analytics** | Org dashboard + job analytics (funnel, distributions, decision/skill stats) | P12 (partial) |
| **P12 AI Assistance (Groq)** | Optional advisory layer: AI summaries + QROC semantic suggestions; deterministic engine stays authoritative | new — not in original plan |
| **P13 Final Hardening & Delivery** | Audit, polish, security/performance review, docs, demo data, screenshots, report sync | P15 (partial) |

**Deliberately deferred to future perspectives (not implemented):** production deployment, Google/Microsoft SSO, full WebSocket live interview (P13 of the original plan), advanced fraud/integrity analysis (P11 of the original plan), PDF/CSV export, admin governance console (P14 of the original plan).

---

## 24. Architectural Decision Records

**ADR-1 — Modular monolith + one isolated runner (vs microservices).**
*Decision:* single Spring Boot deployable with enforced internal module boundaries; only the code runner is a separate service. *Reason:* one small team; the domain is transactionally cohesive (session→evidence→score must be consistent); operational simplicity; the only genuine isolation requirement is security (hostile code), not scale. *Alternatives:* microservices per module (rejected: distributed transactions, infra burden, no team to justify it); pure monolith including execution (rejected: unacceptable security blast radius). *Trade-offs:* single deployable couples release cadence; module discipline must be enforced by ArchUnit or it erodes; extraction later is possible because modules communicate via application APIs + events.

**ADR-2 — MySQL 8 as sole source of truth.**
*Decision:* all durable state in MySQL; Redis/RabbitMQ/S3 hold only derived, transient, or binary data. *Reason:* imposed by spec; strong consistency fits evidence/audit requirements; one backup/restore story. *Alternatives:* event sourcing (rejected: elegant fit for evidence but disproportionate complexity; append-only tables give 80% of the value); Postgres (not offered by spec). *Trade-offs:* MySQL JSON querying is weaker — mitigated by keeping queryable data relational (§11.9); analytics at scale may later need a read replica.

**ADR-3 — Redis = cache/presence/rate-limit only, never truth, never queue.**
*Decision:* as stated. *Reason:* losing Redis must degrade performance, not correctness; conflating cache with queue creates hidden durability assumptions. *Alternatives:* Redis Streams as the queue (rejected: weaker delivery semantics/DLQ vs RabbitMQ, and both are already in the stack). *Trade-offs:* two infra components instead of one; accepted for clean semantics.

**ADR-4 — RabbitMQ (vs Kafka) for async work.**
*Decision:* RabbitMQ with direct exchanges, durable queues, DLQs. *Reason:* workloads are *tasks* (execute, generate, notify) needing acks/retry/DLQ — classic broker territory; Kafka's log semantics, partition ops, and retention model buy nothing at this scale. *Alternatives:* Kafka (rejected: operational overkill; PDF itself labels it "si ambitieux"); DB-polling job table (rejected as primary transport: fine for outbox, poor for fan-out and runner decoupling). *Trade-offs:* no replayable log for late consumers — acceptable; durable facts live in MySQL and can be re-published.

**ADR-5 — WebSocket via Spring STOMP, simple broker first, relay-ready.**
*Decision:* one `/ws` endpoint, STOMP semantics, in-memory broker for MVP, destinations designed so a Redis/RabbitMQ relay swap needs no client change. *Reason:* imposed stack; STOMP gives subscription semantics, per-destination auth, and user queues out of the box. *Alternatives:* raw WS + custom protocol (rejected: reinvention); SSE for one-way feeds (rejected: bidirectional needs — chat, collab, signaling). *Trade-offs:* simple broker binds WS to single-instance or sticky sessions until the relay is enabled in hardening.

**ADR-6 — S3/MinIO for all binary artifacts.**
*Decision:* four buckets, org-first keys, pre-signed URL access only, metadata in MySQL. *Reason:* imposed; keeps MySQL lean; signed URLs move bytes off the API path. *Alternatives:* DB BLOBs (rejected: backup bloat, memory pressure); serving files through the API (rejected as default: doubles bandwidth through the JVM; retained only where response filtering is required). *Trade-offs:* two-phase upload (sign→PUT→confirm) needs an orphan-cleanup job.

**ADR-7 — Code runner as queue-fed, network-less container executor.**
*Decision:* separate service; per-run ephemeral containers with `network=none`, cgroup CPU/memory caps, external wall-clock supervisor, structured-reporter result parsing; no DB access. *Reason:* hostile-code boundary must be absolute; queue decoupling lets the runner live in a different network zone and scale independently. *Alternatives:* in-API Docker exec (rejected: API host compromise risk); Kubernetes Jobs per run (deferred: right for scale, wrong for a compose-based deliverable); Firecracker/gVisor (noted as hardening upgrade, not MVP). *Trade-offs:* container cold-start latency (~1–2s) accepted; mitigated later by pre-warmed pools if needed.

**ADR-8 — Deterministic scoring as a pure, versioned library.**
*Decision:* `aia-scoring-engine` with zero Spring/IO deps; fixed-point arithmetic; engine version stamped into every report; golden-file CI corpus. *Reason:* reproducibility is a contractual product rule (PDF §10); purity makes it testable and auditable. *Alternatives:* scoring in application services (rejected: determinism erodes silently); rules-engine DSL like Drools (rejected: opacity contradicts explainability). *Trade-offs:* config expressiveness bounded by the engine's declared normalizers/penalty types — a feature, not a bug.

**ADR-9 — First-class immutable evidence model.**
*Decision:* `evidence` table, one row per (source, skill), polymorphic source refs, append-only, producer-versioned; scores link to evidence with contribution values. *Reason:* the product's core promise (Score→Skill→Evidence→Source) must be structural, not a UI trick. *Alternatives:* deriving evidence at read time from raw records (rejected: evaluator changes would silently rewrite history; drill-down queries become unboundedly complex). *Trade-offs:* storage growth (rows are small; acceptable) and discipline that every evaluator writes evidence (enforced by tests).

**ADR-10 — Head/version pattern for questions, pipelines, rubrics; sessions pin versions + S3 snapshot.**
*Decision:* as §11.6–11.7. *Reason:* auditable old versions (PDF §5.3), reproducibility, mid-session coherence. *Alternatives:* temporal tables (rejected: MySQL support is manual anyway); copy-on-invite full duplication (rejected: storage waste, lineage loss — the S3 snapshot gives the byte-exact record at trivial cost). *Trade-offs:* head+version joins add mild query complexity; encapsulated in repositories.

**ADR-11 — Behavioral events: hot MySQL table → compacted S3 artifact.**
*Decision:* as §12.4. *Reason:* live monitoring and integrity rules need queryable recent events; long-term replay needs cheap bulk storage; keeping millions of rows in MySQL forever serves nobody. *Alternatives:* events straight to S3 (rejected: no live queries); keep all in MySQL (rejected: growth, backup cost). *Trade-offs:* replay reader handles two sources (hot/compacted) behind one interface.

**ADR-12 — Multi-tenancy: shared schema, row-level `org_id`, infrastructural enforcement.**
*Decision:* as §11.4, with denormalized `org_id` and repository-layer tenant guard. *Reason:* one schema keeps migrations/ops simple at PFE-to-startup scale; the guard centralizes the risk. *Alternatives:* schema-per-tenant (rejected: migration fan-out, connection routing complexity); separate DBs (rejected: same, worse). *Trade-offs:* row-level isolation depends on code correctness — mitigated by the shared guard, ArchUnit bans, denormalized org columns, and mandatory cross-tenant negative tests in CI.

**ADR-13 — Auth: JWT access + rotating refresh cookie; candidates on scoped session tokens.**
*Decision:* as §18.1. *Reason:* stateless API scaling with near-immediate revocation via tokenVersion cache; candidates must not need accounts to take an assessment (funnel friction), and their tokens must be narrower than any role. *Alternatives:* server sessions (rejected: WS + horizontal scale friction); long-lived JWT in localStorage (rejected: XSS blast radius); forcing candidate accounts (rejected for MVP: completion-rate killer; optional account attach preserved via `candidates.user_id`). *Trade-offs:* refresh-cookie endpoint needs CSRF care (§18.3); token-family bookkeeping adds a table.

**ADR-14 — Audit as same-transaction append-only rows (vs async audit pipeline).**
*Decision:* `@Audited` AOP writing `audit_logs` in the business transaction. *Reason:* an audit record that can be lost when a queue hiccups is not an audit record; governance events are low-volume. *Alternatives:* async audit via outbox (rejected for privileged mutations; used only for high-volume domain analytics); DB triggers (rejected: logic hidden from the codebase). *Trade-offs:* marginal write latency on privileged operations — negligible at their frequency.

---

## 25. Risks & Mitigations

| # | Risk | Likelihood / Impact | Mitigation |
|---|---|---|---|
| R1 | **Runner escape or resource abuse** — the single worst outcome | M / Critical | Full §14 controls; runner in isolated zone with no DB/API access; scoped storage creds; hardening phase adds gVisor/Firecracker evaluation + pen test; orphan sweeper; alerting on limit-breach rates |
| R2 | **Cross-tenant data leak** (IDOR, missed tenant filter) | M / Critical | Infrastructure-level tenant guard, denormalized `org_id`, ULIDs, 404-for-existence policy, mandatory negative tests per endpoint in CI |
| R3 | **Scoring trust failure** (non-reproducible or inexplicable scores) | M / High | Pure engine + pinned versions + golden tests + stored computation trace + admin "verify reproducibility" action |
| R4 | **Invitation token brute force / leak** (unauth surface) | M / High | 32-byte hashed single-use tokens, strict per-IP rate limits, expiry, revocation, audit of consumption anomalies |
| R5 | **Candidate data loss mid-assessment** (network, crash, timer edge) | H / High | Auto-save with idempotency keys, sessionStorage buffer, server grace window on deadlines, resumable sessions, reconnect re-sync protocol |
| R6 | **Scope explosion** (live interview + WebRTC + replay + adaptive in a PFE timeline) | H / Medium | Phased roadmap with MVP cut at P11; live interview single-writer + P2P constraints; adaptive interview explicitly deferred (§26) |
| R7 | **Behavioral event volume** degrading MySQL | M / Medium | Client batching/throttling, minimal indexes, compaction-and-purge pipeline, per-session ingest rate limits |
| R8 | **Module boundary erosion** in the monolith | M / Medium | ArchUnit gates in CI from P0; cross-module access only via application APIs/events; code review checklist |
| R9 | **WS scale-out surprise** (simple broker + multiple API instances) | L / Medium | Sticky sessions documented for first scale step; relay swap designed in (ADR-5); no client change required |
| R10 | **Integrity false positives harming candidates** | M / High (fairness/reputation) | Signals ≠ verdicts: human review workflow, bounded transparent penalties, candidate-facing monitoring disclosure, thresholds tuned before penalties activate |
| R11 | **Hidden test leakage** (test bundles reaching clients) | L / High | Bundles stored server-side only, injected by runner, never in any candidate-facing payload; visibility flags govern what test *names/results* candidates see |
| R12 | **PDF/CSV export leaking PII** | M / Medium | Permission-gated async generation, signed URLs with 7-day expiry, export actions audited, org retention policy |

---

## 26. Open Questions / Assumptions

Professional assumptions made (per instructions, without blocking questions):

1. **Candidate accounts optional** — assessments run on invitation/session tokens; account linkage (`candidates.user_id`) reserved for the "progress tracking" promise. *Assumed acceptable for MVP.*
2. **Tokens never in URLs** — the PDF sketch `GET /api/candidate/sessions/{token}` is amended to header-carried tokens (URLs leak via logs/referrers/history). Functional behavior unchanged.
3. **Candidate feedback visibility** is org-configurable (spec says candidates "reçoivent feedback" but orgs will demand control). Default: verdict-free summary after completion.
4. **Adaptive interview** (PDF "option"): the pipeline model reserves `question_selection_json` (rule-based selection hooks), but adaptive logic is out of the current roadmap through P15.
5. **AI variant generator** (PDF "option IA"): variants table exists; generation is manual/rule-seeded first; any LLM assist would be authoring-time only — never in the scoring path (PDF §6 scope).
6. **Elasticsearch/OpenSearch** deferred; MySQL FULLTEXT on question content until search volume justifies it.
7. **Live video recording**: not stored (consent, storage, and privacy weight); notes/rubric scores/code snapshots are the interview record. Deferred to future perspectives with legal review.
8. **Locale**: spec is French; platform ships i18n-ready (Angular i18n, externalized strings) with FR/EN from the start — assumption: Acadelys operates bilingually.
9. **Retention defaults** (24 months applications, 7 days exports) are placeholders pending Acadelys compliance/GDPR review — the architecture supports per-org configuration.
10. **Device fingerprint** stays "soft" (hash of coarse browser signals, integrity input only, disclosed to candidates) — no invasive fingerprinting.
11. **Salary field** stored as an optional structured range (`salary_range_json`), visible per-org policy.
12. **Debug & System Design question types**: modeled in the schema from P4 (types, uploads, rubric evidence) but their dedicated candidate UX ships after MVP; QCM/QROC/CODE carry the MVP acceptance test.

---

*End of document. Implementation begins with Prompt 02 (Phase P0–P1) and must conform to this architecture; deviations require an ADR amendment in this file.*




