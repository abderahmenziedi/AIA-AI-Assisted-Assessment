package com.acadelys.aia.identity;

import static org.assertj.core.api.Assertions.assertThat;

import com.acadelys.aia.identity.domain.User;
import com.acadelys.aia.identity.infrastructure.JwtProperties;
import com.acadelys.aia.identity.infrastructure.JwtService;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.LocalDateTime;
import org.junit.jupiter.api.Test;

/**
 * JWT unit tests: signature, expiry, issuer/audience, token type and the
 * uniqueness of token ids. No Spring context required.
 */
class JwtServiceTest {

    private static final String SECRET = "unit-test-secret-0123456789-0123456789-0123456789";
    private static final Instant NOW = Instant.parse("2026-01-01T12:00:00Z");

    private final JwtProperties properties =
            new JwtProperties(SECRET, "aia", "aia-api", Duration.ofMinutes(15));

    private JwtService serviceAt(Instant instant, JwtProperties props) {
        return new JwtService(props, Clock.fixed(instant, ZoneOffset.UTC));
    }

    private User user() {
        return User.register("01ARZ3NDEKTSV4RRFFQ69G5FAV", "jwt@example.com", "$argon2id$fake",
                "Jwt User", LocalDateTime.of(2026, 1, 1, 0, 0));
    }

    @Test
    void validTokenIsAcceptedAndCarriesExpectedClaims() {
        JwtService service = serviceAt(NOW, properties);
        String token = service.issueAccessToken(user());

        var claims = service.parseAccessToken(token).orElseThrow();
        assertThat(claims.getSubject()).isEqualTo("01ARZ3NDEKTSV4RRFFQ69G5FAV");
        assertThat(claims.getId()).isNotBlank();
        assertThat(claims.getIssuer()).isEqualTo("aia");
        assertThat(claims.get(JwtService.CLAIM_TYPE, String.class)).isEqualTo(JwtService.TYPE_ACCESS);
        assertThat(claims.get(JwtService.CLAIM_VERSION, Integer.class)).isZero();
        // No sensitive data and no permission sets inside the token.
        assertThat(claims.keySet()).doesNotContain("email", "permissions", "role", "password");
    }

    @Test
    void everyTokenHasAUniqueTokenId() {
        JwtService service = serviceAt(NOW, properties);
        var first = service.parseAccessToken(service.issueAccessToken(user())).orElseThrow();
        var second = service.parseAccessToken(service.issueAccessToken(user())).orElseThrow();

        assertThat(first.getId()).isNotEqualTo(second.getId());
    }

    @Test
    void expiredTokenIsRejected() {
        String token = serviceAt(NOW, properties).issueAccessToken(user());
        JwtService later = serviceAt(NOW.plus(Duration.ofMinutes(16)), properties);

        assertThat(later.parseAccessToken(token)).isEmpty();
    }

    @Test
    void tokenSignedWithADifferentKeyIsRejected() {
        JwtProperties otherKey = new JwtProperties(
                "another-secret-9876543210-9876543210-987654", "aia", "aia-api", Duration.ofMinutes(15));
        String forged = serviceAt(NOW, otherKey).issueAccessToken(user());

        assertThat(serviceAt(NOW, properties).parseAccessToken(forged)).isEmpty();
    }

    @Test
    void tokenWithWrongIssuerOrAudienceIsRejected() {
        JwtProperties wrongIssuer = new JwtProperties(SECRET, "evil", "aia-api", Duration.ofMinutes(15));
        JwtProperties wrongAudience = new JwtProperties(SECRET, "aia", "other-api", Duration.ofMinutes(15));

        JwtService service = serviceAt(NOW, properties);
        assertThat(service.parseAccessToken(serviceAt(NOW, wrongIssuer).issueAccessToken(user()))).isEmpty();
        assertThat(service.parseAccessToken(serviceAt(NOW, wrongAudience).issueAccessToken(user()))).isEmpty();
    }

    @Test
    void malformedTokensAreRejected() {
        JwtService service = serviceAt(NOW, properties);

        assertThat(service.parseAccessToken("not-a-jwt")).isEmpty();
        assertThat(service.parseAccessToken("aaa.bbb.ccc")).isEmpty();
        assertThat(service.parseAccessToken("")).isEmpty();
    }

    @Test
    void weakSigningSecretIsRefusedAtStartup() {
        JwtProperties weak = new JwtProperties("too-short", "aia", "aia-api", Duration.ofMinutes(15));

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> serviceAt(NOW, weak))
                .isInstanceOf(IllegalStateException.class);
    }
}
