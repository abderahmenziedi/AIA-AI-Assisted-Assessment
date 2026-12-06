-- P14 — Live Interview Permissions & Enhancements
--
-- Adds LIVE_INTERVIEW_* permissions to the RBAC catalog and grants them
-- to appropriate system roles. Also adds any missing indexes for performance.

-- Add live interview permissions to existing roles
-- OWNER and ADMIN: full live interview capability
INSERT INTO role_permissions (role_id, permission)
SELECT r.id, p.permission
FROM roles r
JOIN (
    SELECT 'LIVE_INTERVIEW_CREATE' AS permission UNION ALL
    SELECT 'LIVE_INTERVIEW_READ' UNION ALL
    SELECT 'LIVE_INTERVIEW_MANAGE' UNION ALL
    SELECT 'LIVE_INTERVIEW_EVALUATE'
) p
WHERE r.is_system = 1 AND r.name IN ('OWNER', 'ADMIN');

-- RECRUITER: can create, read and manage live interviews
INSERT INTO role_permissions (role_id, permission)
SELECT r.id, p.permission
FROM roles r
JOIN (
    SELECT 'LIVE_INTERVIEW_CREATE' AS permission UNION ALL
    SELECT 'LIVE_INTERVIEW_READ' UNION ALL
    SELECT 'LIVE_INTERVIEW_MANAGE'
) p
WHERE r.is_system = 1 AND r.name = 'RECRUITER';

-- INTERVIEWER: can run and evaluate live interviews
INSERT INTO role_permissions (role_id, permission)
SELECT r.id, p.permission
FROM roles r
JOIN (
    SELECT 'LIVE_INTERVIEW_READ' AS permission UNION ALL
    SELECT 'LIVE_INTERVIEW_MANAGE' UNION ALL
    SELECT 'LIVE_INTERVIEW_EVALUATE'
) p
WHERE r.is_system = 1 AND r.name = 'INTERVIEWER';

-- Add index for efficient lookup of active interviews by application
CREATE INDEX idx_live_interviews_app_status ON live_interviews (application_id, status);

-- Add index for participant connection lookups
CREATE INDEX idx_live_participants_connection ON live_participants (connection_id);
