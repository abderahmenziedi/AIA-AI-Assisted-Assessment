package com.acadelys.aia.session.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.LocalDateTime;

/**
 * One assessment run for one application (architecture doc §13). Exactly
 * one session per application (DB unique constraint) — re-attempts are a
 * future product decision, never a silent behavior.
 *
 * <p>Reproducibility: the session pins the immutable
 * {@code pipeline_versions} row it was created from; the runtime content
 * itself lives in the {@link SessionStep} snapshot rows, so recruiter
 * edits (which only ever create NEW pipeline versions) can never alter a
 * running assessment.</p>
 *
 * <p>The backend is the only timer authority: {@code expiresAt} is
 * computed from server time at start, and every mutation re-checks it.
 * There is no session token column — the candidate credential is the
 * consumed P6 invitation token, resolved by hash.</p>
 */
@Entity
@Table(name = "sessions")
public class AssessmentSession {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "public_id", nullable = false, updatable = false, length = 26)
    private String publicId;

    @Column(name = "org_id", nullable = false, updatable = false)
    private Long orgId;

    @Column(name = "application_id", nullable = false, updatable = false)
    private Long applicationId;

    @Column(name = "invitation_id", nullable = false, updatable = false)
    private Long invitationId;

    /** Exact immutable pipeline version this session was created from. */
    @Column(name = "pipeline_version_id", nullable = false, updatable = false)
    private Long pipelineVersionId;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private SessionStatus status;

    @Column(name = "started_at")
    private LocalDateTime startedAt;

    @Column(name = "expires_at")
    private LocalDateTime expiresAt;

    @Column(name = "completed_at")
    private LocalDateTime completedAt;

    @Column(name = "last_activity_at")
    private LocalDateTime lastActivityAt;

    @Version
    @Column(name = "optimistic_lock", nullable = false)
    private long optimisticLock;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    protected AssessmentSession() {
    }

    public static AssessmentSession create(String publicId, Long orgId, Long applicationId,
            Long invitationId, Long pipelineVersionId, LocalDateTime now) {
        AssessmentSession session = new AssessmentSession();
        session.publicId = publicId;
        session.orgId = orgId;
        session.applicationId = applicationId;
        session.invitationId = invitationId;
        session.pipelineVersionId = pipelineVersionId;
        session.status = SessionStatus.READY;
        session.createdAt = now;
        return session;
    }

    // State transitions run as conditional bulk updates in
    // AssessmentSessionRepository (§55 race safety) — the entity stays a
    // read-mostly snapshot after creation.

    /** Whether the session deadline has passed while the session was live. */
    public boolean isDeadlinePassed(LocalDateTime now) {
        return status.isLive() && expiresAt != null && !expiresAt.isAfter(now);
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

    public Long getInvitationId() {
        return invitationId;
    }

    public Long getPipelineVersionId() {
        return pipelineVersionId;
    }

    public SessionStatus getStatus() {
        return status;
    }

    public LocalDateTime getStartedAt() {
        return startedAt;
    }

    public LocalDateTime getExpiresAt() {
        return expiresAt;
    }

    public LocalDateTime getCompletedAt() {
        return completedAt;
    }

    public LocalDateTime getLastActivityAt() {
        return lastActivityAt;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public LocalDateTime getUpdatedAt() {
        return updatedAt;
    }
}
