package com.acadelys.aia.job.api.dto;

import com.acadelys.aia.job.domain.JobStatus;
import com.acadelys.aia.job.domain.SeniorityLevel;
import java.time.LocalDateTime;

/**
 * Compact job row for the recruiter list.
 *
 * @param id             public ULID
 * @param title          job title
 * @param status         working status
 * @param archived       whether the job is archived
 * @param seniorityLevel controlled seniority, nullable
 * @param location       location label, nullable
 * @param pipelineState  NONE / DRAFT / ACTIVE
 * @param createdAt      creation timestamp (UTC)
 * @param updatedAt      last update timestamp (UTC), nullable
 */
public record JobSummaryResponse(
        String id,
        String title,
        JobStatus status,
        boolean archived,
        SeniorityLevel seniorityLevel,
        String location,
        JobResponse.PipelineState pipelineState,
        LocalDateTime createdAt,
        LocalDateTime updatedAt) {
}
