-- ============================================================================
-- AIA — V12: Entity-trail index for the audit log (P13 hardening)
-- ----------------------------------------------------------------------------
-- The P10 workspace timeline resolves one application's event trail with
--   WHERE org_id = ? AND entity_type = ? AND entity_id = ? ORDER BY id ASC
-- (AuditLogRepository.findByOrgIdAndEntityTypeAndEntityIdOrderByIdAsc).
--
-- audit_logs is append-only and grows with every authenticated action, but
-- the existing indexes only serve other access paths:
--   idx_audit_logs_org_created (org_id, created_at) → org dashboards
--   idx_audit_logs_action (action)                  → action lookups
-- so the timeline query filtered entity_type/entity_id row-by-row over the
-- organization's whole trail. This composite index serves the entity trail
-- directly, with id appended so the ORDER BY is resolved from the index.
-- ============================================================================

CREATE INDEX idx_audit_logs_org_entity ON audit_logs (org_id, entity_type, entity_id, id);
