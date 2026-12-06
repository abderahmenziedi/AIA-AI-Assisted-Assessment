-- ============================================================================
-- AIA — V2: Identity, Organization, RBAC and Audit
-- ----------------------------------------------------------------------------
-- Conventions (docs/architecture/01-product-system-architecture.md §10/§11):
--   * Internal PK  : BIGINT AUTO_INCREMENT (never exposed through the API)
--   * Public ID    : VARCHAR(26) ULID (exposed through the API)
--   * Timestamps   : DATETIME(3), UTC, managed by the application
--   * Multi-tenancy: tenant-owned tables carry org_id (organization_members,
--     audit_logs). users/organizations are identity roots.
--   * No table-level ENGINE/CHARSET options so the same migration runs on
--     MySQL 8.4 (uses database defaults: InnoDB / utf8mb4_0900_ai_ci, which is
--     case-insensitive for email uniqueness) and on H2 (test profile).
-- ============================================================================

-- ----------------------------------------------------------------------------
-- users — platform-wide account (identity root, NOT tenant-owned)
-- ----------------------------------------------------------------------------
CREATE TABLE users (
    id                BIGINT       NOT NULL AUTO_INCREMENT,
    public_id         VARCHAR(26)     NOT NULL,
    email             VARCHAR(320) NOT NULL,
    password_hash     VARCHAR(255) NOT NULL,
    full_name         VARCHAR(255) NOT NULL,
    status            VARCHAR(20)  NOT NULL DEFAULT 'ACTIVE',
    is_platform_admin BOOLEAN      NOT NULL DEFAULT FALSE,
    token_version     INT          NOT NULL DEFAULT 0,
    last_login_at     DATETIME(3)  NULL,
    created_at        DATETIME(3)  NOT NULL,
    updated_at        DATETIME(3)  NULL,
    deleted_at        DATETIME(3)  NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_users_public_id UNIQUE (public_id),
    CONSTRAINT uk_users_email UNIQUE (email)
);

-- ----------------------------------------------------------------------------
-- organizations — tenant root
-- ----------------------------------------------------------------------------
CREATE TABLE organizations (
    id         BIGINT       NOT NULL AUTO_INCREMENT,
    public_id  VARCHAR(26)     NOT NULL,
    name       VARCHAR(255) NOT NULL,
    slug       VARCHAR(100) NOT NULL,
    status     VARCHAR(20)  NOT NULL DEFAULT 'ACTIVE',
    created_at DATETIME(3)  NOT NULL,
    updated_at DATETIME(3)  NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_organizations_public_id UNIQUE (public_id),
    CONSTRAINT uk_organizations_slug UNIQUE (slug)
);

-- ----------------------------------------------------------------------------
-- roles — RBAC roles. System roles have org_id NULL and is_system = 1.
-- Custom per-organization roles (future) will carry org_id.
-- ----------------------------------------------------------------------------
CREATE TABLE roles (
    id         BIGINT      NOT NULL AUTO_INCREMENT,
    org_id     BIGINT      NULL,
    name       VARCHAR(50) NOT NULL,
    is_system  BOOLEAN     NOT NULL DEFAULT FALSE,
    created_at DATETIME(3) NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT fk_roles_org FOREIGN KEY (org_id) REFERENCES organizations (id)
);

CREATE INDEX idx_roles_org_name ON roles (org_id, name);

-- ----------------------------------------------------------------------------
-- role_permissions — Role -> Permission mapping (permission catalog is a
-- code-defined enum; the database stores its stable string names).
-- ----------------------------------------------------------------------------
CREATE TABLE role_permissions (
    role_id    BIGINT      NOT NULL,
    permission VARCHAR(64) NOT NULL,
    PRIMARY KEY (role_id, permission),
    CONSTRAINT fk_role_permissions_role FOREIGN KEY (role_id) REFERENCES roles (id)
);

