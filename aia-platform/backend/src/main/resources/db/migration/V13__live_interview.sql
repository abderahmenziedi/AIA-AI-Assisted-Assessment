-- P14 — Live Interview / WebRTC
--
-- Live technical interviews orchestrated over WebSocket/STOMP with peer-to-peer
-- WebRTC media. This migration ONLY adds live-interview specific tables. It
-- does NOT duplicate existing structures (applications, sessions, session_steps,
-- answers, scores, manual_evaluations, audit_log). Integration with those
-- modules happens through foreign keys.

CREATE TABLE live_interviews (
    id                 BIGINT AUTO_INCREMENT PRIMARY KEY,
    public_id          VARCHAR(26) NOT NULL,
    org_id             BIGINT NOT NULL,
    application_id     BIGINT NOT NULL,
    session_id         BIGINT NULL,
    created_by_user_id BIGINT NOT NULL,
    status             VARCHAR(20) NOT NULL,
    scheduled_at       DATETIME NULL,
    started_at         DATETIME NULL,
    paused_at          DATETIME NULL,
    total_paused_ms    BIGINT NOT NULL DEFAULT 0,
    ended_at           DATETIME NULL,
    duration_minutes   INT NOT NULL DEFAULT 60,
    current_step_id    BIGINT NULL,
    optimistic_lock    BIGINT NOT NULL DEFAULT 0,
    created_at         DATETIME NOT NULL,
    updated_at         DATETIME NULL,
    CONSTRAINT uk_live_interviews_public_id UNIQUE (public_id),
    CONSTRAINT fk_live_interviews_org FOREIGN KEY (org_id) REFERENCES organizations (id),
    CONSTRAINT fk_live_interviews_application FOREIGN KEY (application_id) REFERENCES applications (id),
    CONSTRAINT fk_live_interviews_session FOREIGN KEY (session_id) REFERENCES sessions (id),
    CONSTRAINT fk_live_interviews_created_by FOREIGN KEY (created_by_user_id) REFERENCES users (id),
    INDEX idx_live_interviews_org (org_id),
    INDEX idx_live_interviews_application (application_id),
    INDEX idx_live_interviews_status (status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE live_participants (
    id                 BIGINT AUTO_INCREMENT PRIMARY KEY,
    live_interview_id  BIGINT NOT NULL,
    user_id            BIGINT NULL,
    candidate_id       BIGINT NULL,
    participant_type   VARCHAR(20) NOT NULL,
    display_name       VARCHAR(200) NOT NULL,
    joined_at          DATETIME NULL,
    left_at            DATETIME NULL,
    presence_status    VARCHAR(20) NOT NULL,
    last_seen_at       DATETIME NULL,
    connection_id      VARCHAR(64) NULL,
    created_at         DATETIME NOT NULL,
    CONSTRAINT fk_live_participants_interview FOREIGN KEY (live_interview_id) REFERENCES live_interviews (id) ON DELETE CASCADE,
    CONSTRAINT fk_live_participants_user FOREIGN KEY (user_id) REFERENCES users (id),
    CONSTRAINT fk_live_participants_candidate FOREIGN KEY (candidate_id) REFERENCES candidates (id),
    INDEX idx_live_participants_interview (live_interview_id),
    INDEX idx_live_participants_type (participant_type)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE live_events (
    id                 BIGINT AUTO_INCREMENT PRIMARY KEY,
    live_interview_id  BIGINT NOT NULL,
    event_type         VARCHAR(50) NOT NULL,
    actor_user_id      BIGINT NULL,
    actor_type         VARCHAR(20) NOT NULL,
    payload_json       TEXT NULL,
    created_at         DATETIME NOT NULL,
    CONSTRAINT fk_live_events_interview FOREIGN KEY (live_interview_id) REFERENCES live_interviews (id) ON DELETE CASCADE,
    INDEX idx_live_events_interview (live_interview_id),
    INDEX idx_live_events_type (event_type)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE live_chat_messages (
    id                 BIGINT AUTO_INCREMENT PRIMARY KEY,
    public_id          VARCHAR(26) NOT NULL,
    live_interview_id  BIGINT NOT NULL,
    sender_user_id     BIGINT NULL,
    sender_candidate_id BIGINT NULL,
    sender_type        VARCHAR(20) NOT NULL,
    sender_display     VARCHAR(200) NOT NULL,
    message            VARCHAR(2000) NOT NULL,
    created_at         DATETIME NOT NULL,
    CONSTRAINT uk_live_chat_messages_public_id UNIQUE (public_id),
    CONSTRAINT fk_live_chat_interview FOREIGN KEY (live_interview_id) REFERENCES live_interviews (id) ON DELETE CASCADE,
    INDEX idx_live_chat_interview (live_interview_id),
    INDEX idx_live_chat_created (created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE live_notes (
    id                 BIGINT AUTO_INCREMENT PRIMARY KEY,
    public_id          VARCHAR(26) NOT NULL,
    live_interview_id  BIGINT NOT NULL,
    step_id            BIGINT NULL,
    author_user_id     BIGINT NOT NULL,
    content            TEXT NOT NULL,
    created_at         DATETIME NOT NULL,
    updated_at         DATETIME NULL,
    CONSTRAINT uk_live_notes_public_id UNIQUE (public_id),
    CONSTRAINT fk_live_notes_interview FOREIGN KEY (live_interview_id) REFERENCES live_interviews (id) ON DELETE CASCADE,
    CONSTRAINT fk_live_notes_author FOREIGN KEY (author_user_id) REFERENCES users (id),
    INDEX idx_live_notes_interview (live_interview_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
