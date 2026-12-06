-- ============================================================================
-- MySQL initialization for local development (runs once on first startup).
--
-- The application database and user are created by the container itself from
-- MYSQL_DATABASE / MYSQL_USER / MYSQL_PASSWORD environment variables.
--
-- The application schema is owned exclusively by Flyway migrations in
--   backend/src/main/resources/db/migration/
-- DO NOT create business tables here.
-- ============================================================================

-- Ensure consistent charset/collation defaults for the application database.
ALTER DATABASE `aia` CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;
