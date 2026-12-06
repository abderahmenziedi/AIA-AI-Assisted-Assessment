package com.acadelys.aia.candidate.domain;

import java.util.Map;
import java.util.Set;

/**
 * Application lifecycle — deliberately the smallest set that supports the
 * current product (invite → accept), designed to grow towards the session
 * engine (P7 adds progression states) without remodeling:
 *
 * <pre>
 * APPLIED ──► INVITED ──► ACCEPTED
 *    ▲           │            │
 *    │(reopen/   ▼            ▼
 * WITHDRAWN ◄────┴────────────┘   (withdraw from any non-terminal state)
 * </pre>
 *
 * <p>Hiring outcomes (HIRED / REJECTED) are intentionally absent: per the
 * architecture they live in the future append-only {@code decisions} table,
 * not on the application row.</p>
 */
public enum ApplicationStatus {

    /** Application exists; no active invitation. */
    APPLIED,
    /** An invitation has been issued and is the candidate's entry path. */
    INVITED,
    /** The candidate accepted the invitation — ready for a future session. */
    ACCEPTED,
    /** Closed by the recruiter (or candidate drop-out); reopenable. */
    WITHDRAWN;

    private static final Map<ApplicationStatus, Set<ApplicationStatus>> ALLOWED = Map.of(
            APPLIED, Set.of(INVITED, WITHDRAWN),
            INVITED, Set.of(ACCEPTED, APPLIED, WITHDRAWN),
            ACCEPTED, Set.of(WITHDRAWN),
            WITHDRAWN, Set.of(APPLIED));

    public boolean canTransitionTo(ApplicationStatus target) {
        return ALLOWED.getOrDefault(this, Set.of()).contains(target);
    }
}
