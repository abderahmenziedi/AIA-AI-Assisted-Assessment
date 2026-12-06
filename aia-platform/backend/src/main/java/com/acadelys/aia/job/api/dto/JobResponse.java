package com.acadelys.aia.job.api.dto;

import com.acadelys.aia.job.domain.JobStatus;
import com.acadelys.aia.job.domain.SeniorityLevel;
import java.time.LocalDateTime;
import java.util.List;

/**
 * Full job representation (detail views).
 *
 * @param id             public ULID
 * @param title          job title
 * @param description    long-form description
 * @param seniorityLevel controlled seniority, nullable
 * @param location       location label, nullable
 * @param stack          technology tags
 * @param salaryRange    salary information, nullable
 * @param status         working status
 * @param archived       whether the job is archived (read-only)
 * @param archivedAt     archive timestamp, nullable
 * @param pipelineState  NONE / DRAFT / ACTIVE summary of the interview flow
 * @param createdAt      creation timestamp (UTC)
 * @param updatedAt      last update timestamp (UTC), nullable
 */
public record JobResponse(
        String id,
        String title,
        String description,
        SeniorityLevel seniorityLevel,
        String location,
        List<String> stack,
        SalaryRangeDto salaryRange,
        JobStatus status,
        boolean archived,
        LocalDateTime archivedAt,
        PipelineState pipelineState,
        LocalDateTime createdAt,
        LocalDateTime updatedAt) {

    public JobResponse {
        stack = stack == null ? List.of() : List.copyOf(stack);
    }

    /** Coarse pipeline indicator for job views (no fake statistics). */
    public enum PipelineState {
        NONE,
        DRAFT,
        ACTIVE
    }
}
