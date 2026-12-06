package com.acadelys.aia.job.api.dto;

import com.acadelys.aia.job.domain.SeniorityLevel;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.List;

/**
 * Job creation payload. The organization and creator are NEVER part of the
 * payload — both come from the trusted server-side request context.
 *
 * @param title          job title
 * @param description    optional long-form description
 * @param seniorityLevel optional controlled seniority
 * @param location       optional location label
 * @param stack          optional technology tags
 * @param salaryRange    optional salary information
 */
public record CreateJobRequest(
        @NotBlank @Size(min = 3, max = 160) String title,
        @Size(max = 20_000) String description,
        SeniorityLevel seniorityLevel,
        @Size(max = 160) String location,
        @Size(max = 30) List<@NotBlank @Size(max = 60) String> stack,
        @Valid SalaryRangeDto salaryRange) {

    public CreateJobRequest {
        stack = stack == null ? null : List.copyOf(stack);
    }
}
