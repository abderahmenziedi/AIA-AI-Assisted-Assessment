-- ============================================================================
-- P15 — Integrity / Fraud Detection
--
-- Rule-based fraud signal detection during assessment sessions. Signals are
-- collected from the candidate runtime (clipboard, focus, timing), evaluated
-- by per-organization configurable rules, and surfaced as alerts for
-- recruiter review (INTEGRITY_REVIEW permission). Alerts never alter the
-- deterministic score; they are decision-support evidence only.
--
-- Conventions follow the existing schema: ULID public ids, denormalized
-- org_id for tenant isolation, DATETIME(3) UTC timestamps.
-- ============================================================================

-- ----------------------------------------------------------------------------
-- integrity_rules — per-organization configurable detection rules. Thresholds
-- are stored per rule type so recruiters can tune sensitivity without code
-- changes. Seeded lazily with defaults when an organization first uses
-- integrity features.
-- ----------------------------------------------------------------------------
CREATE TABLE integrity_rules (
    id                 BIGINT       NOT NULL AUTO_INCREMENT,
    public_id          VARCHAR(26)  NOT NULL,
    org_id             BIGINT       NOT NULL,
    rule_type          VARCHAR(40)  NOT NULL,
    enabled            BOOLEAN      NOT NULL DEFAULT TRUE,
    threshold_value    INT          NOT NULL,
    severity           VARCHAR(20)  NOT NULL,
    description        VARCHAR(500) NOT NULL,
    created_at         DATETIME(3)  NOT NULL,
    updated_at         DATETIME(3)  NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_integrity_rules_public_id UNIQUE (public_id),
    CONSTRAINT uk_integrity_rules_org_type UNIQUE (org_id, rule_type),
    CONSTRAINT fk_integrity_rules_org FOREIGN KEY (org_id) REFERENCES organizations (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- ----------------------------------------------------------------------------
-- integrity_events — raw behavior signals emitted by the candidate runtime.
-- Batched writes; details_json holds the sanitized event payload (no answer
-- content, no PII beyond what the event requires, IP hashed).
-- ----------------------------------------------------------------------------
CREATE TABLE integrity_events (
    id                 BIGINT       NOT NULL AUTO_INCREMENT,
    org_id             BIGINT       NOT NULL,
    session_id         BIGINT       NOT NULL,
    event_type         VARCHAR(40)  NOT NULL,
    details_json       JSON         NULL,
    occurred_at        DATETIME(3)  NOT NULL,
    created_at         DATETIME(3)  NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT fk_integrity_events_org FOREIGN KEY (org_id) REFERENCES organizations (id),
    CONSTRAINT fk_integrity_events_session FOREIGN KEY (session_id) REFERENCES sessions (id) ON DELETE CASCADE,
    INDEX idx_integrity_events_session (session_id, occurred_at),
    INDEX idx_integrity_events_org_type (org_id, event_type)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- ----------------------------------------------------------------------------
-- integrity_alerts — rule evaluation outcomes for recruiter review.
-- Lifecycle: OPEN → DISMISSED / CONFIRMED. status counted per session is the
-- input for the integrity summary shown in the application workspace.
-- ----------------------------------------------------------------------------
CREATE TABLE integrity_alerts (
    id                 BIGINT       NOT NULL AUTO_INCREMENT,
    public_id          VARCHAR(26)  NOT NULL,
    org_id             BIGINT       NOT NULL,
    session_id         BIGINT       NOT NULL,
    rule_type          VARCHAR(40)  NOT NULL,
    severity           VARCHAR(20)  NOT NULL,
    status             VARCHAR(20)  NOT NULL DEFAULT 'OPEN',
    count              INT          NOT NULL DEFAULT 1,
    details_json       JSON         NULL,
    resolved_at        DATETIME(3)  NULL,
    resolved_by        BIGINT       NULL,
    resolution_notes   VARCHAR(1000) NULL,
    created_at         DATETIME(3)  NOT NULL,
    updated_at         DATETIME(3)  NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_integrity_alerts_public_id UNIQUE (public_id),
    CONSTRAINT fk_integrity_alerts_org FOREIGN KEY (org_id) REFERENCES organizations (id),
    CONSTRAINT fk_integrity_alerts_session FOREIGN KEY (session_id) REFERENCES sessions (id) ON DELETE CASCADE,
    CONSTRAINT fk_integrity_alerts_resolved_by FOREIGN KEY (resolved_by) REFERENCES users (id),
    INDEX idx_integrity_alerts_org_status (org_id, status),
    INDEX idx_integrity_alerts_session (session_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
