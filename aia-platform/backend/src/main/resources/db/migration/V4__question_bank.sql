-- ============================================================================
-- AIA — V4: Skills taxonomy + versioned question bank + pipeline binding
-- (architecture doc §11.2 "Skills & question bank", §11.6 versioning,
--  §11.7 head/version pattern, §11.9 JSON policy)
-- ----------------------------------------------------------------------------
-- Conventions (same as V2/V3, runs on MySQL 8.4 and H2):
--   * Internal PK  : BIGINT AUTO_INCREMENT (never exposed through the API)
--   * Public ID    : VARCHAR(26) ULID (exposed through the API)
--   * Timestamps   : DATETIME(3), UTC, managed by the application
--   * Multi-tenancy: tenant-owned tables carry org_id
--   * History      : published question versions are immutable and never
--     deleted; pipeline bindings pin exact version rows (RESTRICT FKs)
-- ============================================================================

-- ----------------------------------------------------------------------------
-- skills — org-owned assessable competencies (data-driven taxonomy, §11.2).
-- Slug is the normalized identity (prevents "Java" vs "java" duplicates).
-- category is a free label ("Backend", "Frontend"...) — deliberately no
-- parent hierarchy yet (architecture models category only; no cycles risk).
-- Archive semantics (archived_at), never deletion: future evidence and
-- skill scores must keep resolving.
-- ----------------------------------------------------------------------------
CREATE TABLE skills (
    id          BIGINT       NOT NULL AUTO_INCREMENT,
    public_id   VARCHAR(26)  NOT NULL,
    org_id      BIGINT       NOT NULL,
    name        VARCHAR(120) NOT NULL,
    slug        VARCHAR(120) NOT NULL,
    category    VARCHAR(120) NULL,
    description TEXT         NULL,
    archived_at DATETIME(3)  NULL,
    created_at  DATETIME(3)  NOT NULL,
    updated_at  DATETIME(3)  NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_skills_public_id UNIQUE (public_id),
    CONSTRAINT uk_skills_org_slug UNIQUE (org_id, slug),
    CONSTRAINT fk_skills_org FOREIGN KEY (org_id) REFERENCES organizations (id)
);

CREATE INDEX idx_skills_org_name ON skills (org_id, name);

-- ----------------------------------------------------------------------------
-- questions — logical head of an assessment item (§11.7). Identity and
-- cross-version metadata live here; content lives in question_versions.
-- current_version_id points at the single published version (NULL = the
-- question was never published → lifecycle DRAFT). Archiving is orthogonal
-- (archived_at), like jobs: archived questions cannot be newly attached to
-- pipelines but history stays readable.
-- anti_cheat_level is a controlled enum consumed by future fraud modules.
-- ----------------------------------------------------------------------------
CREATE TABLE questions (
    id                 BIGINT      NOT NULL AUTO_INCREMENT,
    public_id          VARCHAR(26) NOT NULL,
    org_id             BIGINT      NOT NULL,
    type               VARCHAR(20) NOT NULL,
    anti_cheat_level   VARCHAR(10) NOT NULL DEFAULT 'MEDIUM',
    current_version_id BIGINT      NULL,
    optimistic_lock    INT         NOT NULL DEFAULT 0,
    created_by         BIGINT      NOT NULL,
    archived_at        DATETIME(3) NULL,
    created_at         DATETIME(3) NOT NULL,
    updated_at         DATETIME(3) NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_questions_public_id UNIQUE (public_id),
    CONSTRAINT fk_questions_org FOREIGN KEY (org_id) REFERENCES organizations (id),
    CONSTRAINT fk_questions_created_by FOREIGN KEY (created_by) REFERENCES users (id)
);

-- Bank list screens: filter by type / archived state, sort by recency.
CREATE INDEX idx_questions_org_type ON questions (org_id, type, archived_at);
CREATE INDEX idx_questions_org_created ON questions (org_id, created_at);

-- ----------------------------------------------------------------------------
-- question_versions — append-only content history (§11.10 D2). DRAFT is the
-- only editable state; PUBLISHED is frozen forever (future sessions pin
-- these rows); ARCHIVED = superseded published version, still readable.
-- JSON columns follow the §11.9 policy: options_json (QCM rendering),
-- answer_key_json (server-side answer key — NEVER exposed to candidate
-- APIs), grading_spec_json (type-specific evaluation configuration).
-- difficulty is the controlled 1–4 scale (1 Beginner … 4 Expert).
-- ----------------------------------------------------------------------------
CREATE TABLE question_versions (
    id                BIGINT       NOT NULL AUTO_INCREMENT,
    question_id       BIGINT       NOT NULL,
    version_no        INT          NOT NULL,
    status            VARCHAR(20)  NOT NULL DEFAULT 'DRAFT',
    title             VARCHAR(200) NOT NULL,
    statement         TEXT         NULL,
    difficulty        INT          NOT NULL DEFAULT 2,
    duration_hint_sec INT          NULL,
    options_json      TEXT         NULL,
    answer_key_json   TEXT         NULL,
    grading_spec_json TEXT         NULL,
    created_by        BIGINT       NOT NULL,
    published_at      DATETIME(3)  NULL,
    created_at        DATETIME(3)  NOT NULL,
    updated_at        DATETIME(3)  NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_question_versions_no UNIQUE (question_id, version_no),
    CONSTRAINT fk_question_versions_question FOREIGN KEY (question_id) REFERENCES questions (id),
    CONSTRAINT fk_question_versions_creator FOREIGN KEY (created_by) REFERENCES users (id),
    CONSTRAINT ck_question_versions_no CHECK (version_no >= 1),
    CONSTRAINT ck_question_versions_difficulty CHECK (difficulty BETWEEN 1 AND 4),
    CONSTRAINT ck_question_versions_duration
        CHECK (duration_hint_sec IS NULL OR duration_hint_sec > 0)
);

