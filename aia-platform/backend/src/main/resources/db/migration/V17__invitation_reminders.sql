-- ============================================================================
-- AIA — V17: Invitation reminders (B3) + SMTP mail layer.
-- ----------------------------------------------------------------------------
-- Adds the tracking columns the reminder sweep needs (architecture doc made
-- room for `reminder_count`; this makes it real). Backfill keeps existing
-- rows at 0 reminders / no reminder ever sent.
--
--   reminder_count     how many relances have replaced this invitation
--   last_reminder_at   when the last reminder was dispatched
--
-- The sweep itself re-issues a fresh single-use token (resend policy A) so
-- every relance delivers a working link — the raw token is never persisted.
--
-- Two separate ALTER statements on purpose: MySQL folds both into one, but
-- H2 (unit-test database) does not support the compound ADD COLUMN, ADD
-- COLUMN form.
-- ============================================================================

ALTER TABLE invitations
    ADD COLUMN reminder_count INT NOT NULL DEFAULT 0;

ALTER TABLE invitations
    ADD COLUMN last_reminder_at DATETIME(3) NULL;

-- Reminder sweep scans (expires_at, status) then (last_reminder_at, status).
CREATE INDEX idx_invitations_reminder ON invitations (last_reminder_at, status);