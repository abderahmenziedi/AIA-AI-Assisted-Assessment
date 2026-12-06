package com.acadelys.aia.ai.application;

/**
 * Failure of the optional LLM layer (phase P12). Always mapped to a graceful
 * API response — the deterministic workflow must never break because the AI
 * layer failed.
 */
public class LlmException extends RuntimeException {

    /** Failure categories, distinguished for audit metadata and mapping. */
    public enum Kind {
        /** The layer is disabled or no API key is configured. */
        DISABLED,
        /** The upstream rejected the configured credentials. */
        MISCONFIGURED,
        /** The upstream is rate-limiting us. */
        RATE_LIMITED_UPSTREAM,
        /** Network error, timeout or upstream 5xx. */
        UNAVAILABLE,
        /** The model returned malformed or schema-violating output. */
        INVALID_OUTPUT
    }

    private final Kind kind;

    public LlmException(Kind kind, String message) {
        super(message);
        this.kind = kind;
    }

    public LlmException(Kind kind, String message, Throwable cause) {
        super(message, cause);
        this.kind = kind;
    }

    public Kind kind() {
        return kind;
    }
}
