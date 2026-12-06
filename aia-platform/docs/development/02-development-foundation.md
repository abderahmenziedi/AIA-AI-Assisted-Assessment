# AIA — 02 Development Foundation

| | |
|---|---|
| **Phase** | Foundation (roadmap P0) — no business features |
| **Baseline** | [`docs/architecture/01-product-system-architecture.md`](../architecture/01-product-system-architecture.md) |
| **Status** | Implemented and verified |

## 1. Repository structure

```
frontend/                      Angular 20 application
  src/app/
    core/                      singletons: http client wrapper, interceptors,
      http/                      ApiService, ApiError model
      interceptors/             correlation-id, api-error normalization
      services/                 NotificationService, ThemeService
      global-error-handler.ts   last-resort ErrorHandler
    shared/
      components/              reusable presentational components (PlaceholderPage)
    features/                  lazy portal areas: auth, candidate, recruiter,
                               interviewer, admin (placeholder routes only)
    layout/app-shell/          shell: brand bar, theme toggle, outlet, toasts
  src/styles/                  design tokens (_tokens.scss) + base (_base.scss)
  src/environments/            environment.ts (prod) / environment.development.ts

backend/                       Spring Boot 3.5 modular monolith
  src/main/java/com/acadelys/aia/
    common/                    error envelope + handler, security config,
                               correlation filter, audit/pagination/validation seats
    infrastructure/            websocket, messaging, storage, openapi
    identity|organization|job|pipeline|skill|question|candidate|session|
    assessment|evidence|scoring|integrity|interview|report|notification/
                               bounded modules (package-info only — implemented
                               by their owning phases)
  src/main/resources/
    application[-local|-test|-prod].yml
    logback-spring.xml         console pattern (dev) / JSON (prod)
    db/migration/              Flyway (V1 baseline)
  config/checkstyle|spotbugs/  quality gate configuration

runner/                        isolated code execution service (implemented in phase P8)
infrastructure/                mysql init, redis.conf, rabbitmq + minio conventions
.github/workflows/ci.yml       frontend, backend, compose validation jobs
```

## 2. Technology versions

| Component | Version | Where pinned |
|---|---|---|
| Angular | 20.3.x | `frontend/package.json` |
| TypeScript (strict) | 5.9 | `frontend/package.json` |
| Java | 21 | `backend/pom.xml` (`java.version`) |
| Spring Boot | 3.5.5 | `backend/pom.xml` parent |
| springdoc-openapi | 2.8.9 | `backend/pom.xml` |
| AWS SDK (S3) | 2.29.x BOM | `backend/pom.xml` |
| MySQL | 8.4 | `docker-compose.yml` |
| Redis | 7.4 | `docker-compose.yml` |
| RabbitMQ | 4.1 (management) | `docker-compose.yml` |
| MinIO / mc | dated release tags | `docker-compose.yml` |
| Maven (wrapper) | 3.9.16 | `backend/.mvn/wrapper` |

## 3. Ports & service dependencies

| Service | Port(s) | Depends on |
|---|---|---|
| frontend (nginx in compose / ng serve locally) | 4200 | backend |
| backend API | 8080 | mysql, redis, rabbitmq, minio |
| MySQL | 3306 | — |
| Redis | 6379 | — |
| RabbitMQ | 5672 / 15672 (UI) | — |
| MinIO | 9000 / 9001 (console) | — |
| runner (implemented in P8, profile `runner`) | 8090 (health) | rabbitmq, minio |

## 4. Configuration model

- **Backend profiles**: `local` (default; localhost defaults, verbose health),
  `test` (H2 in MySQL mode, external health indicators disabled),
  `prod` (all values required from environment — fails fast, JSON logs,
  Swagger disabled).
- **Environment variables**: documented in [`.env.example`](../../.env.example)
  — `DATABASE_*`, `REDIS_*`, `RABBITMQ_*`, `S3_*`, `JWT_SECRET` (reserved for
  P1), `CORS_ALLOWED_ORIGINS`, ports.
- **Frontend environments**: dev points to `http://localhost:8080/api/v1`;
  production build uses same-origin relative URLs (`/api/v1`, `/ws`) behind
  the nginx proxy. Backend URLs are never hardcoded in feature code — always
  through `ApiService` + environment.

