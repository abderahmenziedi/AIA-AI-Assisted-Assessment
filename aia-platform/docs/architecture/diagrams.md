# Acadelys Interview Automator (AIA)

## Architecture Diagrams

| | |
|---|---|
| **Document** | diagrams.md |
| **Status** | Companion to the approved baseline — [01-product-system-architecture.md](01-product-system-architecture.md) |
| **Scope** | Visual companion only. The baseline prose remains the source of truth. |

All diagrams use Mermaid (v10-compatible syntax) and render natively on
GitHub.

---

## 1. System context

AIA serves two actor groups: **candidates**, who reach only the public,
token-keyed assessment surface, and **recruiters**, who work inside their
organization's tenant boundary. The platform is self-contained except for one
external dependency: the **Groq API**, called on demand by the optional AI
assistance layer. AI calls are strictly advisory — they read persisted
deterministic evidence and never feed back into scores, verdicts, or
decisions.

```mermaid
flowchart LR
    Cand[Candidate<br/>invited, token-keyed access]
    Rec[Recruiter<br/>organization member]
    subgraph AIA[AIA platform]
        Sys[AIA system<br/>evidence-first hiring]
    end
    Groq[Groq API<br/>external LLM]
    Cand -->|HTTPS| Sys
    Rec -->|HTTPS| Sys
    Sys -->|HTTPS · advisory only| Groq
```

---

## 2. Container view

The browser hosts a single Angular SPA served by **nginx**, which also
reverse-proxies `/api` and `/ws` to the Spring Boot **modular monolith**. The
backend is the only component holding database credentials: it owns MySQL
(the single source of truth), Redis (cache, rate limiting, presence — never
truth, never queue), RabbitMQ (async jobs) and MinIO (binary artifacts). The
**runner service** sits inside the platform perimeter but communicates
exclusively through RabbitMQ and S3, and creates ephemeral, network-less
sandbox containers through the Docker Engine API. Run results travel back
over the same AMQP channel.

```mermaid
flowchart TB
    subgraph Client[Client network]
        Browser[Browser<br/>Angular SPA]
    end
    subgraph Platform[AIA platform]
        Nginx[nginx<br/>static + reverse proxy]
        API[Spring Boot backend<br/>modular monolith]
        MySQL[(MySQL 8<br/>source of truth)]
        Redis[(Redis<br/>cache / rate-limit)]
        MQ[[RabbitMQ<br/>job queues]]
        S3[(MinIO<br/>S3 object storage)]
        Runner[Runner service<br/>Node 22 / TypeScript]
    end
    subgraph Sandbox[Sandbox isolation]
        Docker[Docker daemon]
        Box[Ephemeral containers<br/>network disabled]
    end
    Browser -->|HTTP/REST| Nginx
    Browser -->|WebSocket/STOMP| Nginx
    Nginx -->|proxy /api · /ws| API
    API -->|SQL| MySQL
    API -->|RESP| Redis
    API -->|AMQP| MQ
    API -->|S3| S3
    MQ -->|AMQP jobs / results| Runner
    S3 -->|S3 test bundles| Runner
    Runner -->|Engine API| Docker
    Docker -->|spawn / destroy| Box
```

---

## 3. Authentication & session flow

Login verifies Argon2id credentials and returns a short-lived JWT access
token (held in browser memory only) plus a rotating refresh cookie —
HttpOnly, `SameSite=Strict`, scoped to `/api/v1/auth`. Every refresh rotates
the token and revokes its predecessor; presenting an already-rotated token is
treated as **reuse** and revokes the entire token family, forcing a fresh
login. Logout is authenticated by the same cookie and revokes the active
family server-side.

```mermaid
sequenceDiagram
    autonumber
    participant U as User
    participant B as Browser
    participant A as Auth API
    participant DB as MySQL
    U->>B: Enter credentials
    B->>A: POST /auth/login
    A->>DB: Verify Argon2id hash
    A-->>B: Access token + refresh cookie
    Note over B: Access token in memory only,<br/>cookie is HttpOnly, SameSite=Strict,<br/>scoped to /api/v1/auth
    B->>A: API request (Bearer token)
    A-->>B: Response
    Note over B,A: Access token expired
    B->>A: POST /auth/refresh (cookie)
    A->>DB: Validate rotation family
    alt Token valid
        A->>DB: Rotate: revoke old, issue new
        A-->>B: New access token + cookie
    else Reuse detected
        A->>DB: Revoke entire family
        A-->>B: 401 — forced re-login
    end
    B->>A: POST /auth/logout (cookie)
    A->>DB: Revoke refresh family
    A-->>B: Cookie cleared
```

