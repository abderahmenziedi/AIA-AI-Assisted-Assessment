package com.acadelys.aia.candidate.infrastructure;

import com.acadelys.aia.candidate.domain.Application;
import com.acadelys.aia.candidate.domain.Candidate;

/** One application row joined with its candidate (JPQL projection). */
public record ApplicationWithCandidate(Application application, Candidate candidate) {
}
