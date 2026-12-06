-- ============================================================================
-- AIA — V5: Candidates, applications and invitations (architecture doc §11.2)
-- ----------------------------------------------------------------------------
-- Conventions (same as V2–V4, runs on MySQL 8.4 and H2):
--   * Internal PK  : BIGINT AUTO_INCREMENT (never exposed through the API)
--   * Public ID    : VARCHAR(26) ULID (exposed through the API)
--   * Timestamps   : DATETIME(3), UTC, managed by the application
--   * Multi-tenancy: org-owned tables carry org_id denormalized (§11.4);
--     candidates are deliberately GLOBAL identity rows (§11.5) — an
--     organization only ever sees candidates through its own applications.
--   * Token safety : invitations store SHA-256(token) only; the raw token
--     exists solely in the invitation URL handed to the recruiter/candidate.
-- ============================================================================

-- ----------------------------------------------------------------------------
-- candidates — global candidate identity (§11.5). One row per person,
-- keyed by the normalized (lowercased, trimmed) email. No org_id on
-- purpose: org visibility flows exclusively through applications, so a
-- tenant can never list candidates it has no application with.
-- user_id is reserved for the future candidate-account linkage and
-- deleted_at for the future GDPR erasure flow — neither is used in P6.
-- ----------------------------------------------------------------------------
CREATE TABLE candidates (
    id         BIGINT       NOT NULL AUTO_INCREMENT,
    public_id  VARCHAR(26)  NOT NULL,
    email      VARCHAR(320) NOT NULL,
    full_name  VARCHAR(160) NOT NULL,
    phone      VARCHAR(40)  NULL,
    user_id    BIGINT       NULL,
    created_at DATETIME(3)  NOT NULL,
    updated_at DATETIME(3)  NULL,
    deleted_at DATETIME(3)  NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_candidates_public_id UNIQUE (public_id),
    CONSTRAINT uk_candidates_email UNIQUE (email),
    CONSTRAINT fk_candidates_user FOREIGN KEY (user_id) REFERENCES users (id)
);

-- ----------------------------------------------------------------------------
-- applications — one candidate applying to one job (org-scoped bridge).
-- UNIQUE(job_id, candidate_id): re-application to the same job is not
-- supported in this phase — the recruiter reuses the existing application
-- (re-invite / reopen) instead of creating duplicates. Historical
-- re-application would need an explicit is_active discriminator and is
-- deliberately deferred (documented in docs/development/06-…md).
-- Status lifecycle (P6): APPLIED → INVITED → ACCEPTED, WITHDRAWN from any
-- non-terminal state, WITHDRAWN → APPLIED (reopen). The session engine
-- (P7) extends it towards IN_PROGRESS/COMPLETED; hiring decisions live in
-- the future append-only decisions table, not here.
-- ----------------------------------------------------------------------------
CREATE TABLE applications (
    id           BIGINT      NOT NULL AUTO_INCREMENT,
    public_id    VARCHAR(26) NOT NULL,
    org_id       BIGINT      NOT NULL,
    job_id       BIGINT      NOT NULL,
    candidate_id BIGINT      NOT NULL,
    status       VARCHAR(20) NOT NULL DEFAULT 'APPLIED',
    source       VARCHAR(30) NOT NULL DEFAULT 'RECRUITER',
    created_at   DATETIME(3) NOT NULL,
    updated_at   DATETIME(3) NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_applications_public_id UNIQUE (public_id),
    CONSTRAINT uk_applications_job_candidate UNIQUE (job_id, candidate_id),
    CONSTRAINT fk_applications_org FOREIGN KEY (org_id) REFERENCES organizations (id),
    CONSTRAINT fk_applications_job FOREIGN KEY (job_id) REFERENCES jobs (id),
    CONSTRAINT fk_applications_candidate FOREIGN KEY (candidate_id) REFERENCES candidates (id)
);

-- Job candidate lists filter by status; candidate detail lists by candidate.
CREATE INDEX idx_applications_org_job_status ON applications (org_id, job_id, status);
CREATE INDEX idx_applications_org_candidate ON applications (org_id, candidate_id);
CREATE INDEX idx_applications_candidate ON applications (candidate_id);

-- ----------------------------------------------------------------------------
-- invitations — single-use tokenized entry into an assessment process.
-- token_hash is SHA-256 hex of a 32-byte CSPRNG token; the raw token is
-- NEVER stored. State machine (§12): PENDING → SENT → OPENED → CONSUMED,
-- terminal EXPIRED / REVOKED. Resend policy A: the previous active
-- invitation is revoked and a fresh token issued, so at most one active
-- invitation exists per application (enforced in the service layer).
-- org_id is denormalized per §11.4 so tenant checks never require joins.
-- ----------------------------------------------------------------------------
CREATE TABLE invitations (
    id             BIGINT      NOT NULL AUTO_INCREMENT,
    public_id      VARCHAR(26) NOT NULL,
    org_id         BIGINT      NOT NULL,
    application_id BIGINT      NOT NULL,
    token_hash     VARCHAR(64) NOT NULL,
    status         VARCHAR(20) NOT NULL DEFAULT 'PENDING',
    expires_at     DATETIME(3) NOT NULL,
    sent_at        DATETIME(3) NULL,
    opened_at      DATETIME(3) NULL,
    consumed_at    DATETIME(3) NULL,
    revoked_at     DATETIME(3) NULL,
    created_by     BIGINT      NOT NULL,
    created_at     DATETIME(3) NOT NULL,
    updated_at     DATETIME(3) NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_invitations_public_id UNIQUE (public_id),
    CONSTRAINT uk_invitations_token_hash UNIQUE (token_hash),
    CONSTRAINT fk_invitations_org FOREIGN KEY (org_id) REFERENCES organizations (id),
    CONSTRAINT fk_invitations_application FOREIGN KEY (application_id) REFERENCES applications (id),
    CONSTRAINT fk_invitations_created_by FOREIGN KEY (created_by) REFERENCES users (id)
);

-- Latest-invitation lookups per application; expiry sweeps; org dashboards.
CREATE INDEX idx_invitations_application ON invitations (application_id, status);
CREATE INDEX idx_invitations_expiry ON invitations (expires_at, status);
CREATE INDEX idx_invitations_org_status ON invitations (org_id, status);
