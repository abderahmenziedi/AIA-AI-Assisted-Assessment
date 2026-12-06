package com.acadelys.aia.liveinterview.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.LocalDateTime;

/**
 * The shared code document of a live interview (B1).
 *
 * <p>One row per interview. {@code content} is the server-authoritative text
 * state; {@code opSequence} is incremented on every applied edit so that
 * reconnecting clients can replay the op tail after a snapshot read. Edits
 * are applied serially per interview by {@code LiveEditorService}.</p>
 */
@Entity
@Table(name = "live_interview_documents")
public class LiveInterviewDocument {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "live_interview_id", nullable = false, unique = true)
    private Long liveInterviewId;

    @Column(name = "content", nullable = false, columnDefinition = "TEXT")
    private String content;

    @Column(name = "op_sequence", nullable = false)
    private long opSequence;

    @Column(name = "updated_by")
    private Long updatedBy;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    protected LiveInterviewDocument() {
    }

    public static LiveInterviewDocument create(Long liveInterviewId, LocalDateTime now) {
        LiveInterviewDocument document = new LiveInterviewDocument();
        document.liveInterviewId = liveInterviewId;
        document.content = "";
        document.opSequence = 0;
        document.updatedAt = now;
        return document;
    }

    public Long getId() {
        return id;
    }

    public Long getLiveInterviewId() {
        return liveInterviewId;
    }

    public String getContent() {
        return content;
    }

    public long getOpSequence() {
        return opSequence;
    }

    public Long getUpdatedBy() {
        return updatedBy;
    }

    public LocalDateTime getUpdatedAt() {
        return updatedAt;
    }

    /** Applies an index-bounded edit and bumps the sequence. */
    public void apply(int from, int to, String insert, Long editorUserId, LocalDateTime now) {
        this.content = new StringBuilder(this.content).replace(from, to, insert).toString();
        this.opSequence += 1;
        this.updatedBy = editorUserId;
        this.updatedAt = now;
    }
}