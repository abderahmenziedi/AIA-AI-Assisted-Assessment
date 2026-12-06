package com.acadelys.aia.candidate.infrastructure;

import java.time.LocalDateTime;

/**
 * Aggregated org-visible activity of one candidate (JPQL projection).
 *
 * @param candidateId      internal candidate id
 * @param applicationCount applications inside the addressed organization
 * @param lastActivityAt   latest application creation/update timestamp
 */
public record CandidateOrgActivity(Long candidateId, long applicationCount,
        LocalDateTime lastActivityAt) {
}
