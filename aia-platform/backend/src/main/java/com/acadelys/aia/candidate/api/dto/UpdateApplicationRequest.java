package com.acadelys.aia.candidate.api.dto;

import com.acadelys.aia.candidate.domain.ApplicationStatus;
import jakarta.validation.constraints.NotNull;

/**
 * Recruiter-driven status change. Only WITHDRAWN (close) and APPLIED
 * (reopen) are recruiter-settable; INVITED/ACCEPTED are owned by the
 * invitation lifecycle and rejected here.
 */
public record UpdateApplicationRequest(@NotNull ApplicationStatus status) {
}
