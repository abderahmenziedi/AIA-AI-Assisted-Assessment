# Deployment — Azure

How AIA is deployed on **Azure for Students**, what each Azure service can host,
and — importantly — what it **cannot** host. Read the platform-fit section before
provisioning anything.

> This document replaces the earlier Render + Vercel plan. `render.yaml` was
> removed. The frontend stays on Vercel; the backend and its dependencies run on
> an Azure VM.

## Live deployment

| | |
|---|---|
| VM | `aia-vm` — `Standard_B2as_v2` (2 vCPU / 8 GB), France Central |
| Resource group | `aia-rg` |
| Public IP | `20.19.210.49` |
| API base URL | `https://20.19.210.49.nip.io` |
| Frontend | `https://aia-platform-frontend.vercel.app` (Vercel) |
| Open ports | 22 (SSH), 80, 443 |
| Local sources | `D:\PFE WAEL\Project` |
| Remote app dir | `/opt/aia` |

### Automation

| Script | Runs on | Purpose |
|---|---|---|
| `infrastructure/scripts/azure-provision.ps1` | local | Creates the resource group, VM and NSG rules. `-WhatIf`, `-Delete` |
| `infrastructure/scripts/deploy-to-azure.ps1` | local | Packs sources, uploads over SSH, triggers the remote deploy |
| `infrastructure/scripts/azure-deploy.sh` | the VM | Installs Docker, generates secrets, builds and starts the stack |

```powershell
.\infrastructure\scripts\azure-provision.ps1      # once
.\infrastructure\scripts\deploy-to-azure.ps1      # every deploy
```

The deploy script **preserves an existing `/opt/aia/.env`**, so redeploying
never rotates the database password or the JWT secret.

### Why `nip.io`

The API must be HTTPS: browsers block an HTTPS page from calling an HTTP endpoint,
and the production refresh cookie is `Secure` + `SameSite=None` — a plain-HTTP
origin would silently lose the session. Let's Encrypt will not issue a
certificate for a bare IP, so the deployment uses `<ip>.nip.io`, a public
wildcard DNS service that resolves straight back to the IP. **No domain
registration required.**

Switching to a real domain later means: point its A record at the IP, re-run
`deploy-to-azure.ps1 -SiteAddress aia.example.com`, and update the two Vercel
variables. Nothing else changes.

## Subscription

| | |
|---|---|
| Account | `Yahya.Houaoui@esprit.tn` |
| Subscription | **Azure for Students** — `d1452d6c-35b1-4244-85d5-508e1004201e` |
| Tenant | `604f1a96-cbe8-43f8-abbf-f8eaf5d85730` (ESPRIT) |
| State | Enabled |

The ESPRIT tenant enforces **MFA on every token refresh**. When a command reports
`AADSTS50078: Presented multi-factor authentication has expired`, re-authenticate:

```bash
az login --tenant 604f1a96-cbe8-43f8-abbf-f8eaf5d85730
```

This opens a browser and completes MFA there; no password is ever typed into a
script or a chat. Then confirm the session:

```bash
az account show --query "{name:name, id:id, state:state}" -o table
```

Use **France Central** (lowest latency from Tunisia) or **West Europe**.

## Platform fit

AIA is a **modular monolith plus a privileged sandbox worker**, not a set of
stateless serverless functions. That constrains where each piece can run.

| Component | App Service | Container Apps | Azure VM | Why |
|---|---|---|---|---|
| `frontend` (Angular SPA) | ✅ | ✅ | ✅ | Static assets |
| `backend` (`aia-api`) | ✅ | ✅ | ✅ | Long-running JVM, 4 stateful dependencies |
| `runner` (code sandbox) | ❌ | ❌ | ✅ | **Requires a real Docker daemon** |
| `mysql`, `redis`, `rabbitmq`, `minio` | ❌ | ❌ | ✅ | Only the VM runs containers natively |

### The runner cannot go on App Service or Container Apps

