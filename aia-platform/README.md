# Acadelys Interview Automator (AIA)

AIA is an evidence-first, multi-tenant technical hiring platform. It automates
the technical interview lifecycle — jobs, versioned interview pipelines,
question banks, secure asynchronous candidate assessments with sandboxed code
execution, deterministic skill-based scoring, and explainable recruiter
decisions. Its core promise: every score is explainable — a recruiter can
always navigate **Score → Skill → Evidence → Original answer**. Scoring is
deterministic and reproducible: same inputs + same configuration versions ⇒
same result.

**Status: feature-complete.** All planned phases (P0–P13) are delivered; P13
was the final hardening and delivery phase. Two extension phases were added
afterwards: **P14** (PDF report export) and **P15** (integrity / fraud-signal
detection).

## Feature highlights

### Hiring workflow

- **Jobs & pipelines** — tenant-scoped jobs with versioned interview pipelines
  (draft → activate → immutable versions) and reusable templates.
- **Question bank** — five question types (QCM, QROC, CODE, DEBUG,
  SYSTEM_DESIGN), a data-driven skills taxonomy, question versioning and a
  publish workflow with exact version pinning into pipeline steps.
- **Candidate lifecycle** — applications plus secure single-use invitation
  tokens (hash-stored, expiring, revocable) and a public candidate runtime
  keyed by token hash.
- **Assessment session engine** — pipeline-snapshot sessions pinned at
  invitation acceptance, server-authoritative per-step timers, autosaved
  answers and safe reload.

### Assessment integrity

- **Integrity signals (P15)** — candidate-side behavioral monitoring during
  sessions (tab switch, window blur, paste/copy, suspiciously fast submits)
  aggregated into per-session alerts with severities and an explicit
  OPEN / DISMISSED / CONFIRMED review lifecycle. Recruiters review signals in
  the application workspace integrity card; the deterministic score is never
  altered by integrity data — evidence, not judgment.
- **Identity & access** — Argon2id passwords, short-lived JWT access tokens
  held in memory only, a rotating HttpOnly `SameSite=Strict` refresh cookie
  scoped to `/api/v1/auth` with reuse-detection family revocation,
  cookie-authenticated logout, and organization-scoped RBAC.
- **Secure code execution** — an isolated Node 22 / TypeScript runner service
  consumes RabbitMQ jobs and executes candidate code in Docker containers with
  network disabled, all capabilities dropped, no-new-privileges, read-only
  rootfs, tmpfs workdirs, memory/CPU/PID ceilings, wall-clock timeouts and
  output caps. Test bundles live in MinIO and are never visible to candidates;
  every run is persisted as execution evidence.
- **Deterministic scoring** — explicit per-type rules (QCM exact key, QROC
  exact-match + manual-review flag, CODE = pass ratio of the latest terminal
  run), weighted skill aggregation, verdicts, manual rubric evaluation,
  audited score overrides and an immutable recalculation history.

### Decision support

- **Application workspace** — the canonical recruiter decision surface:
  evidence explorer (Score → Skill → Evidence → answer), internal notes,
  append-only HIRE/MAYBE/NO_HIRE decision history and an activity timeline.
- **Recruiter analytics** — organization dashboard and job analytics: cohort
  funnel, latest-score distributions, decision analytics, skill aggregation,
  completion times, URL-shareable filters and honest empty states.
- **Report exports (P14)** — CSV export plus an on-demand **PDF export**
  (OpenPDF) of organization applications, one page per application with job
  and creation-date filters, streamed directly to the recruiter.
- **AI assistance (optional, Groq-backed)** — on-demand candidate feedback
  summaries and advisory QROC review suggestions, generated only from
  persisted deterministic evidence: schema-validated, audited, rate-limited,
  labeled AI-generated, and degrading gracefully when unconfigured. The
  deterministic engine remains the single source of truth for scores,
  verdicts and decisions.
- **"AIA Signal" design system** — light/dark themes, WCAG AA contrast,
  responsive layouts (mobile drawer below 900px, mobile-first candidate
  screens) and accessible interactions (focus rings, live regions, labeled
  controls).

## Architecture at a glance

A **modular monolith** (Spring Boot 3) with one genuinely isolated service:
the **code runner**, the hostile-code execution boundary.

```mermaid
flowchart LR
    Browser[Angular SPA<br/>four portal areas] -->|HTTP/REST · WS/STOMP| API[Spring Boot<br/>modular monolith]
    API --> MySQL[(MySQL 8<br/>source of truth)]
    API --> Redis[(Redis<br/>cache / rate-limit)]
    API --> MQ[[RabbitMQ<br/>async jobs]]
    API --> S3[(MinIO<br/>S3 artifacts)]
    MQ --> Runner[Code runner<br/>isolated service]
    S3 -->|test bundles| Runner
    Runner -->|Docker Engine API| Sandbox[Ephemeral sandbox<br/>containers, no network]
```

The approved architecture baseline is
[`docs/architecture/01-product-system-architecture.md`](docs/architecture/01-product-system-architecture.md),
with six companion diagrams in
[`docs/architecture/diagrams.md`](docs/architecture/diagrams.md).

## Technology stack

| Layer | Technology | Version |
|---|---|---|
| Frontend | Angular (standalone, signals, strict TS) | 20.3 |
| Backend | Spring Boot / Java | 3.5.5 / 21 |
| Database | MySQL (Flyway migrations) | 8.4 |
| Cache | Redis | 7.4 |
| Queue | RabbitMQ | 4.1 |
| Object storage | MinIO (S3-compatible) | pinned release |
| Code runner | Node.js / TypeScript | 22 |
| Serving | nginx (frontend + `/api` / `/ws` proxy) | — |
| Build | npm / Maven wrapper | — |

