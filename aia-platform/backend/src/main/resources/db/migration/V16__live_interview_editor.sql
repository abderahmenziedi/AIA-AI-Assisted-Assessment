-- B1 — Live interview collaborative editor
--
-- One shared code document per live interview. The document is server-authoritative:
-- every STOMP '/app/live/{id}/editor' op is applied serially (per-interview lock),
-- the document is the rebased base, and the applied op is broadcast to the room
-- topic '/topic/live/{id}/editor'. New joiners read the full document via REST and
-- replay any ops whose sequence number exceeds the returned op_sequence.

CREATE TABLE live_interview_documents (
    id                BIGINT AUTO_INCREMENT PRIMARY KEY,
    live_interview_id BIGINT NOT NULL,
    content           TEXT NOT NULL,
    op_sequence       BIGINT NOT NULL DEFAULT 0,
    updated_by        BIGINT NULL,
    updated_at        DATETIME NOT NULL,
    CONSTRAINT uk_live_docs_interview UNIQUE (live_interview_id),
    CONSTRAINT fk_live_docs_interview FOREIGN KEY (live_interview_id)
        REFERENCES live_interviews (id) ON DELETE CASCADE,
    CONSTRAINT fk_live_docs_author FOREIGN KEY (updated_by) REFERENCES users (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;