`runner` executes untrusted candidate code by spawning **ephemeral Docker
containers** through the Docker Engine API (`/var/run/docker.sock` is mounted in
`docker-compose.yml`). A web service on App Service or Container Apps gets no
Docker daemon, so this component needs a host that has one.

There is **no `EXECUTION_ENABLED` flag** — the runner is a separate service gated
behind the `runner` compose profile. To deploy without code execution, simply
**do not start that container**: `docker compose up -d` (without
`--profile runner`). Everything else — assessments, scoring, workspace,
analytics, reports, AI assistance — works, and execution requests stay queued
until the runner appears.

## Recommended architecture: one VM, docker-compose as-is

**Zero code change.** The same `docker-compose.yml` that runs locally runs on the
VM, so MinIO keeps being an S3 endpoint, RabbitMQ stays a real broker, and the
runner gets its Docker socket.

Two files are layered on top rather than editing the base compose definition —
see `docker-compose.prod.yml` and `infrastructure/caddy/Caddyfile`.

```
                 ┌──────────────────────── Azure VM (Ubuntu 24.04, B2as_v2) ──────┐
 Internet ──TLS──│  Caddy (443) ─┬─ /api/*     → backend :8080                    │
                 │               ├─ /ws/*      → backend :8080 (websocket)        │
                 │               └─ /actuator  → backend :8080                   │
                 │                                                               │
                 │  backend ─┬─ mysql:3306    (container, volume)                │
                 │           ├─ redis:6379    (container)                        │
                 │           ├─ rabbitmq:5672 (container)                        │
                 │           └─ minio:9000    (S3 API, volume)                   │
                 │                                                               │
                 │  runner ──► /var/run/docker.sock (ephemeral sandboxes)        │
                 └───────────────────────────────────────────────────────────────┘
                        ▲
                        │  HTTPS + credentialed CORS
                        │
        Vercel ─── Angular SPA (aia-platform-frontend.vercel.app)
```

Only the **backend** stack runs on the VM; the SPA is built and served by Vercel.

### Cross-origin cookies are the subtle part

The SPA (`*.vercel.app`) and the API (`*.nip.io`) are **different sites**. That
has one consequence that is easy to miss:

- `SameSite=Strict` cookies are **never** attached to a cross-site request, so a
  hard-coded `Strict` refresh cookie would make every session silently fail to
  refresh — the user would appear logged out on reload.
- `SameSite=None` is therefore required, and browsers only honour `None` on a
  cookie that is also `Secure` (hence HTTPS, hence TLS on the VM).
- CORS must name the exact origin — `allowedOrigins` cannot be a wildcard when
  `allowCredentials` is true. `CORS_ALLOWED_ORIGINS` is set to the Vercel origin
  with no trailing slash.

`aia.security.refresh.cookie-same-site` is configurable for exactly this reason:
`Strict` is the local default, `None` is the production default, and a
single-origin deployment can override it back to `Strict`.

### Sizing

| SKU | vCPU / RAM | Verdict |
|---|---|---|
| `Standard_B1s` | 1 / 1 GB | ❌ MySQL + Redis + RabbitMQ + JVM will OOM |
| **`Standard_B2s`** | **2 / 4 GB** | ✅ minimum workable |
| `Standard_B2ms` | 2 / 8 GB | ✅ comfortable — recommended |

Set a **billing budget alert** in the portal; a B2ms runs roughly 35–45 EUR/month,
which the Students credit covers.

### Provision

```bash
RESOURCE_GROUP=aia-rg
LOCATION=francecentral
VM_NAME=aia-vm

az group create -n $RESOURCE_GROUP -l $LOCATION

az vm create \
  --resource-group $RESOURCE_GROUP \
  --name $VM_NAME \
  --image Ubuntu2404 \
  --size Standard_B2ms \
  --admin-username azureuser \
  --generate-ssh-keys \
  --public-ip-sku Standard

az vm open-port -g $RESOURCE_GROUP -n $VM_NAME --port 80,443 --priority 1000
```

