package com.acadelys.aia.identity.application;

import com.acadelys.aia.identity.domain.RefreshToken;
import com.acadelys.aia.identity.domain.RefreshTokenStatus;
import com.acadelys.aia.identity.infrastructure.RefreshProperties;
import com.acadelys.aia.identity.infrastructure.RefreshTokenRepository;
import com.github.f4b6a3.ulid.UlidCreator;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Optional;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Rotating refresh-token sessions (architecture doc §8).
 *
 * <p>Raw tokens are 48 bytes of {@link SecureRandom} output (Base64URL);
 * the database stores only their SHA-256 hash. Each successful refresh marks
 * the presented token ROTATED and issues a new ACTIVE token in the same
 * family. Presenting a ROTATED or REVOKED token is treated as theft: the
 * whole family is revoked and the caller receives a
 * {@link Outcome.ReuseDetected} to audit.</p>
 */
@Service
public class RefreshTokenService {

    private static final int TOKEN_BYTES = 48;

    private final RefreshTokenRepository repository;
    private final RefreshProperties properties;
    private final Clock clock;
    private final SecureRandom secureRandom = new SecureRandom();

    public RefreshTokenService(RefreshTokenRepository repository, RefreshProperties properties, Clock clock) {
        this.repository = repository;
        this.properties = properties;
        this.clock = clock;
    }

    /** Starts a new session family for a user (login/registration). */
    @Transactional
    public Issued issue(Long userId) {
        return persistNewToken(userId, UlidCreator.getUlid().toString());
    }

    /**
     * Attempts to rotate the presented raw token. Never issues a new token
     * for anything but the single ACTIVE head of a family.
     *
     * <p>{@code REQUIRES_NEW}: the state transition (rotation, or family
     * revocation on reuse) must persist even when the caller subsequently
     * throws — e.g. the 401 raised after theft detection must not roll back
     * the revocation.</p>
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Outcome rotate(String rawToken) {
        LocalDateTime now = now();
        Optional<RefreshToken> found = repository.findByTokenHash(sha256(rawToken));
        if (found.isEmpty()) {
            return new Outcome.Unknown();
        }
        RefreshToken presented = found.get();
        if (!presented.isActive()) {
            repository.revokeFamily(presented.getFamilyId(), now, RefreshTokenStatus.REVOKED);
            return new Outcome.ReuseDetected(presented.getUserId(), presented.getFamilyId());
        }
        if (presented.isExpired(now)) {
            presented.markRevoked(now);
            return new Outcome.Expired(presented.getUserId());
        }
        presented.markRotated(now);
        Issued next = persistNewToken(presented.getUserId(), presented.getFamilyId());
        return new Outcome.Rotated(presented.getUserId(), next);
    }

    /** Revokes the whole family the raw token belongs to (logout). */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Optional<Long> revokeFamilyOf(String rawToken) {
        return repository.findByTokenHash(sha256(rawToken)).map(token -> {
            repository.revokeFamily(token.getFamilyId(), now(), RefreshTokenStatus.REVOKED);
            return token.getUserId();
        });
    }

    private Issued persistNewToken(Long userId, String familyId) {
        byte[] bytes = new byte[TOKEN_BYTES];
        secureRandom.nextBytes(bytes);
        String rawToken = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        LocalDateTime now = now();
        RefreshToken token = RefreshToken.issue(
                userId, familyId, sha256(rawToken), now.plus(properties.ttl()), now);
        repository.save(token);
        return new Issued(rawToken, token);
    }

    private LocalDateTime now() {
        return LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
    }

    private static String sha256(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 unavailable", exception);
        }
    }

    /**
     * A freshly issued token: the raw value (returned once to the client,
     * never persisted) and its stored entity.
     */
    public record Issued(String rawToken, RefreshToken token) {
    }

    /** Result of a rotation attempt. */
    public sealed interface Outcome {

        /** Success: the presented token was the ACTIVE family head. */
        record Rotated(Long userId, Issued next) implements Outcome {
        }

        /** The presented token was already ROTATED/REVOKED — theft signal. */
        record ReuseDetected(Long userId, String familyId) implements Outcome {
        }

        /** The presented token exists but its lifetime has elapsed. */
        record Expired(Long userId) implements Outcome {
        }

        /** No such token (random/forged value). */
        record Unknown() implements Outcome {
        }
    }
}
