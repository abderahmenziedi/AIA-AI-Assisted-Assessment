-- ============================================================================
-- V11 — AI assistance layer (phase P12)
--
-- No new tables: AI output is ephemeral derived data — generated on demand,
-- returned to the recruiter, never persisted next to authoritative tables.
-- Provenance metadata (feature, model, latency, outcome) lives in the
-- existing append-only audit_log via AuditService.
--
-- This migration only seeds the AI_ASSIST_USE permission grant.
-- (Permission names mirror com.acadelys.aia.common.security.Permission)
-- ============================================================================

-- Every collaborating role may use AI assistance: recruiters and owners on
-- the decision surface, interviewers when reviewing free-text answers.
-- Candidates never hold accounts, so candidate exposure is impossible.
INSERT INTO role_permissions (role_id, permission)
SELECT r.id, 'AI_ASSIST_USE'
FROM roles r
WHERE r.is_system = 1 AND r.name IN ('OWNER', 'ADMIN', 'RECRUITER', 'INTERVIEWER');
