# 03 — Identity, Authentication, Multi-Tenancy & RBAC

> Phase P1 implementation record. Baselines: `docs/architecture/01-product-system-architecture.md`
> (§7 multi-tenancy, §8 identity, §9 RBAC, §10 data conventions, §18 security)
> and `docs/development/02-development-foundation.md`.

## 1. Scope

Implemented in this phase:

- User accounts with Argon2id password hashing and account states (`ACTIVE`, `SUSPENDED`, `DISABLED`)
- Registration with automatic initial-workspace bootstrap (organization + OWNER membership)
- Login with JWT access tokens and rotating refresh tokens (HttpOnly cookie)
- Refresh rotation with **reuse detection** (family revocation + audit)
- Logout (refresh-family revocation), `GET /me`
- Organizations, memberships, system roles (OWNER, ADMIN, RECRUITER, INTERVIEWER)
- Permission-based RBAC (`Role → Permissions`, code-defined catalog)
- Trusted organization context + structural tenant scoping
- Redis rate limiting on the auth endpoints
- Security audit trail (`audit_logs`)
- WebSocket CONNECT authentication
- Angular auth foundation (login/registration pages, session store, guards, interceptor)

Explicitly **not** implemented: business modules (jobs, questions, candidates, sessions…),
member-management endpoints beyond a read-only list, candidate token authentication (arrives
with the candidate module), email verification / password reset (backlog).

## 2. Database model (`V2__identity_and_organization.sql`)

| Table | Purpose | Notes |
|---|---|---|
| `users` | Platform accounts | `public_id` ULID, normalized unique email, `password_hash` (Argon2id), `status`, `token_version` |
| `organizations` | Tenant roots | ULID `public_id`, unique `slug`, status |
| `roles` | RBAC roles | System roles seeded with `org_id NULL`; schema supports future per-org custom roles |
| `role_permissions` | Role → permission strings | Mirrors the code-defined `Permission` enum |
| `organization_members` | Tenant-owned memberships | Unique `(org_id, user_id)`, role FK, status |
| `refresh_tokens` | Rotating sessions | **SHA-256 hash only**, `family_id`, status `ACTIVE/ROTATED/REVOKED` |
| `audit_logs` | Append-only security trail | Nullable `org_id`/actor, metadata JSON (TEXT), correlation id, **hashed** IP |

Conventions (architecture §10): internal `BIGINT` PKs never leave the API; ULIDs are the public
identifiers; timestamps are UTC `DATETIME(3)` managed by the application (injected `Clock`).
`BOOLEAN`/`VARCHAR` types are used (not `TINYINT`/`CHAR`) so the same migration runs on MySQL 8.4
and on H2 (test profile) under Hibernate schema validation.

## 3. Authentication flow

```
Register:  validate → normalize email → uniqueness → Argon2id hash → create user
           → bootstrap workspace org + OWNER membership → audit USER_REGISTERED
           → issue access JWT + refresh cookie (auto-login, 201)

Login:     rate limit (IP + email) → find user → Argon2id verify (constant-cost
           for unknown accounts) → status check → audit → issue tokens (200)

Request:   Authorization: Bearer <JWT> → JwtAuthenticationFilter → user loaded,
           ACTIVE + token_version checked → AuthenticatedUser principal

Refresh:   HttpOnly cookie → rotate family head → new access token + new cookie
Logout:    revoke refresh family + clear cookie (204)
```

### JWT strategy

- HS256, secret from `JWT_SECRET` (≥ 32 bytes enforced at startup; prod has no default)
- Claims: `sub` (user ULID), `jti` (unique ULID), `iss`, `aud`, `iat`, `exp`,
  `typ=access`, `ver` (token version) — **no permissions, no email, no roles**
  (permissions are resolved server-side per request, so they can never go stale)
- TTL: 15 min (configurable `JWT_ACCESS_TTL`)
- Validation: signature, expiry, issuer, audience, type; then user must still exist,
  be `ACTIVE`, and `ver` must equal the current `token_version` — bumping
  `token_version` (suspension/disable) is the server-side access-token kill switch.

### Refresh token strategy

- 48 bytes `SecureRandom`, Base64URL; the database stores only the SHA-256 hash
- Delivered exclusively as an **HttpOnly, SameSite=Strict** cookie scoped to
  `Path=/api/v1/auth` (`Secure` in production; plain HTTP allowed only in local dev)