## Quickstart (Docker Compose)

Prerequisite: Docker Desktop. For bare-metal local development you also need
Node.js ≥ 22 and a JDK 21 (builds use the Maven wrapper).

```bash
cp .env.example .env        # local defaults work out of the box
docker compose up -d        # infrastructure + backend + frontend
```

- Application: <http://localhost:4200>
- API documentation (Swagger UI): <http://localhost:8080/swagger-ui.html>
- RabbitMQ console: <http://localhost:15672> · MinIO console: <http://localhost:9001>

The code runner is profile-gated — the hostile-code boundary only starts on
demand:

```bash
docker compose --profile runner up -d
```

All configuration variables, defaults and documentation live in
[`.env.example`](.env.example). **Never commit a real `.env`.**

## Demo dataset

A reproducible end-to-end demo dataset (synthetic people only) exercises the
full product journey — organization, recruiter, skills, questions, job,
pipeline, invitations, candidate sessions, code execution, scoring, workspace
notes and decisions, and analytics:

```powershell
.\infrastructure\scripts\demo-aia-e2e.ps1
```

The script is safe to rerun: every run creates a new timestamped organization,
and it starts the runner profile automatically if needed.

The complete presenter walkthrough, including the two-browser live video
interview demo, is documented in
[`docs/demo/APP-FEATURES-DEMO.md`](docs/demo/APP-FEATURES-DEMO.md).

The concise account table and core presenter scenario are in
[`docs/demo/DEMO-README.md`](docs/demo/DEMO-README.md).

## Testing

| Suite | Stack | Scope |
|---|---|---|
| Backend | JUnit / MockMvc / H2 — `cd backend && ./mvnw test` | 220 tests |
| Frontend | Jasmine / Karma — `cd frontend && npm test` | 214 tests |
| Runner | Vitest — `cd runner && npm test` | unit + sandbox suites |
| Live validation | PowerShell — `infrastructure/scripts/live-validation-p2..p12.ps1` | per-phase end-to-end checks against the running stack |

CI (GitHub Actions, [`.github/workflows/ci.yml`](.github/workflows/ci.yml))
runs frontend lint/test/build, backend `./mvnw verify` (tests + Checkstyle +
SpotBugs + JaCoCo), runner typecheck/test/build, and Docker Compose config
validation. Quality gates are never disabled to force a build through.

## Repository layout

```
frontend/         Angular application (core / shared / features / layout)
backend/          Spring Boot modular monolith (bounded module packages)
runner/           Isolated code execution service (Node 22 / TypeScript)
infrastructure/   Service configuration (mysql, redis, rabbitmq, minio, docker) + scripts
docs/             architecture / development / design documentation
.github/          CI workflows
docker-compose.yml
.env.example
```

## Documentation

- Architecture: [baseline](docs/architecture/01-product-system-architecture.md) · [diagrams](docs/architecture/diagrams.md)
- Development guides: [foundation](docs/development/02-development-foundation.md) · [identity & authentication](docs/development/03-identity-authentication.md) · [jobs & pipelines](docs/development/04-job-pipeline.md) · [question bank](docs/development/05-question-bank.md) · [candidates & invitations](docs/development/06-candidates-applications-invitations.md) · [session engine](docs/development/07-assessment-session-engine.md) · [secure code execution](docs/development/08-secure-code-execution.md) · [scoring & evaluation](docs/development/09-scoring-evaluation-engine.md) · [application workspace](docs/development/10-application-workspace.md) · [recruiter analytics](docs/development/11-recruiter-analytics.md) · [AI assistance](docs/development/12-ai-assistance.md)
- Design: [AIA Signal design system](docs/design/AIA-DESIGN-SYSTEM.md) · [product UX map](docs/design/AIA-PRODUCT-UX-MAP.md)
- Operations: [Docker environment](infrastructure/docker/README.md) · OpenAPI at `/v3/api-docs` and `/swagger-ui.html` on a running backend

## Configuration & secrets

Optional integrations are **disabled by default** and activated purely through
environment variables — no credential belongs in a committed file.

| Integration | Master switch | Credentials |
|-------------|---------------|-------------|
| Invitation email (SMTP) | `MAIL_ENABLED` | `SMTP_HOST`, `SMTP_PORT`, `SMTP_USERNAME`, `SMTP_PASSWORD` |
| Invitation reminders | `INVITATION_REMINDERS_ENABLED` | — (uses the SMTP settings) |
| SSO (Google / Microsoft Entra) | `SSO_ENABLED` | `SSO_GOOGLE_CLIENT_ID/SECRET`, `SSO_MICROSOFT_CLIENT_ID/SECRET` |
| AI assistance (Groq) | `GROQ_ENABLED` | `GROQ_API_KEY` |

See `.env.example` for the full list. With a switch off, the feature degrades
gracefully (invitations fall back to log-only delivery, and so on).

> **Security notice.** An SMTP key was previously committed to
> `backend/src/main/resources/application.yml`. It has been removed and the
> configuration now reads `${SMTP_PASSWORD:}`, but the value remains in git
> history and **must be treated as compromised** — regenerate it in the SMTP
> provider and keep the new value only in your local environment. If this
> repository is ever published, scrub the history (for example
> `git filter-repo`) before doing so.

## Troubleshooting

- **SMTP `525 / 5.7.1 Unauthorized IP address`** — Brevo rejected the sending
  IP, not the credentials. See [BREVO_SMTP_FIX.md](BREVO_SMTP_FIX.md).
- **WebRTC media fails between networks** — only STUN is configured by
  default; add a TURN entry to `webrtc.iceServers` in the Angular environment
  file.

## License

Proprietary — © 2026 Acadelys, all rights reserved. See [LICENSE](LICENSE)
for the evaluation and academic-review terms.
