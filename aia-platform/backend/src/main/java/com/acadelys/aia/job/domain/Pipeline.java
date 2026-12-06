package com.acadelys.aia.job.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.LocalDateTime;

/**
 * Pipeline head — the mutable pointer of the head/version pattern
 * (architecture doc §11.6). The head only knows which version is active;
 * the configuration itself lives in immutable {@link PipelineVersion} rows.
 *
 * <p>{@code @Version} optimistic locking serializes concurrent activations:
 * two recruiters activating different versions at the same time cannot both
 * win — the second commit fails and is surfaced as a 409.</p>
 */
@Entity
@Table(name = "pipelines")
public class Pipeline {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "public_id", nullable = false, updatable = false, length = 26)
    private String publicId;

    @Column(name = "org_id", nullable = false, updatable = false)
    private Long orgId;

    @Column(name = "job_id", nullable = false, updatable = false)
    private Long jobId;

    @Column(name = "name", nullable = false, length = 160)
    private String name;

    @Column(name = "active_version_id")
    private Long activeVersionId;

    @Version
    @Column(name = "optimistic_lock", nullable = false)
    private int optimisticLock;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    protected Pipeline() {
    }

    private Pipeline(String publicId, Long orgId, Long jobId, String name, LocalDateTime now) {
        this.publicId = publicId;
        this.orgId = orgId;
        this.jobId = jobId;
        this.name = name;
        this.createdAt = now;
    }

    public static Pipeline create(String publicId, Long orgId, Long jobId, String name, LocalDateTime now) {
        return new Pipeline(publicId, orgId, jobId, name, now);
    }

    public void rename(String newName, LocalDateTime now) {
        this.name = newName;
        this.updatedAt = now;
    }

    /** Moves the head pointer to a newly published version. */
    public void pointActiveVersionTo(Long versionId, LocalDateTime now) {
        this.activeVersionId = versionId;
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

    public String getName() {
        return name;
    }

    public Long getActiveVersionId() {
        return activeVersionId;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public LocalDateTime getUpdatedAt() {
        return updatedAt;
    }
}
