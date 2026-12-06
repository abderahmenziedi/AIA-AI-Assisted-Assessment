package com.acadelys.aia.infrastructure.ratelimit;

import com.acadelys.aia.common.error.ApiException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

/**
 * Redis-backed fixed-window rate limiter for the authentication endpoints.
 *
 * <p>Keys are {@code rl:{scope}:{sha256(key)}} — raw IPs and emails are never
 * written to Redis. The counter is INCRemented and the window TTL set on
 * first hit; exceeding the limit raises 429 with a {@code Retry-After}
 * header equal to the remaining window.</p>
 *
 * <p><strong>Failure mode:</strong> if Redis is unreachable the limiter
 * fails open (allows the request) and logs a warning. Availability of login
 * is preferred over strict limiting, and brute force remains bounded by
 * Argon2id verification cost; the trade-off is documented in
 * docs/development/03-identity-authentication.md.</p>
 */
@Service
public class RateLimiterService {

    private static final Logger log = LoggerFactory.getLogger(RateLimiterService.class);

    private final StringRedisTemplate redisTemplate;
    private final RateLimitProperties properties;

    public RateLimiterService(StringRedisTemplate redisTemplate, RateLimitProperties properties) {
        this.redisTemplate = redisTemplate;
        this.properties = properties;
    }

    public boolean isEnabled() {
        return properties.enabled();
    }

    /**
     * Consumes one unit from the window identified by {@code scope + key}.
     *
     * @throws ApiException 429 {@code RATE_LIMITED} when the limit is hit
     */
    public void consume(String scope, String key, RateLimitProperties.Rule rule) {
        if (!properties.enabled() || rule == null) {
            return;
        }
        String redisKey = "rl:" + scope + ":" + sha256(key);
        try {
            Long count = redisTemplate.opsForValue().increment(redisKey);
            if (count != null && count == 1L) {
                redisTemplate.expire(redisKey, rule.window());
            }
            if (count != null && count > rule.limit()) {
                Long ttl = redisTemplate.getExpire(redisKey, TimeUnit.SECONDS);
                long retryAfter = ttl == null || ttl < 0 ? rule.window().toSeconds() : ttl;
                throw ApiException.rateLimited(retryAfter);
            }
        } catch (DataAccessException exception) {
            log.warn("Rate limiter unavailable (fail-open) for scope {}: {}", scope, exception.getMessage());
        }
    }

    public RateLimitProperties.Rule loginIpRule() {
        return properties.loginIp();
    }

    public RateLimitProperties.Rule loginEmailRule() {
        return properties.loginEmail();
    }

    public RateLimitProperties.Rule registerIpRule() {
        return properties.registerIp();
    }

    public RateLimitProperties.Rule refreshIpRule() {
        return properties.refreshIp();
    }

    public RateLimitProperties.Rule invitationLookupIpRule() {
        return properties.invitationLookupIp();
    }

    public RateLimitProperties.Rule invitationAcceptIpRule() {
        return properties.invitationAcceptIp();
    }

    public RateLimitProperties.Rule invitationResendUserRule() {
        return properties.invitationResendUser();
    }

    public RateLimitProperties.Rule sessionLookupIpRule() {
        return properties.sessionLookupIp();
    }

    public RateLimitProperties.Rule aiAssistUserRule() {
        return properties.aiAssistUser();
    }

    private static String sha256(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 unavailable", exception);
        }
    }
}
