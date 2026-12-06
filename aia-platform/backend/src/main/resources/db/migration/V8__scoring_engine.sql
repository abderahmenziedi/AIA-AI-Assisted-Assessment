-- ============================================================================
-- AIA — V8: Deterministic scoring & evaluation engine (architecture doc §13)
-- ----------------------------------------------------------------------------
-- Conventions (same as V2–V7, runs on MySQL 8.4 and H2):
--   * Internal PK  : BIGINT AUTO_INCREMENT (never exposed through the API)
--   * Public ID    : VARCHAR(26) ULID where a row is API-addressable
--   * Timestamps   : DATETIME(3), UTC, managed by the application
--   * Multi-tenancy: org_id denormalized so tenant checks never require joins
--   * Money-grade math: DECIMAL columns — scores must never depend on
--     floating-point rounding (same inputs = same result)
--
-- Evidence-first model (§13.3): a score result is an IMMUTABLE snapshot of
-- one calculation over immutable evidence (frozen question versions, frozen
-- answers, code-run records). Recalculation inserts a NEW score_results row;
-- history is never mutated. The exact configuration used (skill weights,
-- thresholds, rubric, default points) is embedded in config_snapshot_json so
-- later configuration changes can never rewrite an old report.
-- ============================================================================

-- Versioned scoring configuration of one job. Append-only: saving the
-- configuration inserts version_no + 1; score results reference the version
-- they used and additionally embed a full snapshot.
CREATE TABLE scoring_configs (
    id          BIGINT       NOT NULL AUTO_INCREMENT,
    public_id   VARCHAR(26)  NOT NULL,
    org_id      BIGINT       NOT NULL,
    job_id      BIGINT       NOT NULL,
    version_no  INT          NOT NULL,
    config_json MEDIUMTEXT   NOT NULL,
    created_by  BIGINT       NULL,
    created_at  DATETIME(3)  NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_scoring_configs_public_id UNIQUE (public_id),
    CONSTRAINT uk_scoring_configs_job_version UNIQUE (job_id, version_no),
    CONSTRAINT fk_scoring_configs_org FOREIGN KEY (org_id) REFERENCES organizations (id),
    CONSTRAINT fk_scoring_configs_job FOREIGN KEY (job_id) REFERENCES jobs (id),
    CONSTRAINT fk_scoring_configs_user FOREIGN KEY (created_by) REFERENCES users (id)
);

-- One immutable calculation outcome for one session. Multiple rows per
-- session are the recalculation history; the latest row (highest id) is the
-- current result. total_* are partial when manual review is still pending.
CREATE TABLE score_results (
    id                     BIGINT       NOT NULL AUTO_INCREMENT,
    public_id              VARCHAR(26)  NOT NULL,
    org_id                 BIGINT       NOT NULL,
    session_id             BIGINT       NOT NULL,
    application_id         BIGINT       NOT NULL,
    scoring_config_version INT          NOT NULL,
    status                 VARCHAR(30)  NOT NULL,
    verdict                VARCHAR(20)  NULL,
    total_raw              DECIMAL(8,2) NULL,
    total_max              DECIMAL(8,2) NULL,
    total_percent          DECIMAL(5,2) NULL,
    evaluated_percent      DECIMAL(5,2) NULL,
    config_snapshot_json   MEDIUMTEXT   NOT NULL,
    penalties_json         TEXT         NULL,
    calculated_by          BIGINT       NULL,
    created_at             DATETIME(3)  NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_score_results_public_id UNIQUE (public_id),
    CONSTRAINT fk_score_results_org FOREIGN KEY (org_id) REFERENCES organizations (id),
    CONSTRAINT fk_score_results_session FOREIGN KEY (session_id) REFERENCES sessions (id),
    CONSTRAINT fk_score_results_application
        FOREIGN KEY (application_id) REFERENCES applications (id),
    CONSTRAINT fk_score_results_user FOREIGN KEY (calculated_by) REFERENCES users (id)
);

-- Latest-result lookups and history listings.
CREATE INDEX idx_score_results_session ON score_results (session_id, id);
CREATE INDEX idx_score_results_application ON score_results (application_id, id);

