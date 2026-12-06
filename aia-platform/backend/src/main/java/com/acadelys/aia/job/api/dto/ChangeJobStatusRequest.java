package com.acadelys.aia.job.api.dto;

import com.acadelys.aia.job.domain.JobStatus;
import jakarta.validation.constraints.NotNull;

/**
 * Controlled status transition request. The domain validates that the
 * transition is legal; arbitrary status jumps are rejected with 409.
 */
public record ChangeJobStatusRequest(@NotNull JobStatus status) {
}
