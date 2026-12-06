package com.acadelys.aia.common.security;

/**
 * Server-side authenticated identity attached to the request after JWT
 * validation. This — never client-supplied data — is the authoritative
 * source of "who is calling".
 *
 * <p>Only users in {@code ACTIVE} status whose {@code token_version} matches
 * the access-token claim are ever represented by this type; the
 * {@link com.acadelys.aia.common.security.port.AccessTokenAuthenticator}
 * enforces this invariant.</p>
 *
 * @param id            internal database identifier (never exposed to clients)
 * @param publicId      ULID exposed through the API ({@code sub} JWT claim)
 * @param email         normalized email address
 * @param fullName      display name
 * @param platformAdmin whether the user is a platform-level administrator
 */
public record AuthenticatedUser(
        Long id,
        String publicId,
        String email,
        String fullName,
        boolean platformAdmin) {
}