-- Per-question outcome of one calculation. detail_json carries the
-- rule-specific explanation (selection vs key, tests passed, rubric
-- breakdown) — recruiter-facing material, never serialized to candidates.
CREATE TABLE question_scores (
    id                  BIGINT       NOT NULL AUTO_INCREMENT,
    score_result_id     BIGINT       NOT NULL,
    session_step_id     BIGINT       NOT NULL,
    question_id         BIGINT       NOT NULL,
    question_version_id BIGINT       NOT NULL,
    answer_id           BIGINT       NULL,
    evaluation_status   VARCHAR(30)  NOT NULL,
    method              VARCHAR(30)  NULL,
    raw_score           DECIMAL(8,2) NULL,
    max_score           DECIMAL(8,2) NOT NULL,
    percent             DECIMAL(5,2) NULL,
    detail_json         TEXT         NULL,
    PRIMARY KEY (id),
    CONSTRAINT fk_question_scores_result
        FOREIGN KEY (score_result_id) REFERENCES score_results (id),
    CONSTRAINT fk_question_scores_step
        FOREIGN KEY (session_step_id) REFERENCES session_steps (id),
    CONSTRAINT fk_question_scores_question FOREIGN KEY (question_id) REFERENCES questions (id),
    CONSTRAINT fk_question_scores_version
        FOREIGN KEY (question_version_id) REFERENCES question_versions (id),
    CONSTRAINT fk_question_scores_answer FOREIGN KEY (answer_id) REFERENCES answers (id)
);

CREATE INDEX idx_question_scores_result ON question_scores (score_result_id);

-- Per-skill aggregation of one calculation. Skill name/slug are snapshotted
-- so renaming a skill later cannot rewrite a historical report.
CREATE TABLE skill_scores (
    id                BIGINT       NOT NULL AUTO_INCREMENT,
    score_result_id   BIGINT       NOT NULL,
    skill_id          BIGINT       NULL,
    skill_slug        VARCHAR(120) NOT NULL,
    skill_name        VARCHAR(120) NOT NULL,
    percent           DECIMAL(5,2) NULL,
    weight            DECIMAL(7,4) NOT NULL,
    weighted_points   DECIMAL(8,4) NULL,
    evaluated_percent DECIMAL(5,2) NULL,
    question_count    INT          NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT fk_skill_scores_result FOREIGN KEY (score_result_id) REFERENCES score_results (id),
    CONSTRAINT fk_skill_scores_skill FOREIGN KEY (skill_id) REFERENCES skills (id)
);

CREATE INDEX idx_skill_scores_result ON skill_scores (score_result_id);

-- Evidence links: every question score points at the concrete records that
-- produced it (answer snapshot, code run, manual rubric evaluation), so the
-- recruiter can always answer "WHY did the candidate receive this score?".
CREATE TABLE score_evidence (
    id                   BIGINT       NOT NULL AUTO_INCREMENT,
    score_result_id      BIGINT       NOT NULL,
    question_score_id    BIGINT       NOT NULL,
    evidence_type        VARCHAR(30)  NOT NULL,
    answer_id            BIGINT       NULL,
    code_run_id          BIGINT       NULL,
    manual_evaluation_id BIGINT       NULL,
    summary              VARCHAR(300) NULL,
    PRIMARY KEY (id),
    CONSTRAINT fk_score_evidence_result
        FOREIGN KEY (score_result_id) REFERENCES score_results (id),
    CONSTRAINT fk_score_evidence_question_score
        FOREIGN KEY (question_score_id) REFERENCES question_scores (id),
    CONSTRAINT fk_score_evidence_answer FOREIGN KEY (answer_id) REFERENCES answers (id),
    CONSTRAINT fk_score_evidence_code_run FOREIGN KEY (code_run_id) REFERENCES code_runs (id)
);

CREATE INDEX idx_score_evidence_result ON score_evidence (score_result_id);

