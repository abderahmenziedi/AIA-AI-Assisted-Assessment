package com.acadelys.aia.session.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.LocalDateTime;

/**
 * Immutable runtime snapshot of one pipeline step for one session
 * (architecture doc §13). The copied columns (order, type, title,
 * duration, config) plus the frozen question resolution
 * ({@code questionRefsJson}: exact question version ids, POOL draws made
 * once at session creation) guarantee that later pipeline or question
 * edits can never change what a candidate sees mid-assessment.
 *
 * <p>{@code questionRefsJson} contains internal database ids and is never
 * serialized into any API response.</p>
 */
@Entity
@Table(name = "session_steps")
public class SessionStep {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "session_id", nullable = false, updatable = false)
    private Long sessionId;

    /** Provenance link to the snapshotted pipeline_version_steps row. */
    @Column(name = "pipeline_step_id", nullable = false, updatable = false)
    private Long pipelineStepId;

    /** 1-based position; also the step's public identifier inside a session. */
    @Column(name = "step_order", nullable = false, updatable = false)
    private int stepOrder;

    @Column(name = "type", nullable = false, updatable = false, length = 30)
    private String type;

    @Column(name = "title", nullable = false, updatable = false, length = 120)
    private String title;

    @Column(name = "duration_sec", updatable = false)
    private Integer durationSec;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private SessionStepStatus status;

    @Column(name = "started_at")
    private LocalDateTime startedAt;

    @Column(name = "expires_at")
    private LocalDateTime expiresAt;

    @Column(name = "completed_at")
    private LocalDateTime completedAt;

    @Column(name = "config_json", updatable = false)
    private String configJson;

    @Column(name = "question_refs_json", updatable = false)
    private String questionRefsJson;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    protected SessionStep() {
    }

    @SuppressWarnings("checkstyle:ParameterNumber")
    public static SessionStep snapshot(Long sessionId, Long pipelineStepId, int stepOrder,
            String type, String title, Integer durationSec, String configJson,
            String questionRefsJson, LocalDateTime now) {
        SessionStep step = new SessionStep();
        step.sessionId = sessionId;
        step.pipelineStepId = pipelineStepId;
        step.stepOrder = stepOrder;
        step.type = type;
        step.title = title;
        step.durationSec = durationSec;
        step.status = SessionStepStatus.LOCKED;
        step.configJson = configJson;
        step.questionRefsJson = questionRefsJson;
        step.createdAt = now;
        return step;
    }

    // State transitions run as conditional bulk updates in
    // SessionStepRepository (§55 race safety) — the entity stays a
    // read-mostly snapshot after creation.

    /** Whether the step deadline has passed while the step was running. */
    public boolean isDeadlinePassed(LocalDateTime now) {
        return status == SessionStepStatus.IN_PROGRESS
                && expiresAt != null && !expiresAt.isAfter(now);
    }

    public Long getId() {
        return id;
    }

    public Long getSessionId() {
        return sessionId;
    }

    public Long getPipelineStepId() {
        return pipelineStepId;
    }

    public int getStepOrder() {
        return stepOrder;
    }

    public String getType() {
        return type;
    }

    public String getTitle() {
        return title;
    }

    public Integer getDurationSec() {
        return durationSec;
    }

    public SessionStepStatus getStatus() {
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

    public String getConfigJson() {
        return configJson;
    }

    public String getQuestionRefsJson() {
        return questionRefsJson;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public LocalDateTime getUpdatedAt() {
        return updatedAt;
    }
}