## 5. Development commands

| Task | Command |
|---|---|
| Infra only | `docker compose up -d mysql redis rabbitmq minio minio-init` |
| Full stack | `docker compose up -d` |
| Backend run | `cd backend && ./mvnw spring-boot:run` |
| Backend tests | `cd backend && ./mvnw test` |
| Backend full quality gate | `cd backend && ./mvnw verify` (tests + Checkstyle + SpotBugs + JaCoCo report) |
| Frontend run | `cd frontend && npm start` |
| Frontend tests | `cd frontend && npm test` |
| Frontend lint | `cd frontend && npm run lint` |
| Frontend build | `cd frontend && npm run build` |
| Compose validation | `docker compose config --quiet` |

Windows note: use `mvnw.cmd` instead of `./mvnw`. If JDK 21 is not the default
JDK, set `JAVA_HOME` to a JDK 21 installation before running Maven.

## 6. Architectural conventions (binding)

- **API**: base path `/api/v1`; error envelope
  `{"error": {code, message, correlationId, timestamp, fields[]}}`; stable
  machine codes (`common/error/ErrorCodes`); collections use `items` + `page`.
- **Backend modules**: one top-level package per bounded module; inside a
  module: `api / application / domain / infrastructure` layers; cross-module
  access only via application APIs or domain events. Enforced by
  `ArchitectureTest` (ArchUnit) — rules grow with each phase.
- **Database**: Flyway migrations `V<version>__<snake_case>.sql`, append-only,
  owned exclusively by the backend; Hibernate validates, never generates.
- **Messaging**: exchange `aia.direct`, queues `aia.<domain>.<action>` (+ `.dlq`),
  versioned JSON messages, public IDs only — see `infrastructure/rabbitmq/README.md`.
- **WebSocket**: single `/ws` endpoint; topic families documented in
  `WebSocketDestinations`; every SUBSCRIBE authorized per destination (denied
  entirely until P1).
- **Storage**: buckets `aia-uploads|code|replays|reports`; application code
  depends on `ObjectStoragePort` only (ArchUnit-enforced); access via
  pre-signed URLs.
- **Logging**: SLF4J only (no stdout — ArchUnit-enforced); correlation ID in
  MDC (`requestId`), echoed as `X-Request-Id`; JSON output in prod. Never log
  passwords, tokens, secrets or raw candidate data.
- **Frontend**: standalone components, signals, `OnPush`, `aia-` selector
  prefix; feature code uses `ApiService` (never raw URLs) and handles typed
  `ApiError`s; design tokens (`--aia-*`) are the only styling source of truth;
  light/dark via `data-theme` on `<html>`.

## 7. Naming conventions

- Java packages: `com.acadelys.aia.<module>`; classes carry no `Impl` suffix —
  adapters are named for what they are (`S3ObjectStorageAdapter`).
- Angular: kebab-case filenames; component selectors `aia-*`; route files
  `<feature>.routes.ts`; stores/services `<name>.service.ts`.
- SCSS tokens: `--aia-<category>-<name>`.
- Error codes: `SCREAMING_SNAKE` cross-cutting; `AIA-<MODULE>-<NNN>` for
  business codes (from P1 on).
- Git branches (assumption): `main` (stable), `develop` (integration),
  `feature/<phase>-<topic>`; CI runs on pushes to both and all PRs.

## 8. Quality gates

- **Backend**: Checkstyle (`backend/config/checkstyle/checkstyle.xml`,
  moderate correctness/readability set, fails build), SpotBugs (Medium+,
  empty exclusion file — exclusions require justification), JaCoCo report
  (thresholds arrive with business code), ArchUnit architecture tests.
- **Frontend**: ESLint (angular-eslint recommended + stylistic), strict
  TypeScript, Prettier config in `package.json`, Karma/Jasmine tests.
- Rules are configured deliberately; disabling a rule to make a build pass is
  not acceptable.

## 9. What deliberately does NOT exist yet

No authentication, no JWT handling, no users/organizations, no business
entities or tables, no business endpoints, no WebSocket topics, no queue
consumers, no bucket usage beyond creation, no runner logic. Each arrives
with its roadmap phase (architecture doc §23) — the next one is
**P1 Authentication & Identity**.
