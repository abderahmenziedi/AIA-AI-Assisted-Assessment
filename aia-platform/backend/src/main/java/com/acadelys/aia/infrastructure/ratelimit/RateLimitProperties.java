package com.acadelys.aia.infrastructure.ratelimit;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Configurable rate limits (fixed window, Redis-backed).
 *
 * @param enabled            master switch (disabled in the H2 test profile)
 * @param loginIp            login attempts per client IP
 * @param loginEmail         login attempts per target account (email hash)
 * @param registerIp         registrations per client IP
 * @param refreshIp          refresh calls per client IP
 * @param invitationLookupIp public invitation resolutions per client IP
 * @param invitationAcceptIp invitation acceptance attempts per client IP
 * @param invitationResendUser invitation resends per recruiter account
 * @param sessionLookupIp    public session-state resolutions per client IP
 *                           (generous: the runtime polls state on load and
 *                           after transitions; mutations require the valid
 *                           256-bit token and are not IP-limited so shared
 *                           NATs can never break a running assessment)
 * @param aiAssistUser       AI-assistance calls per recruiter account
 *                           (phase P12 — bounds paid upstream API cost)
 */
@ConfigurationProperties(prefix = "aia.security.rate-limit")
public record RateLimitProperties(
        boolean enabled,
        Rule loginIp,
        Rule loginEmail,
        Rule registerIp,
        Rule refreshIp,
        Rule invitationLookupIp,
        Rule invitationAcceptIp,
        Rule invitationResendUser,
        Rule sessionLookupIp,
        Rule aiAssistUser) {

    /**
     * One fixed-window rule.
     *
     * @param limit  maximum requests per window
     * @param window window length
     */
    public record Rule(int limit, Duration window) {
    }
}
