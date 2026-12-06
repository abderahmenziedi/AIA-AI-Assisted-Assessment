-- ============================================================================
-- AIA — V9: Application / candidate workspace (architecture doc §13)
-- ----------------------------------------------------------------------------
-- Conventions (same as V2–V8, runs on MySQL 8.4 and H2):
--   * Internal PK  : BIGINT AUTO_INCREMENT (never exposed through the API)
--   * Public ID    : VARCHAR(26) ULID where a row is API-addressable
--   * Timestamps   : DATETIME(3), UTC, managed by the application
--   * Multi-tenancy: org_id denormalized so tenant checks never require joins
--
-- P10 is an INTEGRATION phase: applications, sessions, scores, evidence and
-- audit already exist and are NOT duplicated here. The two new tables cover
-- the only genuinely new records of the recruiter decision workspace:
-- internal notes and the append-only hiring decision history that the P6
-- application lifecycle deliberately left out of the applications row.
-- ============================================================================

-- Internal recruiter notes on one application. Recruiter-only material:
-- never serialized into any candidate-facing response. Editable/deletable
-- by their author only — a note is a signed statement, not shared state.
CREATE TABLE application_notes (
    id             BIGINT        NOT NULL AUTO_INCREMENT,
    public_id      VARCHAR(26)   NOT NULL,
    org_id         BIGINT        NOT NULL,
    application_id BIGINT        NOT NULL,
    author_user_id BIGINT        NOT NULL,
    body           VARCHAR(4000) NOT NULL,
    created_at     DATETIME(3)   NOT NULL,
    updated_at     DATETIME(3)   NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_application_notes_public_id UNIQUE (public_id),
    CONSTRAINT fk_application_notes_org FOREIGN KEY (org_id) REFERENCES organizations (id),
    CONSTRAINT fk_application_notes_application
        FOREIGN KEY (application_id) REFERENCES applications (id),
    CONSTRAINT fk_application_notes_author FOREIGN KEY (author_user_id) REFERENCES users (id)
);

CREATE INDEX idx_application_notes_application ON application_notes (application_id, id);

-- Append-only hiring decisions. The current decision of an application is
-- derived as the LATEST row — historical rows are never mutated or deleted
-- (the P6 lifecycle doc reserved hiring outcomes for exactly this table).
CREATE TABLE application_decisions (
    id             BIGINT        NOT NULL AUTO_INCREMENT,
    public_id      VARCHAR(26)   NOT NULL,
    org_id         BIGINT        NOT NULL,
    application_id BIGINT        NOT NULL,
    decision       VARCHAR(10)   NOT NULL,
    reason         VARCHAR(1000) NULL,
    actor_user_id  BIGINT        NOT NULL,
    created_at     DATETIME(3)   NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_application_decisions_public_id UNIQUE (public_id),
    CONSTRAINT fk_application_decisions_org FOREIGN KEY (org_id) REFERENCES organizations (id),
    CONSTRAINT fk_application_decisions_application
        FOREIGN KEY (application_id) REFERENCES applications (id),
    CONSTRAINT fk_application_decisions_actor
        FOREIGN KEY (actor_user_id) REFERENCES users (id)
);

CREATE INDEX idx_application_decisions_application
    ON application_decisions (application_id, id);

-- ============================================================================
-- Seed: workspace permission grants
-- (Permission names mirror com.acadelys.aia.common.security.Permission)
-- ============================================================================

-- Notes: every collaborating role reads and writes internal notes
-- (interviewers contribute observations too). Editing stays author-only —
-- enforced in the service, not by a permission.
INSERT INTO role_permissions (role_id, permission)
SELECT r.id, p.permission
FROM roles r
JOIN (
    SELECT 'APPLICATION_NOTE_READ' AS permission UNION ALL
    SELECT 'APPLICATION_NOTE_WRITE'
) p
WHERE r.is_system = 1 AND r.name IN ('OWNER', 'ADMIN', 'RECRUITER', 'INTERVIEWER');

-- Hiring decisions: reserved for the roles that own the hiring process.
-- INTERVIEWER deliberately cannot decide (least privilege).
INSERT INTO role_permissions (role_id, permission)
SELECT r.id, 'DECISION_MAKE'
FROM roles r
WHERE r.is_system = 1 AND r.name IN ('OWNER', 'ADMIN', 'RECRUITER');