CREATE INDEX idx_question_versions_question_status ON question_versions (question_id, status);

ALTER TABLE questions
    ADD CONSTRAINT fk_questions_current_version
    FOREIGN KEY (current_version_id) REFERENCES question_versions (id);

-- ----------------------------------------------------------------------------
-- question_version_skills — deterministic weighted skill mapping per
-- VERSION (§11.10 D5: relational, never a JSON tag list). Weights are
-- DECIMAL(5,4) fractions; the application validates that they sum to 1.
-- Cascade only from the version side (drafts may be discarded); skills are
-- RESTRICT — an archived skill keeps resolving for history.
-- ----------------------------------------------------------------------------
CREATE TABLE question_version_skills (
    id                  BIGINT        NOT NULL AUTO_INCREMENT,
    question_version_id BIGINT        NOT NULL,
    skill_id            BIGINT        NOT NULL,
    weight              DECIMAL(5, 4) NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_question_version_skills UNIQUE (question_version_id, skill_id),
    CONSTRAINT fk_qvs_version FOREIGN KEY (question_version_id)
        REFERENCES question_versions (id) ON DELETE CASCADE,
    CONSTRAINT fk_qvs_skill FOREIGN KEY (skill_id) REFERENCES skills (id),
    CONSTRAINT ck_qvs_weight CHECK (weight > 0 AND weight <= 1)
);

CREATE INDEX idx_qvs_skill ON question_version_skills (skill_id);

-- ----------------------------------------------------------------------------
-- question_tags — normalized slug tags on the question HEAD (cross-version
-- discovery metadata, §11.2). Uniqueness is per (question, tag); the tag
-- index serves the bank's tag filter.
-- ----------------------------------------------------------------------------
CREATE TABLE question_tags (
    id          BIGINT      NOT NULL AUTO_INCREMENT,
    question_id BIGINT      NOT NULL,
    tag         VARCHAR(60) NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_question_tags UNIQUE (question_id, tag),
    CONSTRAINT fk_question_tags_question FOREIGN KEY (question_id)
        REFERENCES questions (id) ON DELETE CASCADE
);

CREATE INDEX idx_question_tags_tag ON question_tags (tag);

-- ----------------------------------------------------------------------------
-- code_tasks — per-language execution material of CODE/DEBUG versions
-- (§11.2). starter_code doubles as the buggy code of DEBUG questions.
-- test_bundle_ref is an object-storage reference (hidden tests never live
-- in the database rows served to candidates); limits_json carries the
-- runner limits (time/memory) — genuinely extensible configuration.
-- Cascade from the version side only (draft discard).
-- ----------------------------------------------------------------------------
CREATE TABLE code_tasks (
    id                   BIGINT       NOT NULL AUTO_INCREMENT,
    question_version_id  BIGINT       NOT NULL,
    language             VARCHAR(30)  NOT NULL,
    starter_code         TEXT         NULL,
    test_bundle_ref      VARCHAR(500) NULL,
    test_visibility_json TEXT         NULL,
    limits_json          TEXT         NULL,
    created_at           DATETIME(3)  NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_code_tasks_language UNIQUE (question_version_id, language),
    CONSTRAINT fk_code_tasks_version FOREIGN KEY (question_version_id)
        REFERENCES question_versions (id) ON DELETE CASCADE
);

-- ----------------------------------------------------------------------------
-- pipeline_step_questions — relational binding between a pipeline step and
-- PINNED question versions. The reserved question_selection_json on the
-- step keeps only the small selection config ({mode, poolSize}); actual
-- references are relational so reproducibility is FK-enforced (§11.7):
-- an active pipeline can never silently resolve "latest version".
-- Cascade follows the strict composition chain (draft version → steps →
-- bindings); question/version FKs are RESTRICT — bound content can never
-- be hard-deleted from under a pipeline.
-- ----------------------------------------------------------------------------
CREATE TABLE pipeline_step_questions (
    id                       BIGINT NOT NULL AUTO_INCREMENT,
    pipeline_version_step_id BIGINT NOT NULL,
    question_id              BIGINT NOT NULL,
    question_version_id      BIGINT NOT NULL,
    order_idx                INT    NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_psq_order UNIQUE (pipeline_version_step_id, order_idx),
    CONSTRAINT uk_psq_question UNIQUE (pipeline_version_step_id, question_id),
    CONSTRAINT fk_psq_step FOREIGN KEY (pipeline_version_step_id)
        REFERENCES pipeline_version_steps (id) ON DELETE CASCADE,
    CONSTRAINT fk_psq_question FOREIGN KEY (question_id) REFERENCES questions (id),
    CONSTRAINT fk_psq_version FOREIGN KEY (question_version_id) REFERENCES question_versions (id),
    CONSTRAINT ck_psq_order CHECK (order_idx >= 0)
);

CREATE INDEX idx_psq_question ON pipeline_step_questions (question_id);
