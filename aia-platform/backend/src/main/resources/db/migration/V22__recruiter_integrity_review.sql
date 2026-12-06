-- P15 — Recruiters can review candidate integrity signals.
--
-- Integrity review is part of the recruiter candidate workspace. Keep this
-- idempotent so existing installations receive the permission safely.
INSERT INTO role_permissions (role_id, permission)
SELECT r.id, 'INTEGRITY_REVIEW'
FROM roles r
WHERE r.is_system = 1
  AND r.name = 'RECRUITER'
  AND NOT EXISTS (
      SELECT 1
      FROM role_permissions rp
      WHERE rp.role_id = r.id
        AND rp.permission = 'INTEGRITY_REVIEW'
  );
