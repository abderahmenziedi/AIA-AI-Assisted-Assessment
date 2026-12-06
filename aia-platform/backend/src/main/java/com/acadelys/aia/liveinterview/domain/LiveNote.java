package com.acadelys.aia.liveinterview.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.LocalDateTime;

/**
 * Structured interviewer notes during a live interview (P14 §11).
 *
 * <p>Notes are interviewer-private and can be associated with a specific
 * session step for context. They integrate with the P9 scoring engine
 * through the existing manual evaluation flow.</p>
 */
@Entity
@Table(name = "live_notes")
public class LiveNote {

    public static final int MAX_CONTENT_LENGTH = 10000;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "public_id", nullable = false, updatable = false, length = 26)
    private String publicId;

    @Column(name = "live_interview_id", nullable = false)
    private Long liveInterviewId;

    @Column(name = "step_id")
    private Long stepId;

    @Column(name = "author_user_id", nullable = false)
    private Long authorUserId;

    @Column(name = "content", nullable = false, columnDefinition = "TEXT")
    private String content;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    protected LiveNote() {
    }

    public static LiveNote create(String publicId, Long liveInterviewId, Long stepId,
            Long authorUserId, String content, LocalDateTime now) {
        LiveNote note = new LiveNote();
        note.publicId = publicId;
        note.liveInterviewId = liveInterviewId;
        note.stepId = stepId;
        note.authorUserId = authorUserId;
        note.content = truncate(content);
        note.createdAt = now;
        note.updatedAt = now;
        return note;
    }

    public void update(String content, LocalDateTime now) {
        this.content = truncate(content);
        this.updatedAt = now;
    }

    private static String truncate(String value) {
        if (value == null) {
            return "";
        }
        return value.length() <= MAX_CONTENT_LENGTH ? value : value.substring(0, MAX_CONTENT_LENGTH);
    }

    public Long getId() {
        return id;
    }

    public String getPublicId() {
        return publicId;
    }

    public Long getLiveInterviewId() {
        return liveInterviewId;
    }

    public Long getStepId() {
        return stepId;
    }

    public Long getAuthorUserId() {
        return authorUserId;
    }

    public String getContent() {
        return content;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public LocalDateTime getUpdatedAt() {
        return updatedAt;
    }
}
