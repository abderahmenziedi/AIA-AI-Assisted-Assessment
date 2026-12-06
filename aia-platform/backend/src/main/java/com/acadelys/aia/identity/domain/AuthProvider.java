package com.acadelys.aia.identity.domain;

/**
 * How an account authenticates (architecture doc §18.1, {@code users.auth_provider}).
 *
 * <p>{@code PASSWORD} is the classic email+password account. {@code GOOGLE} /
 * {@code MICROSOFT} accounts were created through, or linked to, an OAuth2
 * identity provider and have no usable password.</p>
 */
public enum AuthProvider {

    /** Classic email + Argon2id password account (the original flow). */
    PASSWORD,

    /** Google OIDC (GSI / OAuth2 client). */
    GOOGLE,

    /** Microsoft Entra ID (AAD) via the v2.0 endpoints. */
    MICROSOFT
}
