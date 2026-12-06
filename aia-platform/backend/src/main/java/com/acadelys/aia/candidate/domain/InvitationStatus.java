package com.acadelys.aia.candidate.domain;

import java.util.Set;

/**
 * Invitation state machine (architecture doc §12):
 * {@code PENDING → SENT → OPENED → CONSUMED}, terminal {@code EXPIRED} and
 * {@code REVOKED}. Consumption is single-use and atomic (conditional
 * update); expiration is enforced on every read/accept, not only by status.
 */
public enum InvitationStatus {

    /** Created, delivery not yet dispatched. */
    PENDING,
    /** Dispatched through the notification port; link is live. */
    SENT,
    /** The candidate opened the invitation page at least once. */
    OPENED,
    /** Accepted — the single use of the token has been consumed. */
    CONSUMED,
    /** Deadline passed before consumption. Terminal. */
    EXPIRED,
    /** Withdrawn by a recruiter (or superseded by a resend). Terminal. */
    REVOKED;

    private static final Set<InvitationStatus> ACTIVE = Set.of(PENDING, SENT, OPENED);

    /** Whether the token could still be used (ignoring the expiry clock). */
    public boolean isActive() {
        return ACTIVE.contains(this);
    }
}