-- ----------------------------------------------------------------------------
-- organization_members — tenant-owned membership (User <-> Organization + Role)
-- ----------------------------------------------------------------------------
CREATE TABLE organization_members (
    id         BIGINT      NOT NULL AUTO_INCREMENT,
    org_id     BIGINT      NOT NULL,
    user_id    BIGINT      NOT NULL,
    role_id    BIGINT      NOT NULL,
    status     VARCHAR(20) NOT NULL DEFAULT 'ACTIVE',
    created_at DATETIME(3) NOT NULL,
    updated_at DATETIME(3) NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_org_members_org_user UNIQUE (org_id, user_id),
    CONSTRAINT fk_org_members_org FOREIGN KEY (org_id) REFERENCES organizations (id),
    CONSTRAINT fk_org_members_user FOREIGN KEY (user_id) REFERENCES users (id),
    CONSTRAINT fk_org_members_role FOREIGN KEY (role_id) REFERENCES roles (id)
);

CREATE INDEX idx_org_members_user ON organization_members (user_id);

-- ----------------------------------------------------------------------------
-- refresh_tokens — rotating refresh-token sessions.
-- Only the SHA-256 hash of the opaque token is stored (never the raw value).
-- family_id groups all rotations of one login session; reuse of a ROTATED or
-- REVOKED token revokes the whole family (theft detection).
-- ----------------------------------------------------------------------------
CREATE TABLE refresh_tokens (
    id         BIGINT      NOT NULL AUTO_INCREMENT,
    user_id    BIGINT      NOT NULL,
    family_id  VARCHAR(26)    NOT NULL,
    token_hash VARCHAR(64)    NOT NULL,
    status     VARCHAR(20) NOT NULL DEFAULT 'ACTIVE',
    expires_at DATETIME(3) NOT NULL,
    rotated_at DATETIME(3) NULL,
    revoked_at DATETIME(3) NULL,
    created_at DATETIME(3) NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_refresh_tokens_hash UNIQUE (token_hash),
    CONSTRAINT fk_refresh_tokens_user FOREIGN KEY (user_id) REFERENCES users (id)
);

CREATE INDEX idx_refresh_tokens_family ON refresh_tokens (family_id);
CREATE INDEX idx_refresh_tokens_user ON refresh_tokens (user_id);

-- ----------------------------------------------------------------------------
-- audit_logs — append-only security/audit trail.
-- org_id is NULL for platform-level events (e.g. failed login before any
-- organization context exists). metadata_json holds contextual details and
-- must never contain secrets (enforced at the application layer).
-- ----------------------------------------------------------------------------
CREATE TABLE audit_logs (
    id             BIGINT      NOT NULL AUTO_INCREMENT,
    org_id         BIGINT      NULL,
    actor_user_id  BIGINT      NULL,
    actor_type     VARCHAR(20) NOT NULL,
    action         VARCHAR(64) NOT NULL,
    entity_type    VARCHAR(64) NULL,
    entity_id      VARCHAR(64) NULL,
    metadata_json  TEXT        NULL,
    correlation_id VARCHAR(64) NULL,
    ip_hash        VARCHAR(64)    NULL,
    created_at     DATETIME(3) NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT fk_audit_logs_org FOREIGN KEY (org_id) REFERENCES organizations (id),
    CONSTRAINT fk_audit_logs_actor FOREIGN KEY (actor_user_id) REFERENCES users (id)
);

CREATE INDEX idx_audit_logs_org_created ON audit_logs (org_id, created_at);
CREATE INDEX idx_audit_logs_action ON audit_logs (action);

-- ============================================================================
-- Seed: system roles + permission grants
-- (Permission names mirror com.acadelys.aia.common.security.Permission)
-- ============================================================================
INSERT INTO roles (org_id, name, is_system, created_at) VALUES
    (NULL, 'OWNER',       1, CURRENT_TIMESTAMP(3)),
    (NULL, 'ADMIN',       1, CURRENT_TIMESTAMP(3)),
    (NULL, 'RECRUITER',   1, CURRENT_TIMESTAMP(3)),
    (NULL, 'INTERVIEWER', 1, CURRENT_TIMESTAMP(3));

