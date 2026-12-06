package com.acadelys.aia.common.security.port;

import com.acadelys.aia.common.security.AuthenticatedUser;

import java.util.Optional;

/**
 * Port: validates a raw access token (JWT) and resolves the authenticated
 * user. Implemented by the identity module; consumed by the HTTP security
 * filter and the WebSocket CONNECT interceptor so neither depends on
 * identity internals.
 */
public interface AccessTokenAuthenticator {

    /**
     * Validates signature, expiry, issuer, audience, token type and token
     * version, then loads the user.
     *
     * @param rawToken the compact JWT (without the {@code Bearer } prefix)
     * @return the authenticated user, or empty if the token is invalid,
     *     expired, or the user is no longer ACTIVE
     */
    Optional<AuthenticatedUser> authenticate(String rawToken);
}
