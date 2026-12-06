package com.acadelys.aia.job.domain;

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
 * One version of a pipeline's configuration. DRAFT versions are editable;
 * once PUBLISHED a version is frozen forever — future candidate sessions
 * pin these rows, so mutating one would silently rewrite what a candidate
 * was actually assessed with (architecture doc §11.6, deviation D4).
 */
@Entity
@Table(name = "pipeline_versions")
public class PipelineVersion {

    /** DRAFT → PUBLISHED (→ ARCHIVED, future); only DRAFT is editable. */
    public enum Status {
        DRAFT,
        PUBLISHED,
        ARCHIVED
    }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "pipeline_id", nullable = false, updatable = false)
    private Long pipelineId;

    @Column(name = "version_no", nullable = false, updatable = false)
    private int versionNo;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private Status status;

    @Column(name = "published_at")
    private LocalDateTime publishedAt;

    @Column(name = "published_by")
    private Long publishedBy;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    protected PipelineVersion() {
    }

    private PipelineVersion(Long pipelineId, int versionNo, LocalDateTime now) {
        this.pipelineId = pipelineId;
        this.versionNo = versionNo;
        this.status = Status.DRAFT;
        this.createdAt = now;
    }

    public static PipelineVersion draft(Long pipelineId, int versionNo, LocalDateTime now) {
        return new PipelineVersion(pipelineId, versionNo, now);
    }

    /** Guard used by every editing path: only drafts may change. */
    public void requireDraft() {
        if (status != Status.DRAFT) {
            throw new ApiException(HttpStatus.CONFLICT, ErrorCodes.VERSION_IMMUTABLE,
                    "Pipeline version " + versionNo + " is " + status
                            + " and immutable. Edit the draft version instead.");
        }
    }

    /** Publishes this draft; from now on the version is immutable. */
    public void publish(Long publisherUserId, LocalDateTime now) {
        requireDraft();
        this.status = Status.PUBLISHED;
        this.publishedAt = now;
        this.publishedBy = publisherUserId;
    }

    public boolean isDraft() {
        return status == Status.DRAFT;
    }

    public Long getId() {
        return id;
    }

    public Long getPipelineId() {
        return pipelineId;
    }

    public int getVersionNo() {
        return versionNo;
    }

    public Status getStatus() {
        return status;
    }

    public LocalDateTime getPublishedAt() {
        return publishedAt;
    }

    public Long getPublishedBy() {
        return publishedBy;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }
}