-- Manual rubric evaluations — SEPARATE from automatic results (§25): a
-- reviewer scores explicit rubric criteria for questions the engine cannot
-- evaluate deterministically (SYSTEM_DESIGN, unmatched QROC, unrunnable
-- code). One row per (session, question), updatable until consumed; every
-- save is audited. Recalculation reads these as evidence.
CREATE TABLE manual_evaluations (
    id                  BIGINT       NOT NULL AUTO_INCREMENT,
    public_id           VARCHAR(26)  NOT NULL,
    org_id              BIGINT       NOT NULL,
    session_id          BIGINT       NOT NULL,
    question_id         BIGINT       NOT NULL,
    question_version_id BIGINT       NOT NULL,
    rubric_json         TEXT         NOT NULL,
    raw_score           DECIMAL(8,2) NOT NULL,
    max_score           DECIMAL(8,2) NOT NULL,
    percent             DECIMAL(5,2) NOT NULL,
    overall_note        TEXT         NULL,
    reviewer_user_id    BIGINT       NOT NULL,
    created_at          DATETIME(3)  NOT NULL,
    updated_at          DATETIME(3)  NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_manual_evaluations_public_id UNIQUE (public_id),
    CONSTRAINT uk_manual_evaluations_target UNIQUE (session_id, question_id),
    CONSTRAINT fk_manual_evaluations_org FOREIGN KEY (org_id) REFERENCES organizations (id),
    CONSTRAINT fk_manual_evaluations_session FOREIGN KEY (session_id) REFERENCES sessions (id),
    CONSTRAINT fk_manual_evaluations_question
        FOREIGN KEY (question_id) REFERENCES questions (id),
    CONSTRAINT fk_manual_evaluations_version
        FOREIGN KEY (question_version_id) REFERENCES question_versions (id),
    CONSTRAINT fk_manual_evaluations_reviewer
        FOREIGN KEY (reviewer_user_id) REFERENCES users (id)
);

-- Explicit recruiter verdict override of ONE score result (§26). The
-- original verdict stays on score_results untouched; the override is a
-- separate, audited record — at most one per result.
CREATE TABLE score_overrides (
    id               BIGINT       NOT NULL AUTO_INCREMENT,
    public_id        VARCHAR(26)  NOT NULL,
    org_id           BIGINT       NOT NULL,
    score_result_id  BIGINT       NOT NULL,
    original_verdict VARCHAR(20)  NOT NULL,
    new_verdict      VARCHAR(20)  NOT NULL,
    reason           VARCHAR(500) NOT NULL,
    actor_user_id    BIGINT       NOT NULL,
    created_at       DATETIME(3)  NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_score_overrides_public_id UNIQUE (public_id),
    CONSTRAINT uk_score_overrides_result UNIQUE (score_result_id),
    CONSTRAINT fk_score_overrides_org FOREIGN KEY (org_id) REFERENCES organizations (id),
    CONSTRAINT fk_score_overrides_result
        FOREIGN KEY (score_result_id) REFERENCES score_results (id),
    CONSTRAINT fk_score_overrides_actor FOREIGN KEY (actor_user_id) REFERENCES users (id)
);

-- ============================================================================
-- Seed: SCORE_* permission grants
-- (Permission names mirror com.acadelys.aia.common.security.Permission)
-- ============================================================================

-- OWNER and ADMIN: the full scoring capability set.
INSERT INTO role_permissions (role_id, permission)
SELECT r.id, p.permission
FROM roles r
JOIN (
    SELECT 'SCORE_READ' AS permission UNION ALL
    SELECT 'SCORE_CALCULATE' UNION ALL
    SELECT 'SCORE_RECALCULATE' UNION ALL
    SELECT 'SCORE_REVIEW' UNION ALL
    SELECT 'SCORE_OVERRIDE'
) p
WHERE r.is_system = 1 AND r.name IN ('OWNER', 'ADMIN');

-- RECRUITER: owns the evaluation workflow end to end.
INSERT INTO role_permissions (role_id, permission)
SELECT r.id, p.permission
FROM roles r
JOIN (
    SELECT 'SCORE_READ' AS permission UNION ALL
    SELECT 'SCORE_CALCULATE' UNION ALL
    SELECT 'SCORE_RECALCULATE' UNION ALL
    SELECT 'SCORE_REVIEW' UNION ALL
    SELECT 'SCORE_OVERRIDE'
) p
WHERE r.is_system = 1 AND r.name = 'RECRUITER';

-- INTERVIEWER: reads results and submits manual rubric evaluations, but
-- cannot trigger calculations or override verdicts (least privilege).
INSERT INTO role_permissions (role_id, permission)
SELECT r.id, p.permission
FROM roles r
JOIN (
    SELECT 'SCORE_READ' AS permission UNION ALL
    SELECT 'SCORE_REVIEW'
) p
WHERE r.is_system = 1 AND r.name = 'INTERVIEWER';
