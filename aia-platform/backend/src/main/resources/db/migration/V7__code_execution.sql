-- ============================================================================
-- AIA — V7: Secure code execution / runner (architecture doc §14, ADR-7)
-- ----------------------------------------------------------------------------
-- Conventions (same as V2–V6, runs on MySQL 8.4 and H2):
--   * Internal PK  : BIGINT AUTO_INCREMENT (never exposed through the API)
--   * Public ID    : VARCHAR(26) ULID (the only run identifier any API — public
--     candidate or recruiter — ever sees)
--   * Timestamps   : DATETIME(3), UTC, managed by the application
--   * Multi-tenancy: org_id denormalized so tenant checks never require joins
--
-- Execution model (§14.1): a Run persists code_runs(QUEUED) and stores the
-- candidate source in object storage (aia-code bucket) under source_object_key.
-- The backend publishes an aia.execution.request message carrying ONLY public
-- ids, storage refs, language and limits — no PII, no candidate identity, no
-- internal DB ids. The isolated runner consumes it, executes the pinned test
-- bundle against the source in a single-use network-less container, and
-- publishes a normalized ExecutionResultV1 on aia.execution.result. The
-- backend result consumer maps that terminal status back onto this row.
--
-- Evidence (§13.3, consumed by the P9 scoring engine): every Run is a distinct
-- immutable record — history is never overwritten. compile_result_json /
-- test_result_json hold the sanitized, structured result (aggregate + visible
-- per-test detail only; hidden-test bodies and expected values never leave the
-- runner). Raw candidate source is NOT stored in this table (it lives in the
-- answer snapshot and in object storage) and is NEVER written to audit logs.
-- ============================================================================

CREATE TABLE code_runs (
    id                  BIGINT      NOT NULL AUTO_INCREMENT,
    public_id           VARCHAR(26) NOT NULL,
    org_id              BIGINT      NOT NULL,
    session_id          BIGINT      NOT NULL,
    session_step_id     BIGINT      NOT NULL,
    question_id         BIGINT      NOT NULL,
    question_version_id BIGINT      NOT NULL,
    answer_id           BIGINT      NULL,
    language            VARCHAR(20) NOT NULL,
    source_object_key   VARCHAR(400) NOT NULL,
    test_bundle_ref     VARCHAR(500) NULL,
    source_hash         VARCHAR(64) NOT NULL,
    status              VARCHAR(30) NOT NULL DEFAULT 'QUEUED',
    exit_class          VARCHAR(30) NULL,
    compile_result_json TEXT        NULL,
    test_result_json    MEDIUMTEXT  NULL,
    log_object_key      VARCHAR(400) NULL,
    duration_ms         INT         NULL,
    memory_kb           INT         NULL,
    message             VARCHAR(500) NULL,
    correlation_id      VARCHAR(64) NULL,
    attempt             INT         NOT NULL DEFAULT 0,
    optimistic_lock     BIGINT      NOT NULL DEFAULT 0,
    created_at          DATETIME(3) NOT NULL,
    updated_at          DATETIME(3) NULL,
    started_at          DATETIME(3) NULL,
    completed_at        DATETIME(3) NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_code_runs_public_id UNIQUE (public_id),
    CONSTRAINT fk_code_runs_org FOREIGN KEY (org_id) REFERENCES organizations (id),
    CONSTRAINT fk_code_runs_session FOREIGN KEY (session_id) REFERENCES sessions (id),
    CONSTRAINT fk_code_runs_session_step
        FOREIGN KEY (session_step_id) REFERENCES session_steps (id),
    CONSTRAINT fk_code_runs_question FOREIGN KEY (question_id) REFERENCES questions (id),
    CONSTRAINT fk_code_runs_question_version
        FOREIGN KEY (question_version_id) REFERENCES question_versions (id),
    CONSTRAINT fk_code_runs_answer FOREIGN KEY (answer_id) REFERENCES answers (id)
);

-- Candidate run history for one question of one step, newest first.
CREATE INDEX idx_code_runs_step_question ON code_runs (session_step_id, question_id, id);
-- Recruiter evidence lookups and org-scoped dashboards.
CREATE INDEX idx_code_runs_org_status ON code_runs (org_id, status);
-- Orphan / stuck-run sweeper: find non-terminal runs older than a TTL.
CREATE INDEX idx_code_runs_inflight ON code_runs (status, created_at);
