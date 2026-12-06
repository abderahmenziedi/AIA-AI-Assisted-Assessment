package com.acadelys.aia.job.domain;

import java.util.Map;
import java.util.Set;

/**
 * Working lifecycle of a job posting. Archiving is deliberately NOT a status:
 * it is an orthogonal flag ({@code archived_at}) so a restored job resumes
 * exactly where it left off (see {@link Job}). This mirrors the architecture
 * convention of soft-delete flags on operator-managed catalog entities
 * (architecture doc §11.1) while keeping the state machine small.
 *
 * <p>Legal transitions:</p>
 * <pre>
 * DRAFT  → OPEN
 * OPEN   → PAUSED | CLOSED
 * PAUSED → OPEN   | CLOSED
 * CLOSED → OPEN   (reopen)
 * </pre>
 */
public enum JobStatus {

    DRAFT,
    OPEN,
    PAUSED,
    CLOSED;

    private static final Map<JobStatus, Set<JobStatus>> LEGAL_TRANSITIONS = Map.of(
            DRAFT, Set.of(OPEN),
            OPEN, Set.of(PAUSED, CLOSED),
            PAUSED, Set.of(OPEN, CLOSED),
            CLOSED, Set.of(OPEN));

    /** Whether the domain allows moving from this status to {@code target}. */
    public boolean canTransitionTo(JobStatus target) {
        return LEGAL_TRANSITIONS.getOrDefault(this, Set.of()).contains(target);
    }
}