---

## 4. Assessment session flow

Accepting an invitation creates the assessment session once, pinned to the
active pipeline version (step snapshots and frozen question version
references). Starting a step opens a **server-authoritative timer** — client
clocks are never trusted — and answers autosave idempotently so a reload
never loses work. On code steps, run requests are queued to the isolated
runner; only aggregate counters return to the candidate while full execution
evidence is persisted. Steps are submitted in strict sequence and the session
completes with a retry-safe confirmation.

```mermaid
sequenceDiagram
    autonumber
    participant C as Candidate
    participant A as Backend API
    participant Q as RabbitMQ
    participant R as Runner
    participant DB as MySQL
    C->>A: Accept invitation (token)
    A->>DB: Create session (pinned snapshot)
    A-->>C: Session state
    C->>A: Start step
    A->>DB: Open step, start server timer
    A-->>C: Step content + deadline
    loop While answering
        C->>A: Autosave answer
        A->>DB: Upsert draft (idempotent)
        A-->>C: Saved
    end
    opt Code step
        C->>A: Request code run
        A->>Q: Publish run job
        Q->>R: Deliver job
        R->>Q: Publish result
        Q->>A: Deliver result
        A->>DB: Persist execution evidence
        A-->>C: Aggregate counters only
    end
    C->>A: Submit step
    A->>DB: Confirm submission
    C->>A: Complete session
    A->>DB: Mark completed
    A-->>C: Confirmation
```

---

## 5. Code execution sandbox

Every code run follows the same containment path: the backend publishes a
versioned job to RabbitMQ; the runner pulls the test bundle from MinIO
(hidden tests never reach the candidate); the Docker daemon spawns an
ephemeral container with network disabled, all capabilities dropped,
no-new-privileges, a read-only root filesystem, tmpfs work directories, and
memory/CPU/PID ceilings; a wall-clock timeout and output caps bound the
execution; and the captured results return over AMQP to be persisted as
immutable execution evidence.

```mermaid
flowchart TB
    subgraph Trusted[AIA platform — trusted zone]
        API[Backend API]
        MQ[[RabbitMQ]]
        S3[(MinIO<br/>test bundles)]
        DB[(MySQL<br/>execution evidence)]
    end
    subgraph Hostile[Hostile execution zone]
        R[Runner service]
        D[Docker daemon]
        SC[Sandbox container<br/>network none · caps dropped<br/>read-only rootfs · tmpfs<br/>CPU / memory / PID ceilings<br/>wall-clock timeout · output caps]
    end
    API -->|publish run job| MQ
    MQ -->|deliver job| R
    R -->|pull test bundle| S3
    R -->|create + start| D
    D -->|spawn sandbox| SC
    SC -->|captured output| R
    R -->|publish result| MQ
    MQ -->|deliver result| API
    API -->|persist evidence| DB
```

---

## 6. Scoring & decision pipeline

Scoring is a pure function of the session snapshot, question versions, and
versioned scoring configuration. Submitted answers are evaluated by explicit
per-type rules — QCM exact key, QROC exact match, CODE as the pass ratio of
the latest terminal run — with uncertain QROC answers flagged for **manual
rubric review** rather than fabricated zeros. Question scores aggregate into
weighted skill scores, totals, and a verdict; the recruiter records an
append-only HIRE/MAYBE/NO_HIRE decision, and every step lands in the audit
trail with an immutable recalculation history. The AI assistance layer is a
strictly advisory side-path (dotted): it reads persisted evidence only, and
its labeled suggestions never mutate scores.

```mermaid
flowchart TB
    A[Submitted answers<br/>+ execution evidence] --> B{Per-type<br/>scoring rules}
    B -->|QCM: exact key| C[Question scores]
    B -->|QROC: exact match| C
    B -->|CODE: latest-run pass ratio| C
    B -->|uncertain QROC| M[Manual review<br/>rubric evaluation]
    C --> S[Skill aggregation<br/>weighted BigDecimal]
    M --> S
    S --> T[Totals + verdict<br/>versioned config]
    T --> D{Recruiter decision}
    D -->|HIRE / MAYBE / NO_HIRE| H[Decision history<br/>append-only]
    T --> L[(Audit trail<br/>immutable history)]
    H --> L
    AI[AI assistance — advisory only<br/>reads persisted evidence<br/>never mutates scores]
    L -.->|persisted evidence| AI
    AI -.->|labeled suggestions| D
```
