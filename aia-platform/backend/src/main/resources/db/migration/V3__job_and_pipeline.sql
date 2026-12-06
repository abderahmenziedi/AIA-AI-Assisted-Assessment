-- ============================================================================
-- AIA — V3: Jobs and versioned interview pipelines (architecture doc §11.2)
-- ----------------------------------------------------------------------------
-- Conventions (same as V2, runs on MySQL 8.4 and H2):
--   * Internal PK  : BIGINT AUTO_INCREMENT (never exposed through the API)
--   * Public ID    : VARCHAR(26) ULID (exposed through the API)
--   * Timestamps   : DATETIME(3), UTC, managed by the application
--   * Multi-tenancy: every table carries org_id (denormalized on purpose so
--     isolation never requires joins — architecture doc §11.4)
--   * History      : pipeline versions are immutable once published; FKs are
--     RESTRICT except inside the strict version→steps composition (§11.1)
-- ============================================================================

-- ----------------------------------------------------------------------------
-- jobs — recruiter-managed job postings (tenant-owned aggregate root).
-- Archiving is orthogonal to the working status (DRAFT/OPEN/PAUSED/CLOSED):
-- archived_at set = read-only and hidden from default lists; restore clears
-- it and the job resumes in its previous status.
-- ----------------------------------------------------------------------------
CREATE TABLE jobs (
    id                BIGINT        NOT NULL AUTO_INCREMENT,
    public_id         VARCHAR(26)   NOT NULL,
    org_id            BIGINT        NOT NULL,
    title             VARCHAR(160)  NOT NULL,
    description       TEXT          NULL,
    seniority_level   VARCHAR(20)   NULL,
    location          VARCHAR(160)  NULL,
    stack_json        TEXT          NULL,
    salary_range_json TEXT          NULL,
    status            VARCHAR(20)   NOT NULL DEFAULT 'DRAFT',
    created_by        BIGINT        NOT NULL,
    archived_at       DATETIME(3)   NULL,
    created_at        DATETIME(3)   NOT NULL,
    updated_at        DATETIME(3)   NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_jobs_public_id UNIQUE (public_id),
    CONSTRAINT fk_jobs_org FOREIGN KEY (org_id) REFERENCES organizations (id),
    CONSTRAINT fk_jobs_created_by FOREIGN KEY (created_by) REFERENCES users (id)
);

-- List screens: filter by status / archived state, sort by created/updated.
CREATE INDEX idx_jobs_org_status ON jobs (org_id, status, archived_at);
CREATE INDEX idx_jobs_org_created ON jobs (org_id, created_at);
CREATE INDEX idx_jobs_org_title ON jobs (org_id, title);

-- ----------------------------------------------------------------------------
-- pipelines — head record (mutable pointer) of the versioned interview flow.
-- One pipeline per job (the cahier des charges models a single versioned
-- flow per job); active_version_id is the head pointer (§11.6) — its FK is
-- added after pipeline_versions exists. optimistic_lock serializes
-- concurrent activations.
-- ----------------------------------------------------------------------------
CREATE TABLE pipelines (
    id                BIGINT       NOT NULL AUTO_INCREMENT,
    public_id         VARCHAR(26)  NOT NULL,
    org_id            BIGINT       NOT NULL,
    job_id            BIGINT       NOT NULL,
    name              VARCHAR(160) NOT NULL,
    active_version_id BIGINT       NULL,
    optimistic_lock   INT          NOT NULL DEFAULT 0,
    created_at        DATETIME(3)  NOT NULL,
    updated_at        DATETIME(3)  NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_pipelines_public_id UNIQUE (public_id),
    CONSTRAINT uk_pipelines_job UNIQUE (job_id),
    CONSTRAINT fk_pipelines_org FOREIGN KEY (org_id) REFERENCES organizations (id),
    CONSTRAINT fk_pipelines_job FOREIGN KEY (job_id) REFERENCES jobs (id)
);

