package com.acadelys.aia.liveinterview.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Duration;
import java.time.LocalDateTime;

/**
 * A live technical interview session (P14 §3).
 *
 * <p>Pinned to a candidate {@code application_id} and optionally attached
 * to the existing P7 {@code session_id} so answers, code and evidence
 * flow through the standard scoring pipeline (P9) and workspace (P10).</p>
 *
 * <p>The server is the sole authority for the {@link LiveInterviewStatus}
 * lifecycle, the timer and step transitions. Client timestamps are never
 * trusted.</p>
 */
@Entity
@Table(name = "live_interviews")
public class LiveInterview {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "public_id", nullable = false, updatable = false, length = 26)
    private String publicId;

    @Column(name = "org_id", nullable = false, updatable = false)
    private Long orgId;

    @Column(name = "application_id", nullable = false, updatable = false)
    private Long applicationId;

    @Column(name = "session_id")
    private Long sessionId;

    @Column(name = "created_by_user_id", nullable = false, updatable = false)
    private Long createdByUserId;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private LiveInterviewStatus status;

    @Column(name = "scheduled_at")
    private LocalDateTime scheduledAt;

    @Column(name = "started_at")
    private LocalDateTime startedAt;

    @Column(name = "paused_at")
    private LocalDateTime pausedAt;

    @Column(name = "total_paused_ms", nullable = false)
    private long totalPausedMs;

    @Column(name = "ended_at")
    private LocalDateTime endedAt;

    @Column(name = "duration_minutes", nullable = false)
    private int durationMinutes;

    @Column(name = "current_step_id")
    private Long currentStepId;

    /** SHA-256 of the candidate's room link token; the raw token is never stored. */
    @Column(name = "room_link_hash", length = 64)
    private String roomLinkHash;

    @Column(name = "room_link_expires_at")
    private LocalDateTime roomLinkExpiresAt;

    @Version
    @Column(name = "optimistic_lock", nullable = false)
    private long optimisticLock;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    protected LiveInterview() {
    }

    public static LiveInterview create(String publicId, Long orgId, Long applicationId, Long sessionId,
            Long createdByUserId, LocalDateTime scheduledAt, int durationMinutes, LocalDateTime now) {
        LiveInterview interview = new LiveInterview();
        interview.publicId = publicId;
        interview.orgId = orgId;
        interview.applicationId = applicationId;
        interview.sessionId = sessionId;
        interview.createdByUserId = createdByUserId;
        interview.status = LiveInterviewStatus.SCHEDULED;
        interview.scheduledAt = scheduledAt;
        interview.durationMinutes = durationMinutes;
        interview.createdAt = now;
        interview.updatedAt = now;
        return interview;
    }

    /** Stores the hash of the candidate's room link and the instant it stops working. */
    public void attachRoomLink(String tokenHash, LocalDateTime expiresAt) {
        this.roomLinkHash = tokenHash;
        this.roomLinkExpiresAt = expiresAt;
    }

    public String getRoomLinkHash() {
        return roomLinkHash;
    }

    public LocalDateTime getRoomLinkExpiresAt() {
        return roomLinkExpiresAt;
    }

    public void transitionTo(LiveInterviewStatus target, LocalDateTime now) {
        if (!status.canTransitionTo(target)) {
            throw new IllegalStateException(
                    "Illegal live-interview transition: " + status + " -> " + target);
        }
        this.status = target;
        this.updatedAt = now;
        switch (target) {
            case LIVE -> {
                if (startedAt == null) {
                    this.startedAt = now;
                } else if (pausedAt != null) {
                    // resume: accumulate the paused window
                    this.totalPausedMs += Duration.between(pausedAt, now).toMillis();
                    this.pausedAt = null;
                }
            }
            case PAUSED -> this.pausedAt = now;
            case COMPLETED, CANCELLED, EXPIRED -> this.endedAt = now;
            default -> { /* no side-effects */ }
        }
    }

    public void setCurrentStepId(Long currentStepId, LocalDateTime now) {
        this.currentStepId = currentStepId;
        this.updatedAt = now;
    }

    /**
     * Effective elapsed time (milliseconds) excluding paused windows.
     * Used by the server-authoritative timer synchronization frame.
     */
    public long elapsedMillis(LocalDateTime now) {
        if (startedAt == null) {
            return 0L;
        }
        LocalDateTime endReference = status == LiveInterviewStatus.PAUSED && pausedAt != null
                ? pausedAt
                : (endedAt != null ? endedAt : now);
        long raw = Duration.between(startedAt, endReference).toMillis();
        return Math.max(0L, raw - totalPausedMs);
    }

    public long remainingMillis(LocalDateTime now) {
        long total = (long) durationMinutes * 60_000L;
        return Math.max(0L, total - elapsedMillis(now));
    }

    public Long getId() {
        return id;
    }

    public String getPublicId() {
        return publicId;
    }

    public Long getOrgId() {
        return orgId;
    }

    public Long getApplicationId() {
        return applicationId;
    }

    public Long getSessionId() {
        return sessionId;
    }

    public Long getCreatedByUserId() {
        return createdByUserId;
    }

    public LiveInterviewStatus getStatus() {
        return status;
    }

    public LocalDateTime getScheduledAt() {
        return scheduledAt;
    }

    public LocalDateTime getStartedAt() {
        return startedAt;
    }

    public LocalDateTime getPausedAt() {
        return pausedAt;
    }

    public long getTotalPausedMs() {
        return totalPausedMs;
    }

    public LocalDateTime getEndedAt() {
        return endedAt;
    }

    public int getDurationMinutes() {
        return durationMinutes;
    }

    public Long getCurrentStepId() {
        return currentStepId;
    }

    public long getOptimisticLock() {
        return optimisticLock;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public LocalDateTime getUpdatedAt() {
        return updatedAt;
    }
}
