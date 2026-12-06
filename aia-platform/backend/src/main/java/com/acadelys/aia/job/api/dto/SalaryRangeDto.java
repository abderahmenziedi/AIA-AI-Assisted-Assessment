package com.acadelys.aia.job.api.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;

/**
 * Optional salary information. Stored as a JSON document on the job
 * (architecture doc §11.2 salary_range_json): it is a display attribute,
 * never filtered or joined relationally at this stage.
 *
 * @param min      lower bound (inclusive), in currency units
 * @param max      upper bound (inclusive), in currency units
 * @param currency ISO 4217 code, e.g. EUR
 * @param period   pay period the amounts refer to
 */
public record SalaryRangeDto(
        @NotNull @Positive @Max(100_000_000) Integer min,
        @NotNull @Positive @Max(100_000_000) Integer max,
        @NotNull @Pattern(regexp = "[A-Z]{3}", message = "must be an ISO 4217 code (e.g. EUR)") String currency,
        @NotNull Period period) {

    /** Pay period for the salary amounts. */
    public enum Period {
        YEAR,
        MONTH,
        DAY,
        HOUR
    }
}
