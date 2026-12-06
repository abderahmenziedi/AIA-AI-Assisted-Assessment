package com.acadelys.aia.candidate.infrastructure;

/**
 * Application count of one job (JPQL projection for workspace counters).
 *
 * @param jobPublicId public ULID of the job
 * @param count       applications attached to that job
 */
public record JobApplicationCount(String jobPublicId, long count) {
}
