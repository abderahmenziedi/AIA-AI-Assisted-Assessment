-- P21 — Recruiters can review live-interview notes.
--
-- Recruiters already create, read and manage live interviews. Granting the
-- evaluation permission keeps the recruiter candidate workspace and live room
-- consistent for notes and post-interview review.
INSERT INTO role_permissions (role_id, permission)
SELECT r.id, 'LIVE_INTERVIEW_EVALUATE'
FROM roles r
WHERE r.is_system = 1
  AND r.name = 'RECRUITER'
  AND NOT EXISTS (
      SELECT 1
      FROM role_permissions rp
      WHERE rp.role_id = r.id
        AND rp.permission = 'LIVE_INTERVIEW_EVALUATE'
  );