Then, over SSH:

```bash
sudo apt-get update
sudo apt-get install -y docker.io docker-compose-v2 git
sudo usermod -aG docker $USER && newgrp docker

git clone https://github.com/waelghribi/aia-platform.git && cd aia-platform
cp .env.example .env      # then edit every secret
docker compose up -d                    # infrastructure + backend + frontend
docker compose --profile runner up -d   # opt in to code execution
```

Put Caddy in front for TLS (Let's Encrypt is automatic given a real DNS name):

```caddyfile
aia.example.com {
    handle /api/* { reverse_proxy localhost:8080 }
    handle /ws/*  { reverse_proxy localhost:8080 }
    handle        { reverse_proxy localhost:4200 }
}
```

### Create the storage buckets

The application **never creates its buckets**. `minio-init` in
`docker-compose.yml` creates the four that `application.yml` hard-codes:

```
aia-uploads   aia-code   aia-replays   aia-reports
```

If you point `S3_ENDPOINT` at an external S3 provider instead, create those four
bucket names yourself before first boot, or uploads fail with `NoSuchBucket`.

## Alternative: App Service + managed services

Only worth it if you drop the runner. Two of the four dependencies need care:

| Dependency | Azure service | App-side change |
|---|---|---|
| MySQL 8 | Database for MySQL **Flexible Server** | None — put `sslMode=REQUIRED` in the JDBC URL |
| Redis | Cache for Redis / Azure Managed Redis | **None now** — `REDIS_PASSWORD` + `REDIS_SSL_ENABLED` were added for this |
| RabbitMQ | *no managed offering* | Run the container on a VM, or port to Service Bus (Spring AMQP → Spring Cloud Stream) |
| S3 | *Blob Storage is not S3-compatible* | Run MinIO, or write a Blob storage adapter |

> **Verify in the portal first.** Microsoft is superseding Azure Cache for Redis
> with **Azure Managed Redis**, and new Cache for Redis instances may no longer
> be creatable on some subscriptions. Confirm before designing around it — the
> single-VM option above avoids the question entirely.

Because RabbitMQ and S3 both end up needing a host anyway, the managed route
usually costs more effort than the VM route for this workload.

### Migrations

Flyway owns the schema and runs **all 19 migrations on first boot**. They are
**MySQL-specific** (MySQL 8 `FULLTEXT` indexes among them). A Postgres target
would require porting every migration and swapping `flyway-mysql` for
`flyway-database-postgresql`. Use MySQL.

## Environment variables

`application-prod.yml` provides **no defaults** for required values, so the
backend fails fast rather than booting half-configured. Set these on App Service
(**Configuration → Application settings**) or in `.env` on the VM.

### Required

| Variable | Notes |
|---|---|
| `SPRING_PROFILES_ACTIVE` | `prod` |
| `DATABASE_URL` | `jdbc:mysql://<server>.mysql.database.azure.com:3306/aia?sslMode=REQUIRED` |
| `DATABASE_USERNAME` / `DATABASE_PASSWORD` | Azure MySQL admin login |
| `REDIS_HOST` / `REDIS_PORT` | `6380` for Azure Cache for Redis (TLS) |
| `REDIS_PASSWORD` / `REDIS_SSL_ENABLED` | Access key + `true` for Azure; blank/`false` for a local container |
| `RABBITMQ_HOST` / `RABBITMQ_PORT` | `5672` plaintext, or `5671` with TLS |
| `RABBITMQ_USERNAME` / `RABBITMQ_PASSWORD` | |
| `RABBITMQ_VHOST` | `/` for your own broker; per-instance on a managed broker |
| `RABBITMQ_SSL_ENABLED` | `true` only for a TLS broker on 5671 |
| `S3_ENDPOINT` / `S3_ACCESS_KEY` / `S3_SECRET_KEY` / `S3_REGION` | MinIO or any S3 provider |
| `CORS_ALLOWED_ORIGINS` | Exact frontend origin(s), scheme included. Not needed on the single-VM/Caddy layout |
| `AIA_PUBLIC_BASE_URL` | Public frontend URL — invitation links are built from it |
| `JWT_SECRET` | ≥ 32 chars, random |
| `JWT_ISSUER` / `JWT_AUDIENCE` | e.g. `https://aia.example.com` / `aia-api` |

### Optional (default off)

| Variable | Effect |
|---|---|
| `MAIL_ENABLED` | With `MAIL_FROM`, `SMTP_HOST`, `SMTP_PORT`, `SMTP_USERNAME`, `SMTP_PASSWORD`, `SMTP_AUTH`, `SMTP_STARTTLS` |
| `SSO_ENABLED` | With `SSO_FRONTEND_REDIRECT_URI`, `SSO_GOOGLE_CLIENT_ID/SECRET`, `SSO_MICROSOFT_CLIENT_ID/SECRET/TENANT` |
| `GROQ_ENABLED` | With `GROQ_API_KEY`, `GROQ_MODEL`, `GROQ_BASE_URL` |
| `INVITATION_REMINDERS_ENABLED` | Background reminder job |
| `EXECUTION_*` | Runner policy knobs: `DEFAULT_TIME_LIMIT`, `MAX_TIME_LIMIT`, `DEFAULT_MEMORY_LIMIT`, `MAX_MEMORY_LIMIT`, `COOLDOWN_SEC`, `MAX_RUNS_PER_QUESTION`, `STUCK_RUN_TTL_SEC`, `SUPPORTED_LANGUAGES` |

### Frontend

`environment.ts` ships the placeholder tokens `__AIA_API_BASE_URL__` and
`__AIA_WS_URL__`. `scripts/inject-env.js` rewrites them at build time from two
environment variables and **fails the build if a token survives**:

```bash
cd frontend
AIA_API_BASE_URL=https://aia.example.com/api/v1 \
AIA_WS_URL=wss://aia.example.com/ws \
npm run build:deploy
```

On the single-VM/Caddy layout, omit both: the script falls back to `/api/v1` and
`/ws`, which is correct for a same-origin deployment.

> The TURN relay stays in `webrtc.iceServers` in `environment.ts`, because it
> carries credentials that must not be injected as plain strings into a public
> bundle.

## Secrets

`.env` is git-ignored; `.env.example` documents every variable. No credential has
a default in `application.yml` or `application-prod.yml`.

> **Security notice.** A real SMTP key was previously committed. It is gone from
> the working tree but **persists in git history** and must be treated as
> compromised: regenerate it at the provider and store only the new value in the
> platform's secret store. On App Service prefer Key Vault references over plain
> application settings.

## Post-deploy checklist

- [ ] `GET /actuator/health` returns `UP` with `db`, `redis`, `rabbit` all up
- [ ] Login works (proves CORS and the refresh-cookie path)
- [ ] An invitation email link points at `AIA_PUBLIC_BASE_URL`
- [ ] Analytics renders (proves the DB has data, not just a schema)
- [ ] All four buckets exist (`mc ls aia/`)
- [ ] `MAIL_ENABLED`, `SSO_ENABLED`, `GROQ_ENABLED` reflect intent
- [ ] **HTTPS is mandatory** — production sets `cookie-secure: true`, so a plain
      HTTP origin silently loses the refresh cookie
- [ ] Live interview connects (`wss://` reachable through the proxy)

## Known limitations

| Area | Limitation |
|---|---|
| Code execution | Needs a Docker-capable host; unavailable on App Service / Container Apps |
| WebRTC | STUN only; needs a TURN relay behind restrictive NATs |
| Search | Application-layer matching; a dedicated engine is the scaling path |
| Reports | PDF generated synchronously on request |
| Storage | Blob Storage is not S3-compatible; MinIO or an adapter is required |
| Messaging | No managed RabbitMQ; a VM/container or a Service Bus port |
| Scale | Single VM is a single point of failure — fine for a demo, not for production traffic |