- Every refresh **rotates**: old token → `ROTATED`, new token issued in the same `family_id`
- TTL 14 days (configurable `REFRESH_TOKEN_TTL`)

### Reuse detection

Presenting a `ROTATED` or `REVOKED` token is treated as theft:
the **whole family is revoked** (in an independent transaction, so the subsequent 401
cannot roll it back), a `TOKEN_REUSE_DETECTED` audit event is written, and the caller
gets a generic 401. Covered by tests (valid/expired/revoked/reused/rotated/forged).

### Logout semantics (documented trade-off)

Logout revokes the refresh family and clears the cookie. Already-issued access tokens
remain technically valid for their remaining lifetime (≤ 15 min); there is no per-token
denylist. Account-level revocation exists via `token_version` for suspension/disable.

## 4. RBAC

- `Permission` is a code-defined enum (`common/security/Permission`); the DB stores its names.
- System roles seeded in V2:
  - **OWNER / ADMIN** — full permission set
  - **RECRUITER** — org read, member read, jobs/pipelines manage, candidates manage, reports
  - **INTERVIEWER** — question authoring, interview run/evaluate, reads; deliberately
    **no `MEMBER_READ`** (least privilege, also exercised by tests)
- Candidates are **not** organization members (architecture §8): they will authenticate with
  scoped session tokens in the candidate-module phase.
- Enforcement: `@PreAuthorize("hasAuthority('MEMBER_READ')")` method security; the
  authorities are the caller's permissions **in the active organization only**.
  Role names are never compared in business logic.

## 5. Organization context & multi-tenancy

- Tenant addressing is **path-based**: `/api/v1/orgs/{orgPublicId}/…`.
- `OrganizationContextFilter` treats the path org id as a claim and validates it against the
  authenticated user's ACTIVE memberships. On success it populates the request-scoped
  `TenantContextHolder` (`OrgContext`: org ids, role, permission set) and attaches the
  permissions as authorities. On failure it returns **403, identical for "no such org" and
  "not a member"** (no tenant enumeration).
- Client-supplied `organizationId` in bodies/headers is never trusted; there is no
  `X-Organization-Id` mechanism.
- Central access point for future modules: `CurrentContext` (`user()`, `requireOrganization()`,
  `permissions()`). Services read the tenant boundary from there — e.g.
  `MemberQueryService.listMembersOfActiveOrganization()` queries by
  `currentContext.requireOrganization().orgId()`, never by a client value.
- This is the reusable scoping mechanism: filter-validated context + context-scoped service
  queries. Hibernate tenant filters were considered and deferred — with no business entities
  yet, the service/context pattern is simpler to audit and is proven by cross-tenant tests
  (`RbacAndTenancyTest`). Revisit when the first tenant-owned business aggregate lands.

## 6. Rate limiting (Redis)

Fixed-window counters in Redis (`rl:{scope}:{sha256(key)}` — raw IPs/emails never stored):

| Scope | Default | Window |
|---|---|---|
| `login:ip` | 10 | 15 min |
| `login:email` | 5 | 15 min |
| `register:ip` | 10 | 1 h |
| `refresh:ip` | 60 | 15 min |

Exceeding a limit returns **429 `RATE_LIMITED`** with `Retry-After`. If Redis is unreachable
the limiter **fails open** (logged): login availability is preferred, and brute force stays
expensive thanks to Argon2id verification cost. Account-based limiting uses the normalized
email so attackers cannot bypass it with case variations. Verified against a real Redis via
Testcontainers (`RateLimitRedisTest`, skipped without Docker).

## 7. Audit

`AuditService` is the single writer to `audit_logs`. Success events (`USER_REGISTERED`,
`LOGIN_SUCCESS`, `TOKEN_REFRESH`, `LOGOUT`) join the business transaction; failure events
(`LOGIN_FAILURE`, `TOKEN_REUSE_DETECTED`, `ACCOUNT_SUSPENDED`, `ACCOUNT_DISABLED`) use
`REQUIRES_NEW` so they survive the rollback triggered by the error response.
Records carry the correlation id and a SHA-256 IP hash. Metadata never contains passwords,
hashes or tokens (asserted by tests).

## 8. WebSocket authentication

