package com.acadelys.aia.common.error;

import org.springframework.http.HttpStatus;

import java.util.List;
import java.util.Optional;

/**
 * Application exception carrying a stable error code and HTTP status,
 * rendered by {@link GlobalExceptionHandler} into the standard envelope.
 * The message is client-facing: it must never contain secrets or internals.
 */
public class ApiException extends RuntimeException {

    private final HttpStatus status;
    private final String code;
    private final transient List<ApiErrorResponse.FieldError> fields;
    private final Long retryAfterSeconds;

    public ApiException(HttpStatus status, String code, String message) {
        this(status, code, message, List.of(), null);
    }

    public ApiException(HttpStatus status, String code, String message,
            List<ApiErrorResponse.FieldError> fields, Long retryAfterSeconds) {
        super(message);
        this.status = status;
        this.code = code;
        this.fields = List.copyOf(fields);
        this.retryAfterSeconds = retryAfterSeconds;
    }

    public static ApiException validation(List<ApiErrorResponse.FieldError> fields) {
        return new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, ErrorCodes.VALIDATION_ERROR,
                "Request validation failed.", fields, null);
    }

    public static ApiException rateLimited(long retryAfterSeconds) {
        return new ApiException(HttpStatus.TOO_MANY_REQUESTS, ErrorCodes.RATE_LIMITED,
                "Too many requests. Please try again later.", List.of(), retryAfterSeconds);
    }

    public HttpStatus getStatus() {
        return status;
    }

    public String getCode() {
        return code;
    }

    public List<ApiErrorResponse.FieldError> getFields() {
        return fields;
    }

    public Optional<Long> getRetryAfterSeconds() {
        return Optional.ofNullable(retryAfterSeconds);
    }
}
