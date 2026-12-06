package com.acadelys.aia.candidate.domain;

import com.acadelys.aia.common.error.ApiException;
import com.acadelys.aia.common.error.ErrorCodes;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.LocalDateTime;
import org.springframework.http.HttpStatus;

/**
 * Application — one candidate applying to one job (org-scoped bridge).
 * UNIQUE(job_id, candidate_id) at the database level: this phase reuses an
 * existing application instead of allowing historical re-application.
 * Lifecycle rules are enforced here (see {@link ApplicationStatus}), never
 * in controllers.
 */
@Entity
@Table(name = "applications")
public class Application {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "public_id", nullable = false, updatable = false, length = 26)
    private String publicId;

    @Column(name = "org_id", nullable = false, updatable = false)
    private Long orgId;

    @Column(name = "job_id", nullable = false, updatable = false)
    private Long jobId;

    @Column(name = "candidate_id", nullable = false, updatable = false)
    private Long candidateId;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private ApplicationStatus status;

    @Enumerated(EnumType.STRING)
    @Column(name = "source", nullable = false, updatable = false, length = 30)
    private ApplicationSource source;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    protected Application() {
    }

    public static Application create(String publicId, Long orgId, Long jobId, Long candidateId,
            ApplicationSource source, LocalDateTime now) {
        Application application = new Application();
        application.publicId = publicId;
        application.orgId = orgId;
        application.jobId = jobId;
        application.candidateId = candidateId;
        application.status = ApplicationStatus.APPLIED;
        application.source = source;
        application.createdAt = now;
        return application;
    }

    /** Applies a controlled status transition (see {@link ApplicationStatus}). */
    public void transitionTo(ApplicationStatus target, LocalDateTime now) {
        if (!status.canTransitionTo(target)) {
            throw new ApiException(HttpStatus.CONFLICT, ErrorCodes.INVALID_STATUS_TRANSITION,
                    "An application in status " + status + " cannot move to " + target + ".");
        }
        this.status = target;
        this.updatedAt = now;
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

    public Long getJobId() {
        return jobId;
    }

    public Long getCandidateId() {
        return candidateId;
    }

    public ApplicationStatus getStatus() {
        return status;
    }

    public ApplicationSource getSource() {
        return source;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public LocalDateTime getUpdatedAt() {
        return updatedAt;
    }
}
