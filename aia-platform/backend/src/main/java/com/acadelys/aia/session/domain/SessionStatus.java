package com.acadelys.aia.session.domain;

/**
 * Assessment session lifecycle (architecture doc §13). Smallest state
 * machine compatible with the runtime: READY (created at invitation
 * acceptance, timer not running) → IN_PROGRESS (candidate pressed start)
 * → COMPLETED (last step finished), with terminal EXPIRED when the
 * server-side session deadline passes before completion. ABANDONED is a
 * deliberate non-state for now: it needs an inactivity sweep policy that
 * belongs to a future operations phase, and EXPIRED already terminates
 * every session eventually.
 */
public enum SessionStatus {

    READY,
    IN_PROGRESS,
    COMPLETED,
    EXPIRED;

    /** States in which the candidate can still interact with the runtime. */
    public boolean isLive() {
        return this == READY || this == IN_PROGRESS;
    }

    public boolean isTerminal() {
        return this == COMPLETED || this == EXPIRED;
    }
}
