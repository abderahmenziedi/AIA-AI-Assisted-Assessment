package com.acadelys.aia.identity.infrastructure;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Duration;
import java.util.Arrays;
import java.util.Optional;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Component;

/**
 * Builds and reads the HttpOnly refresh-token cookie.
 *
 * <p>Attributes: {@code HttpOnly} (no JavaScript access), {@code SameSite}
 * (not attached to cross-site requests unless explicitly set to {@code None}),
 * {@code Secure} outside local HTTP development, and a path restricted to
 * {@code /api/v1/auth} so the token is only ever transmitted to the auth
 * endpoints.</p>
 */
@Component
public class RefreshCookieFactory {

    private final RefreshProperties properties;

    public RefreshCookieFactory(RefreshProperties properties) {
        this.properties = properties;
    }

    public ResponseCookie create(String rawRefreshToken) {
        return build(rawRefreshToken, properties.ttl());
    }

    /** An expired cookie that instructs the browser to drop the token. */
    public ResponseCookie clear() {
        return build("", Duration.ZERO);
    }

    public Optional<String> read(HttpServletRequest request) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) {
            return Optional.empty();
        }
        return Arrays.stream(cookies)
                .filter(cookie -> properties.cookieName().equals(cookie.getName()))
                .map(Cookie::getValue)
                .filter(value -> value != null && !value.isBlank())
                .findFirst();
    }

    private ResponseCookie build(String value, Duration maxAge) {
        return ResponseCookie.from(properties.cookieName(), value)
                .httpOnly(true)
                .secure(properties.cookieSecure())
                .sameSite(properties.cookieSameSite())
                .path(properties.cookiePath())
                .maxAge(maxAge)
                .build();
    }
}
