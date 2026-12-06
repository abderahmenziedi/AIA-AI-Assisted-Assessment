package com.acadelys.aia.candidate.application;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;

/**
 * Invitation token material (architecture doc §18, R4).
 *
 * <p>Raw tokens are 32 bytes from a CSPRNG, URL-safe Base64 encoded
 * (43 characters, 256 bits of entropy) — never derived from ids, never
 * predictable. Only the SHA-256 hex digest is ever persisted or compared;
 * the raw token exists in memory just long enough to build the invitation
 * URL returned once to the recruiter.</p>
 */
public final class InvitationTokens {

    /** Raw token length in bytes before Base64 encoding. */
    public static final int TOKEN_BYTES = 32;

    private static final SecureRandom RANDOM = new SecureRandom();

    private InvitationTokens() {
    }

    /** Generates a fresh URL-safe raw token (43 chars, no padding). */
    public static String generate() {
        byte[] bytes = new byte[TOKEN_BYTES];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    /** SHA-256 hex digest — the only representation that touches storage. */
    public static String hash(String rawToken) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(rawToken.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 unavailable", exception);
        }
    }
}
