package com.acadelys.aia.identity.infrastructure;

import com.acadelys.aia.identity.domain.User;
import com.github.f4b6a3.ulid.UlidCreator;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.Date;
import java.util.Optional;
import javax.crypto.SecretKey;
import org.springframework.stereotype.Service;

/**
 * Issues and validates HMAC-SHA-256 signed access tokens.
 *
 * <p>Claims are minimal by design (no permissions — they would go stale on
 * role changes; authorization is resolved server-side per request):
 * {@code sub} = user public ULID, {@code jti} = unique token id,
 * {@code typ} = {@code access}, {@code ver} = user token version (server-side
 * revocation lever), plus {@code iss}/{@code aud}/{@code iat}/{@code exp}.</p>
 */
@Service
public class JwtService {

    /** Custom claim: token type discriminator. */
    public static final String CLAIM_TYPE = "typ";
    /** Custom claim: user token version. */
    public static final String CLAIM_VERSION = "ver";
    /** Only value accepted for {@link #CLAIM_TYPE}. */
    public static final String TYPE_ACCESS = "access";

    private static final int MIN_SECRET_BYTES = 32;

    private final JwtProperties properties;
    private final SecretKey signingKey;
    private final Clock clock;

    public JwtService(JwtProperties properties, Clock clock) {
        byte[] keyBytes = properties.secret().getBytes(StandardCharsets.UTF_8);
        if (keyBytes.length < MIN_SECRET_BYTES) {
            throw new IllegalStateException(
                    "aia.security.jwt.secret must be at least " + MIN_SECRET_BYTES + " bytes.");
        }
        this.properties = properties;
        this.signingKey = Keys.hmacShaKeyFor(keyBytes);
        this.clock = clock;
    }

    public String issueAccessToken(User user) {
        Instant now = clock.instant();
        return Jwts.builder()
                .subject(user.getPublicId())
                .id(UlidCreator.getUlid().toString())
                .issuer(properties.issuer())
                .audience().add(properties.audience()).and()
                .claim(CLAIM_TYPE, TYPE_ACCESS)
                .claim(CLAIM_VERSION, user.getTokenVersion())
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plus(properties.accessTokenTtl())))
                .signWith(signingKey)
                .compact();
    }

    public long accessTokenTtlSeconds() {
        return properties.accessTokenTtl().toSeconds();
    }

    /**
     * Validates signature, expiry, issuer, audience and token type.
     *
     * @return the verified claims, or empty for any invalid token (details
     *     are deliberately not surfaced to callers or clients)
     */
    public Optional<Claims> parseAccessToken(String rawToken) {
        try {
            Claims claims = Jwts.parser()
                    .verifyWith(signingKey)
                    .requireIssuer(properties.issuer())
                    .requireAudience(properties.audience())
                    .clock(() -> Date.from(clock.instant()))
                    .build()
                    .parseSignedClaims(rawToken)
                    .getPayload();
            if (!TYPE_ACCESS.equals(claims.get(CLAIM_TYPE, String.class))) {
                return Optional.empty();
            }
            return Optional.of(claims);
        } catch (JwtException | IllegalArgumentException exception) {
            return Optional.empty();
        }
    }
}