STOMP `CONNECT` must carry `Authorization: Bearer <access token>` as a native header;
it is validated server-side through the same `AccessTokenAuthenticator` port as HTTP, and the
user becomes the session principal. Unauthenticated CONNECT frames are rejected.
`SUBSCRIBE`/`SEND` remain denied for everyone — no topic families exist yet; destination-level
authorization ships with the live-interview module.

## 9. API surface (documented in OpenAPI/Swagger)

| Endpoint | Auth | Success | Failures |
|---|---|---|---|
| `POST /api/v1/auth/register` | public | 201 + session | 409 generic, 422 validation, 429 |
| `POST /api/v1/auth/login` | public | 200 + session | 401 generic, 403 inactive, 429 |
| `POST /api/v1/auth/refresh` | cookie | 200 + rotated session | 401, 429 |
| `POST /api/v1/auth/logout` | Bearer | 204 + cleared cookie | 401 |
| `GET /api/v1/me` | Bearer | 200 profile + memberships | 401 |
| `GET /api/v1/orgs/{orgId}/members` | Bearer + `MEMBER_READ` | 200 member list | 401, 403 |

Session responses: `{ accessToken, tokenType, expiresInSeconds, user }` — the refresh token is
only ever in the `Set-Cookie` header.

## 10. Frontend authentication

- `core/auth/`: `TokenStore` (in-memory signal — the access token is never written to
  localStorage), `AuthService` (signals: `currentUser`, `status`, `isAuthenticated`),
  `authInterceptor`, `authGuard`, `guestGuard`, typed models.
- **Startup**: `provideAppInitializer` runs `restoreSession()` before the router:
  `POST /auth/refresh` (cookie) → access token → `GET /me` → `authenticated`, or `guest`.
  Guards therefore always see a settled status.
- **401 handling**: the interceptor attaches the Bearer token; on 401 it performs one
  single-flight refresh and retries the request once. Auth endpoints are excluded and a
  failed refresh clears the session and redirects to login — no refresh loops.
- **Interceptor order**: `correlationId → apiError → auth` (auth innermost so it sees raw
  401s before the error-normalization interceptor).
- Pages: `features/auth/login-page`, `features/auth/register-page` (reactive forms,
  show/hide password, inline validation, server-error display, loading states, AIA tokens).
- Local development: frontend (4200) and API (8080) are cross-origin; auth calls use
  `withCredentials: true`, CORS allows the exact origin with credentials, and the cookie is
  `Secure=false` only because localhost runs plain HTTP (`AUTH_COOKIE_SECURE=false`).
  Through the Nginx container everything is same-origin and the cookie path still limits
  exposure to `/api/v1/auth`.

## 11. Security decisions & posture

- **Account enumeration**: login returns one generic `INVALID_CREDENTIALS` for unknown email
  and wrong password, with a constant-cost Argon2id verification for unknown accounts;
  registration conflicts return a generic 409 that does not confirm the address; org access
  returns identical 403s for "unknown org" and "not a member". Residual signal (registration
  timing) is mitigated by per-IP rate limits — accepted for this phase.
- **CSRF**: API is stateless; the only cookie is the refresh cookie
  (`SameSite=Strict`, path-scoped) + strict CORS origin allowlist; CSRF tokens are not needed.
- **Secrets**: JWT secret and DB/Redis credentials come from the environment; prod profile has
  no defaults and refuses to start unconfigured. Passwords, hashes, tokens and secrets are
  never logged or audited (`PasswordPolicy` reports codes, not values).
- **Known gaps (tracked for later phases)**: no email verification, no password reset,
  no MFA, no admin endpoints for suspension (state changes exist in the domain), access-token
  revocation on logout limited to natural expiry (documented above).

## 12. Tests added

Backend (39, all green; Redis test requires Docker):
`RegistrationTest` (6), `LoginTest` (5), `JwtServiceTest` (7), `RefreshFlowTest` (6),
`RbacAndTenancyTest` (5), `WebSocketAuthChannelInterceptorTest` (4), `RateLimitRedisTest` (1),
plus the P0 foundation/architecture suites.

Frontend (24, all green): `auth.service.spec` (5), `auth.interceptor.spec` (4),
`guards.spec` (4), `login-page.spec` (5), `register-page.spec` (3), foundation specs.
