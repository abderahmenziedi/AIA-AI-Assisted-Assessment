package com.acadelys.aia.candidate.api.dto;

import java.time.LocalDateTime;
import java.util.List;

/**
 * Candidate detail: identity plus every application inside the caller's
 * organization. Applications from other organizations are invisible by
 * construction (§11.5).
 */
public record CandidateDetailResponse(
        String id,
        String fullName,
        String email,
        String phone,
        LocalDateTime createdAt,
        List<ApplicationResponse> applications) {

    public CandidateDetailResponse {
        applications = List.copyOf(applications);
    }
}
