package com.acadelys.aia.job.api.dto;

import com.acadelys.aia.job.domain.SeniorityLevel;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.List;

/**
 * Job content update. Replaces the editable content fields as a whole
 * (document semantics — the client always sends the full edited form).
 * Status is deliberately NOT here: it changes only through the controlled
 * transition endpoint.
 */
public record UpdateJobRequest(
        @NotBlank @Size(min = 3, max = 160) String title,
        @Size(max = 20_000) String description,
        SeniorityLevel seniorityLevel,
        @Size(max = 160) String location,
        @Size(max = 30) List<@NotBlank @Size(max = 60) String> stack,
        @Valid SalaryRangeDto salaryRange) {

    public UpdateJobRequest {
        stack = stack == null ? null : List.copyOf(stack);
    }
}
