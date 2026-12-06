package com.acadelys.aia.liveinterview.domain;

/**
 * Real-time presence status of a participant (P14 §5).
 */
public enum PresenceStatus {
    INVITED,
    JOINED,
    RECONNECTING,
    LEFT
}