-- OWNER and ADMIN: full organization capability set.
INSERT INTO role_permissions (role_id, permission)
SELECT r.id, p.permission
FROM roles r
JOIN (
    SELECT 'ORGANIZATION_READ' AS permission UNION ALL
    SELECT 'ORGANIZATION_MANAGE' UNION ALL
    SELECT 'MEMBER_READ' UNION ALL
    SELECT 'MEMBER_MANAGE' UNION ALL
    SELECT 'JOB_READ' UNION ALL
    SELECT 'JOB_CREATE' UNION ALL
    SELECT 'JOB_UPDATE' UNION ALL
    SELECT 'JOB_DELETE' UNION ALL
    SELECT 'PIPELINE_READ' UNION ALL
    SELECT 'PIPELINE_MANAGE' UNION ALL
    SELECT 'QUESTION_READ' UNION ALL
    SELECT 'QUESTION_MANAGE' UNION ALL
    SELECT 'CANDIDATE_READ' UNION ALL
    SELECT 'CANDIDATE_MANAGE' UNION ALL
    SELECT 'SESSION_READ' UNION ALL
    SELECT 'SESSION_MANAGE' UNION ALL
    SELECT 'INTERVIEW_RUN' UNION ALL
    SELECT 'INTERVIEW_EVALUATE' UNION ALL
    SELECT 'REPORT_READ' UNION ALL
    SELECT 'REPORT_EXPORT' UNION ALL
    SELECT 'INTEGRITY_REVIEW' UNION ALL
    SELECT 'AUDIT_READ'
) p
WHERE r.is_system = 1 AND r.name IN ('OWNER', 'ADMIN');

-- RECRUITER: hiring-content and candidate management, no org/member management.
INSERT INTO role_permissions (role_id, permission)
SELECT r.id, p.permission
FROM roles r
JOIN (
    SELECT 'ORGANIZATION_READ' AS permission UNION ALL
    SELECT 'MEMBER_READ' UNION ALL
    SELECT 'JOB_READ' UNION ALL
    SELECT 'JOB_CREATE' UNION ALL
    SELECT 'JOB_UPDATE' UNION ALL
    SELECT 'JOB_DELETE' UNION ALL
    SELECT 'PIPELINE_READ' UNION ALL
    SELECT 'PIPELINE_MANAGE' UNION ALL
    SELECT 'QUESTION_READ' UNION ALL
    SELECT 'CANDIDATE_READ' UNION ALL
    SELECT 'CANDIDATE_MANAGE' UNION ALL
    SELECT 'SESSION_READ' UNION ALL
    SELECT 'REPORT_READ' UNION ALL
    SELECT 'REPORT_EXPORT'
) p
WHERE r.is_system = 1 AND r.name = 'RECRUITER';

-- INTERVIEWER: interview execution/evaluation and question authoring.
-- Deliberately has NO MEMBER_READ (least privilege).
INSERT INTO role_permissions (role_id, permission)
SELECT r.id, p.permission
FROM roles r
JOIN (
    SELECT 'ORGANIZATION_READ' AS permission UNION ALL
    SELECT 'JOB_READ' UNION ALL
    SELECT 'PIPELINE_READ' UNION ALL
    SELECT 'QUESTION_READ' UNION ALL
    SELECT 'QUESTION_MANAGE' UNION ALL
    SELECT 'CANDIDATE_READ' UNION ALL
    SELECT 'SESSION_READ' UNION ALL
    SELECT 'INTERVIEW_RUN' UNION ALL
    SELECT 'INTERVIEW_EVALUATE' UNION ALL
    SELECT 'REPORT_READ'
) p
WHERE r.is_system = 1 AND r.name = 'INTERVIEWER';
