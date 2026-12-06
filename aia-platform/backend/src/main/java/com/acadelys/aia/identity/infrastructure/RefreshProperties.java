package com.acadelys.aia.identity.infrastructure;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Refresh-token session configuration.
 *
 * @param ttl          refresh-token (and session family) lifetime
 * @param cookieName   name of the HttpOnly refresh cookie
 * @param cookieSecure whether the cookie is marked Secure (true outside
 *                     plain-HTTP local development)
 * @param cookiePath   path scope; restricted to the auth endpoints so the
 *                     browser never sends the refresh token elsewhere
 * @param cookieSameSite the {@code SameSite} attribute. {@code Strict} is the
 *                     safe default for a same-origin deployment. A frontend and
 *                     backend on <em>different</em> sites (e.g. a Vercel SPA
 *                     calling an Azure API) must use {@code None}, because
 *                     browsers refuse to attach a {@code Strict} cookie to a
 *                     cross-site request — the session would never refresh.
 *                     {@code None} is only honoured by browsers when the cookie
 *                     is also {@code Secure}, which production enforces.
 */
@ConfigurationProperties(prefix = "aia.security.refresh")
public record RefreshProperties(
        Duration ttl,
        String cookieName,
        boolean cookieSecure,
        String cookiePath,
        String cookieSameSite) {
}
