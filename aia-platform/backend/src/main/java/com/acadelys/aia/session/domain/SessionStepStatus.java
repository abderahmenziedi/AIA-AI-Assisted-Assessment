package com.acadelys.aia.session.domain;

/**
 * Runtime lifecycle of one snapshotted step. Strict sequential
 * progression (architecture doc §13): every step starts LOCKED; exactly
 * one step at a time is AVAILABLE (reachable, timer not running) or
 * IN_PROGRESS (entered, server-side timer running when the step is
 * timed). COMPLETED is reached by submission, EXPIRED when the step
 * deadline passes first — both freeze the step's answers forever.
 */
public enum SessionStepStatus {

    LOCKED,
    AVAILABLE,
    IN_PROGRESS,
    COMPLETED,
    EXPIRED;

    public boolean isTerminal() {
        return this == COMPLETED || this == EXPIRED;
    }
}
