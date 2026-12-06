-- ============================================================================
-- AIA — V19: self-referential link from a generated variant question to the
-- question it was derived from (B5 "question variants" via the AI layer).
--
-- Design note: arrays/JSON were considered and rejected — a variant has
-- exactly one parent, and the FK makes that 1:N relationship queryable and
-- portable across MySQL 8.4 and H2. Linked variants are promiscuous by
-- design too: the parent may be archived or even re-archived long after the
-- variant diverged, so deletion must NEVER cascade (RESTRICT/NO ACTION).
-- The FK is added separately from the column so the up-table stays lean.
-- ============================================================================

ALTER TABLE questions
    ADD COLUMN variant_of_id BIGINT NULL;

ALTER TABLE questions
    ADD CONSTRAINT fk_questions_variant_of
    FOREIGN KEY (variant_of_id) REFERENCES questions (id);

CREATE INDEX idx_questions_variant_of ON questions (variant_of_id);
