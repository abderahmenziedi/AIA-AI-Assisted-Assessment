-- ============================================================================
-- AIA — V6: Assessment session engine (architecture doc §13)
-- ----------------------------------------------------------------------------
-- Conventions (same as V2–V5, runs on MySQL 8.4 and H2):
--   * Internal PK  : BIGINT AUTO_INCREMENT (never exposed through the API)
--   * Public ID    : VARCHAR(26) ULID (exposed through recruiter APIs only)
--   * Timestamps   : DATETIME(3), UTC, managed by the application
--   * Multi-tenancy: org_id denormalized (§11.4) so tenant checks and
--     recruiter queries never require joins.
--   * Credential   : the candidate runtime is keyed by the CONSUMED
--     invitation token (P6). Sessions therefore store NO token of their
--     own — resolution is hash(token) → invitation → application → session.
--
-- Snapshot strategy (§13 reproducibility): a session pins the immutable
-- pipeline_versions row it was created from, and each session_step copies
-- the runtime-relevant step fields (order, type, title, duration, config)
-- PLUS the resolved question references (question_refs_json: exact
-- question_version ids, POOL draws frozen at creation). Recruiters editing
-- the pipeline only ever produce NEW pipeline versions, and question
-- versions are immutable once published, so a running session can never
-- observe recruiter edits.
-- ============================================================================

-- ----------------------------------------------------------------------------
-- sessions — one assessment run per application (MVP: exactly one attempt,
-- enforced by UNIQUE(application_id); re-attempts are a future product
-- decision, not a silent behavior). Lifecycle: READY → IN_PROGRESS →
-- COMPLETED, with terminal EXPIRED when the server-side deadline passes.
-- expires_at is set at start (sum of step durations + a fixed transition
-- allowance; 48h fallback when no step is timed) — the backend is the only
-- timer authority.
-- ----------------------------------------------------------------------------
CREATE TABLE sessions (
    id                  BIGINT      NOT NULL AUTO_INCREMENT,
    public_id           VARCHAR(26) NOT NULL,
    org_id              BIGINT      NOT NULL,
    application_id      BIGINT      NOT NULL,
    invitation_id       BIGINT      NOT NULL,
    pipeline_version_id BIGINT      NOT NULL,
    status              VARCHAR(20) NOT NULL DEFAULT 'READY',
    started_at          DATETIME(3) NULL,
    expires_at          DATETIME(3) NULL,
    completed_at        DATETIME(3) NULL,
    last_activity_at    DATETIME(3) NULL,
    optimistic_lock     BIGINT      NOT NULL DEFAULT 0,
    created_at          DATETIME(3) NOT NULL,
    updated_at          DATETIME(3) NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_sessions_public_id UNIQUE (public_id),
    CONSTRAINT uk_sessions_application UNIQUE (application_id),
    CONSTRAINT fk_sessions_org FOREIGN KEY (org_id) REFERENCES organizations (id),
    CONSTRAINT fk_sessions_application FOREIGN KEY (application_id) REFERENCES applications (id),
    CONSTRAINT fk_sessions_invitation FOREIGN KEY (invitation_id) REFERENCES invitations (id),
    CONSTRAINT fk_sessions_pipeline_version
        FOREIGN KEY (pipeline_version_id) REFERENCES pipeline_versions (id)
);

-- Recruiter dashboards filter by org+status; lazy expiry checks by deadline.
CREATE INDEX idx_sessions_org_status ON sessions (org_id, status);
CREATE INDEX idx_sessions_expiry ON sessions (status, expires_at);

-- ----------------------------------------------------------------------------
-- session_steps — the immutable runtime snapshot of one pipeline step for
-- one session. pipeline_step_id keeps the provenance link; the copied
-- columns (step_order, type, title, duration_sec, config_json) plus
-- question_refs_json make the runtime independent of any later pipeline
-- mutation. question_refs_json holds the frozen, ordered resolution of the
-- step's question selection: [{"questionId","questionVersionId","orderIdx"}]
-- (internal ids — this column is never exposed to any API).
-- Lifecycle: LOCKED → AVAILABLE → IN_PROGRESS → COMPLETED, with terminal
-- EXPIRED when the step deadline passes. Strict sequential progression:
-- exactly one step is AVAILABLE/IN_PROGRESS at a time.
-- ----------------------------------------------------------------------------
CREATE TABLE session_steps (
    id                 BIGINT       NOT NULL AUTO_INCREMENT,
    session_id         BIGINT       NOT NULL,
    pipeline_step_id   BIGINT       NOT NULL,
    step_order         INT          NOT NULL,
    type               VARCHAR(30)  NOT NULL,
    title              VARCHAR(120) NOT NULL,
    duration_sec       INT          NULL,
    status             VARCHAR(20)  NOT NULL DEFAULT 'LOCKED',
    started_at         DATETIME(3)  NULL,
    expires_at         DATETIME(3)  NULL,
    completed_at       DATETIME(3)  NULL,
    config_json        TEXT         NULL,
    question_refs_json TEXT         NULL,
    created_at         DATETIME(3)  NOT NULL,
    updated_at         DATETIME(3)  NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_session_steps_order UNIQUE (session_id, step_order),
    CONSTRAINT fk_session_steps_session FOREIGN KEY (session_id) REFERENCES sessions (id),
    CONSTRAINT fk_session_steps_pipeline_step
        FOREIGN KEY (pipeline_step_id) REFERENCES pipeline_version_steps (id)
);

-- ----------------------------------------------------------------------------
-- answers — the single current answer per (step, question): autosave is an
-- idempotent UPSERT on that key, version_no counts saves (returned to the
-- client as the server version), submitted_at freezes the row when the step
-- is submitted or expires. question_version_id pins the EXACT immutable
-- content the candidate answered — future question edits can never rewrite
-- historical evidence. answer_type mirrors the question type; payload_json
-- is the typed answer document (QCM selections, text, code) — never audit-
-- logged, served back only to the owning candidate and future scoring.
-- ----------------------------------------------------------------------------
CREATE TABLE answers (
    id                  BIGINT      NOT NULL AUTO_INCREMENT,
    session_step_id     BIGINT      NOT NULL,
    question_id         BIGINT      NOT NULL,
    question_version_id BIGINT      NOT NULL,
    question_version_no INT         NOT NULL,
    answer_type         VARCHAR(20) NOT NULL,
    payload_json        MEDIUMTEXT  NULL,
    version_no          INT         NOT NULL DEFAULT 1,
    created_at          DATETIME(3) NOT NULL,
    updated_at          DATETIME(3) NULL,
    submitted_at        DATETIME(3) NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_answers_step_question UNIQUE (session_step_id, question_id),
    CONSTRAINT fk_answers_session_step FOREIGN KEY (session_step_id) REFERENCES session_steps (id),
    CONSTRAINT fk_answers_question FOREIGN KEY (question_id) REFERENCES questions (id),
    CONSTRAINT fk_answers_question_version
        FOREIGN KEY (question_version_id) REFERENCES question_versions (id)
);
