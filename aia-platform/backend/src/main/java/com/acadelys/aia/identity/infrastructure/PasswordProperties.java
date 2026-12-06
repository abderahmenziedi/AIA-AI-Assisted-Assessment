package com.acadelys.aia.identity.infrastructure;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Configurable password policy (prompt §5).
 *
 * @param minLength     minimum accepted length
 * @param maxLength     maximum accepted length (defense against hashing DoS)
 * @param requireLetter whether at least one letter is required
 * @param requireDigit  whether at least one digit is required
 */
@ConfigurationProperties(prefix = "aia.security.password")
public record PasswordProperties(
        int minLength,
        int maxLength,
        boolean requireLetter,
        boolean requireDigit) {
}
