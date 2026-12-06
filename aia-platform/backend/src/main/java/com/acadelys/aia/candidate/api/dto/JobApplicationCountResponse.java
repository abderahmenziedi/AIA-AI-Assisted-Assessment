package com.acadelys.aia.candidate.api.dto;

/**
 * Application count of one job (workspace/list counters).
 *
 * @param jobId public ULID of the job
 * @param count applications attached to that job
 */
public record JobApplicationCountResponse(String jobId, long count) {
}
