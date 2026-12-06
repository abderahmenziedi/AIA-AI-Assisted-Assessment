package com.acadelys.aia.liveinterview.domain;

import java.util.Set;

/**
 * Server-authoritative live-interview lifecycle (P14 §2).
 *
 * <p>Only the transitions declared here are allowed. Any attempt to
 * move to another status raises an {@link IllegalStateException} at the
 * service layer.</p>
 */
public enum LiveInterviewStatus {

    SCHEDULED,
    LOBBY,
    LIVE,
    PAUSED,
    COMPLETED,
    CANCELLED,
    EXPIRED;

    public boolean canTransitionTo(LiveInterviewStatus target) {
        return switch (this) {
            case SCHEDULED -> Set.of(LOBBY, CANCELLED, EXPIRED).contains(target);
            case LOBBY -> Set.of(LIVE, CANCELLED, EXPIRED).contains(target);
            case LIVE -> Set.of(PAUSED, COMPLETED, CANCELLED, EXPIRED).contains(target);
            case PAUSED -> Set.of(LIVE, COMPLETED, CANCELLED, EXPIRED).contains(target);
            case COMPLETED, CANCELLED, EXPIRED -> false;
        };
    }

    public boolean isTerminal() {
        return this == COMPLETED || this == CANCELLED || this == EXPIRED;
    }

    public boolean isActive() {
        return this == LOBBY || this == LIVE || this == PAUSED;
    }
}
