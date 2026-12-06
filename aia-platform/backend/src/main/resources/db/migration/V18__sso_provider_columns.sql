-- ============================================================================
-- AIA — V18: SSO provider columns (B4).
-- ----------------------------------------------------------------------------
-- Enables third-party sign-in (Google / Microsoft) that links into the same
-- identity model (architecture doc §18.1 reserved `users.auth_provider`).
--
--   auth_provider          PASSWORD | GOOGLE | MICROSOFT; default PASSWORD
--   auth_provider_subject  the OIDC `sub` claim, bound exactly once per
--                          (provider, subject) pair
--
-- SSO-only users keep `password_hash` NOT NULL: it holds an Argon2id hash of
-- an unguessable random value, so the entity invariant ("password_hash only
-- ever contains an Argon2id encoded hash") holds and the timing-equalized
-- password login path behaves identically for every account.
--
-- Two separate ALTER statements on purpose: H2 (unit-test database) rejects
-- the compound ADD COLUMN, ADD COLUMN form.
-- ============================================================================

ALTER TABLE users
    ADD COLUMN auth_provider VARCHAR(20) NOT NULL DEFAULT 'PASSWORD';

ALTER TABLE users
    ADD COLUMN auth_provider_subject VARCHAR(100) NULL;

-- Lookup by (provider, subject): prevents one OIDC identity from creating a
-- second account after an email change.
CREATE INDEX idx_users_auth_provider_subject ON users (auth_provider, auth_provider_subject);