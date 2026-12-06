package com.acadelys.aia.identity.application;

import com.acadelys.aia.common.error.ApiErrorResponse;
import com.acadelys.aia.common.error.ApiException;
import com.acadelys.aia.identity.infrastructure.PasswordProperties;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * Enforces the configurable password policy (prompt §5). Violations are
 * reported as 422 field errors on the {@code password} field; the submitted
 * value itself is never echoed back, logged or stored.
 */
@Component
public class PasswordPolicy {

    private final PasswordProperties properties;

    public PasswordPolicy(PasswordProperties properties) {
        this.properties = properties;
    }

    public void validate(String password) {
        List<ApiErrorResponse.FieldError> errors = new ArrayList<>();
        if (password.length() < properties.minLength()) {
            errors.add(fieldError("PASSWORD_TOO_SHORT",
                    "Password must be at least " + properties.minLength() + " characters long."));
        }
        if (password.length() > properties.maxLength()) {
            errors.add(fieldError("PASSWORD_TOO_LONG",
                    "Password must be at most " + properties.maxLength() + " characters long."));
        }
        if (properties.requireLetter() && password.chars().noneMatch(Character::isLetter)) {
            errors.add(fieldError("PASSWORD_NEEDS_LETTER", "Password must contain at least one letter."));
        }
        if (properties.requireDigit() && password.chars().noneMatch(Character::isDigit)) {
            errors.add(fieldError("PASSWORD_NEEDS_DIGIT", "Password must contain at least one digit."));
        }
        if (!errors.isEmpty()) {
            throw ApiException.validation(errors);
        }
    }

    private static ApiErrorResponse.FieldError fieldError(String code, String message) {
        return new ApiErrorResponse.FieldError("password", code, message);
    }
}