-- ----------------------------------------------------------------------------
-- pipeline_versions — immutable once PUBLISHED; sessions will pin these rows
-- (sessions.pipeline_version_id, future phase). Never deleted: history must
-- stay reproducible. UNIQUE(pipeline_id, version_no) also protects against
-- concurrent draft creation.
-- ----------------------------------------------------------------------------
CREATE TABLE pipeline_versions (
    id           BIGINT      NOT NULL AUTO_INCREMENT,
    pipeline_id  BIGINT      NOT NULL,
    version_no   INT         NOT NULL,
    status       VARCHAR(20) NOT NULL DEFAULT 'DRAFT',
    published_at DATETIME(3) NULL,
    published_by BIGINT      NULL,
    created_at   DATETIME(3) NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_pipeline_versions_no UNIQUE (pipeline_id, version_no),
    CONSTRAINT fk_pipeline_versions_pipeline FOREIGN KEY (pipeline_id) REFERENCES pipelines (id),
    CONSTRAINT fk_pipeline_versions_publisher FOREIGN KEY (published_by) REFERENCES users (id),
    CONSTRAINT ck_pipeline_versions_no CHECK (version_no >= 1)
);

ALTER TABLE pipelines
    ADD CONSTRAINT fk_pipelines_active_version
    FOREIGN KEY (active_version_id) REFERENCES pipeline_versions (id);

-- ----------------------------------------------------------------------------
-- pipeline_version_steps — ordered, typed steps of one version. Strict
-- composition: deleted only together with a DRAFT version (application rule;
-- published versions have no delete path). Weights deliberately absent —
-- they belong to the versioned scoring configuration (§11.10 D3).
-- question_selection_json is reserved for the question-bank phase.
-- ----------------------------------------------------------------------------
CREATE TABLE pipeline_version_steps (
    id                      BIGINT       NOT NULL AUTO_INCREMENT,
    pipeline_version_id     BIGINT       NOT NULL,
    order_idx               INT          NOT NULL,
    type                    VARCHAR(30)  NOT NULL,
    title                   VARCHAR(160) NOT NULL,
    duration_sec            INT          NULL,
    question_selection_json TEXT         NULL,
    config_json             TEXT         NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_pipeline_steps_order UNIQUE (pipeline_version_id, order_idx),
    CONSTRAINT fk_pipeline_steps_version FOREIGN KEY (pipeline_version_id)
        REFERENCES pipeline_versions (id) ON DELETE CASCADE,
    CONSTRAINT ck_pipeline_steps_order CHECK (order_idx >= 0),
    CONSTRAINT ck_pipeline_steps_duration CHECK (duration_sec IS NULL OR duration_sec > 0)
);

-- ----------------------------------------------------------------------------
-- pipeline_templates — reusable pipeline definitions. The step configuration
-- is stored as a self-contained JSON document (allowed by the JSON policy
-- §11.9: config document, never queried relationally). Creating a pipeline
-- from a template COPIES the definition — templates never share mutable
-- step rows with job pipelines. org_id NULL = future system templates.
-- ----------------------------------------------------------------------------
CREATE TABLE pipeline_templates (
    id              BIGINT       NOT NULL AUTO_INCREMENT,
    public_id       VARCHAR(26)  NOT NULL,
    org_id          BIGINT       NULL,
    name            VARCHAR(160) NOT NULL,
    description     TEXT         NULL,
    definition_json TEXT         NOT NULL,
    created_by      BIGINT       NULL,
    created_at      DATETIME(3)  NOT NULL,
    updated_at      DATETIME(3)  NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_pipeline_templates_public_id UNIQUE (public_id),
    CONSTRAINT fk_pipeline_templates_org FOREIGN KEY (org_id) REFERENCES organizations (id),
    CONSTRAINT fk_pipeline_templates_creator FOREIGN KEY (created_by) REFERENCES users (id)
);

CREATE INDEX idx_pipeline_templates_org ON pipeline_templates (org_id);
