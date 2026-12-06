package com.acadelys.aia.identity.api.dto;

/**
 * Successful authentication response. The refresh token is NOT part of the
 * body — it travels exclusively in the HttpOnly {@code aia_refresh} cookie.
 *
 * @param accessToken      short-lived JWT for the Authorization header
 * @param tokenType        always {@code Bearer}
 * @param expiresInSeconds access-token lifetime in seconds
 * @param user             safe representation of the authenticated user
 */
public record AuthResponse(
        String accessToken,
        String tokenType,
        long expiresInSeconds,
        UserDto user) {

    public static AuthResponse bearer(String accessToken, long expiresInSeconds, UserDto user) {
        return new AuthResponse(accessToken, "Bearer", expiresInSeconds, user);
    }
}
