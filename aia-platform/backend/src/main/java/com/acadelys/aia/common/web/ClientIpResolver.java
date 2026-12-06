package com.acadelys.aia.common.web;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.stereotype.Component;

/**
 * Resolves the client IP for rate limiting and audit hashing.
 *
 * <p>Trusts the first {@code X-Forwarded-For} entry because the API is only
 * reachable through the reverse proxy (Nginx) in deployed environments; in
 * local development the header is absent and the socket address is used.
 * The raw IP is never persisted — audit records store a SHA-256 hash.</p>
 */
@Component
public class ClientIpResolver {

    public String resolve(HttpServletRequest request) {
        String forwarded = request.getHeader("X-Forwarded-For");
        if (forwarded != null && !forwarded.isBlank()) {
            int comma = forwarded.indexOf(',');
            return (comma > 0 ? forwarded.substring(0, comma) : forwarded).trim();
        }
        return request.getRemoteAddr();
    }
}
