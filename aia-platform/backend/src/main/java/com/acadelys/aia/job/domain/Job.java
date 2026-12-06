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
 * Job posting — tenant-owned aggregate root of the hiring flow
 * (architecture doc §7.2). All lifecycle rules are enforced here, never in
 * controllers: status transitions follow {@link JobStatus}, and an archived
 * job is read-only until restored.
 */
@Entity
@Table(name = "jobs")
public class Job {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "public_id", nullable = false, updatable = false, length = 26)
    private String publicId;

    @Column(name = "org_id", nullable = false, updatable = false)
    private Long orgId;

    @Column(name = "title", nullable = false, length = 160)
    private String title;

    @Column(name = "description")
    private String description;

    @Enumerated(EnumType.STRING)
    @Column(name = "seniority_level", length = 20)
    private SeniorityLevel seniorityLevel;

    @Column(name = "location", length = 160)
    private String location;

    /** JSON array of technology tags (architecture doc §11.2 stack_json). */
    @Column(name = "stack_json")
    private String stackJson;

    /** Optional JSON document {min,max,currency,period} (§11.2). */
    @Column(name = "salary_range_json")
    private String salaryRangeJson;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private JobStatus status;

    @Column(name = "created_by", nullable = false, updatable = false)
    private Long createdBy;

    @Column(name = "archived_at")
    private LocalDateTime archivedAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    protected Job() {
    }

    private Job(String publicId, Long orgId, String title, Long createdBy, LocalDateTime now) {
        this.publicId = publicId;
        this.orgId = orgId;
        this.title = title;
        this.status = JobStatus.DRAFT;
        this.createdBy = createdBy;
        this.createdAt = now;
    }

    /** Creates a new job in DRAFT for the given organization. */
    public static Job create(String publicId, Long orgId, String title, String description,
            SeniorityLevel seniorityLevel, String location, String stackJson, String salaryRangeJson,
            Long createdBy, LocalDateTime now) {
        Job job = new Job(publicId, orgId, title, createdBy, now);
        job.description = description;
        job.seniorityLevel = seniorityLevel;
        job.location = location;
        job.stackJson = stackJson;
        job.salaryRangeJson = salaryRangeJson;
        return job;
    }

    /** Updates editable content fields. Rejected while archived. */
    public void updateContent(String newTitle, String newDescription, SeniorityLevel newSeniority,
            String newLocation, String newStackJson, String newSalaryRangeJson, LocalDateTime now) {
        requireNotArchived();
        this.title = newTitle;
        this.description = newDescription;
        this.seniorityLevel = newSeniority;
        this.location = newLocation;
        this.stackJson = newStackJson;
        this.salaryRangeJson = newSalaryRangeJson;
        this.updatedAt = now;
    }

    /** Applies a controlled status transition (see {@link JobStatus}). */
    public void transitionTo(JobStatus target, LocalDateTime now) {
        requireNotArchived();
        if (!status.canTransitionTo(target)) {
            throw new ApiException(HttpStatus.CONFLICT, ErrorCodes.INVALID_STATUS_TRANSITION,
                    "A job in status " + status + " cannot move to " + target + ".");
        }
        this.status = target;
        this.updatedAt = now;
    }

    /**
     * Archives the job (read-only, hidden from default lists). Only allowed
     * from DRAFT or CLOSED so an open role is always closed deliberately
     * before disappearing from the board.
     */
    public void archive(LocalDateTime now) {
        requireNotArchived();
        if (status != JobStatus.DRAFT && status != JobStatus.CLOSED) {
            throw new ApiException(HttpStatus.CONFLICT, ErrorCodes.INVALID_STATUS_TRANSITION,
                    "Only DRAFT or CLOSED jobs can be archived. Close the job first.");
        }
        this.archivedAt = now;
        this.updatedAt = now;
    }

    /** Restores an archived job; it resumes in its pre-archive status. */
    public void restore(LocalDateTime now) {
        if (archivedAt == null) {
            throw new ApiException(HttpStatus.CONFLICT, ErrorCodes.CONFLICT, "The job is not archived.");
        }
        this.archivedAt = null;
        this.updatedAt = now;
    }

    /** Guard shared by every mutating operation. */
    public void requireNotArchived() {
        if (archivedAt != null) {
            throw new ApiException(HttpStatus.CONFLICT, ErrorCodes.JOB_ARCHIVED,
                    "The job is archived and read-only. Restore it first.");
        }
    }

    public boolean isArchived() {
        return archivedAt != null;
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

    public String getTitle() {
        return title;
    }

    public String getDescription() {
        return description;
    }

    public SeniorityLevel getSeniorityLevel() {
        return seniorityLevel;
    }

    public String getLocation() {
        return location;
    }

    public String getStackJson() {
        return stackJson;
    }

    public String getSalaryRangeJson() {
        return salaryRangeJson;
    }

    public JobStatus getStatus() {
        return status;
    }

    public Long getCreatedBy() {
        return createdBy;
    }

    public LocalDateTime getArchivedAt() {
        return archivedAt;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public LocalDateTime getUpdatedAt() {
        return updatedAt;
    }
}
