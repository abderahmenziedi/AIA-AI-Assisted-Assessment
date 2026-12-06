package com.acadelys.aia.workspace.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.LocalDateTime;

/**
 * Internal recruiter note on one application (P10 §16). Recruiter-only
 * material — never serialized into any candidate-facing response. A note
 * is a signed statement: only its author may edit or delete it.
 */
@Entity
@Table(name = "application_notes")
public class ApplicationNote {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "public_id", nullable = false, updatable = false, length = 26)
    private String publicId;

    @Column(name = "org_id", nullable = false, updatable = false)
    private Long orgId;

    @Column(name = "application_id", nullable = false, updatable = false)
    private Long applicationId;

    @Column(name = "author_user_id", nullable = false, updatable = false)
    private Long authorUserId;

    @Column(name = "body", nullable = false, length = 4000)
    private String body;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    protected ApplicationNote() {
    }

    public static ApplicationNote create(String publicId, Long orgId, Long applicationId,
            Long authorUserId, String body, LocalDateTime now) {
        ApplicationNote note = new ApplicationNote();
        note.publicId = publicId;
        note.orgId = orgId;
        note.applicationId = applicationId;
        note.authorUserId = authorUserId;
        note.body = body;
        note.createdAt = now;
        return note;
    }

    /** Replaces the body (author-only rule enforced by the service). */
    public void edit(String newBody, LocalDateTime now) {
        this.body = newBody;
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

    public Long getApplicationId() {
        return applicationId;
    }

    public Long getAuthorUserId() {
        return authorUserId;
    }

    public String getBody() {
        return body;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public LocalDateTime getUpdatedAt() {
        return updatedAt;
    }
}
