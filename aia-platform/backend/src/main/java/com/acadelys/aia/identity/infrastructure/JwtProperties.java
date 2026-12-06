package com.acadelys.aia.identity.infrastructure;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Access-token (JWT) configuration. The signing secret comes exclusively
 * from environment configuration ({@code JWT_SECRET}); production refuses to
 * start without it (application-prod.yml declares no default).
 *
 * @param secret         HMAC-SHA-256 signing key material (min. 32 bytes)
 * @param issuer         {@code iss} claim, validated on every token
 * @param audience       {@code aud} claim, validated on every token
 * @param accessTokenTtl lifetime of access tokens (short-lived by design)
 */
@ConfigurationProperties(prefix = "aia.security.jwt")
public record JwtProperties(
        String secret,
        String issuer,
        String audience,
        Duration accessTokenTtl) {
}
