package com.acadelys.aia.common.error;

import java.time.Instant;
import java.util.List;
import org.slf4j.MDC;

import com.acadelys.aia.common.web.CorrelationIdFilter;

/**
 * Standard error envelope for every non-2xx API response
 * (architecture doc §20.4):
 *
 * <pre>
 * { "error": { "code", "message", "correlationId", "timestamp", "fields": [...] } }
 * </pre>
 */
public record ApiErrorResponse(Body error) {

    /** Envelope body. */
    public record Body(
            String code,
            String message,
            String correlationId,
            Instant timestamp,
            List<FieldError> fields) {

        public Body {
            fields = fields == null ? List.of() : List.copyOf(fields);
        }
    }

    /** Per-field validation detail (422 responses). */
    public record FieldError(String field, String code, String message) {
    }

    public static ApiErrorResponse of(String code, String message) {
        return of(code, message, List.of());
    }

    public static ApiErrorResponse of(String code, String message, List<FieldError> fields) {
        return new ApiErrorResponse(
                new Body(code, message, MDC.get(CorrelationIdFilter.MDC_KEY), Instant.now(), fields));
    }
}
