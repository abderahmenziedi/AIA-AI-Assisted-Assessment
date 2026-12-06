package com.acadelys.aia.execution.domain;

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
 * One code execution against one code/debug question of a running assessment
 * step (architecture doc §14). Each Run is a distinct immutable evidence
 * record — history is never overwritten, so the P9 scoring engine and the P10
 * recruiter review can always trace a score back to the exact execution.
 *
 * <p>The candidate source is NOT stored on this row: it lives in the answer
 * snapshot and, for the runner, in object storage under {@code sourceObjectKey}.
 * {@code sourceHash} lets a redelivered execution job be recognized as the same
 * work (idempotency). The sanitized structured result lands in
 * {@code compileResultJson} / {@code testResultJson}; raw source, hidden-test
 * bodies and secrets never touch this table or the audit log.</p>
 *
 * <p>Status transitions after enqueue are applied by conditional bulk updates
 * in {@code CodeRunRepository} (race-safe against redelivery), so the entity
 * stays a read-mostly snapshot.</p>
 */
@Entity
@Table(name = "code_runs")
public class CodeRun {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "public_id", nullable = false, updatable = false, length = 26)
    private String publicId;

    @Column(name = "org_id", nullable = false, updatable = false)
    private Long orgId;

    @Column(name = "session_id", nullable = false, updatable = false)
    private Long sessionId;

    @Column(name = "session_step_id", nullable = false, updatable = false)
    private Long sessionStepId;

    @Column(name = "question_id", nullable = false, updatable = false)
    private Long questionId;

    @Column(name = "question_version_id", nullable = false, updatable = false)
    private Long questionVersionId;

    @Column(name = "answer_id")
    private Long answerId;

    @Column(name = "language", nullable = false, updatable = false, length = 20)
    private String language;

    @Column(name = "source_object_key", nullable = false, updatable = false, length = 400)
    private String sourceObjectKey;

    @Column(name = "test_bundle_ref", length = 500)
    private String testBundleRef;

    @Column(name = "source_hash", nullable = false, updatable = false, length = 64)
    private String sourceHash;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 30)
    private CodeRunStatus status;

    @Column(name = "exit_class", length = 30)
    private String exitClass;

    @Column(name = "compile_result_json")
    private String compileResultJson;

    @Column(name = "test_result_json")
    private String testResultJson;

    @Column(name = "log_object_key", length = 400)
    private String logObjectKey;

    @Column(name = "duration_ms")
    private Integer durationMs;

    @Column(name = "memory_kb")
    private Integer memoryKb;

    @Column(name = "message", length = 500)
    private String message;

    @Column(name = "correlation_id", length = 64)
    private String correlationId;

    @Column(name = "attempt", nullable = false)
    private int attempt;

    @Version
    @Column(name = "optimistic_lock", nullable = false)
    private long optimisticLock;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    @Column(name = "started_at")
    private LocalDateTime startedAt;

    @Column(name = "completed_at")
    private LocalDateTime completedAt;

    protected CodeRun() {
    }

    /** Factory for a freshly-enqueued run (persisted as QUEUED). */
    public static CodeRun queue(String publicId, Long orgId, Long sessionId, Long sessionStepId,
            Long questionId, Long questionVersionId, Long answerId, String language,
            String sourceObjectKey, String testBundleRef, String sourceHash,
            String correlationId, LocalDateTime now) {
        CodeRun run = new CodeRun();
        run.publicId = publicId;
        run.orgId = orgId;
        run.sessionId = sessionId;
        run.sessionStepId = sessionStepId;
        run.questionId = questionId;
        run.questionVersionId = questionVersionId;
        run.answerId = answerId;
        run.language = language;
        run.sourceObjectKey = sourceObjectKey;
        run.testBundleRef = testBundleRef;
        run.sourceHash = sourceHash;
        run.correlationId = correlationId;
        run.status = CodeRunStatus.QUEUED;
        run.attempt = 0;
        run.createdAt = now;
        return run;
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

    public Long getSessionId() {
        return sessionId;
    }

    public Long getSessionStepId() {
        return sessionStepId;
    }

    public Long getQuestionId() {
        return questionId;
    }

    public Long getQuestionVersionId() {
        return questionVersionId;
    }

    public Long getAnswerId() {
        return answerId;
    }

    public String getLanguage() {
        return language;
    }

    public String getSourceObjectKey() {
        return sourceObjectKey;
    }

    public String getTestBundleRef() {
        return testBundleRef;
    }

    public String getSourceHash() {
        return sourceHash;
    }

    public CodeRunStatus getStatus() {
        return status;
    }

    public String getExitClass() {
        return exitClass;
    }

    public String getCompileResultJson() {
        return compileResultJson;
    }

    public String getTestResultJson() {
        return testResultJson;
    }

    public String getLogObjectKey() {
        return logObjectKey;
    }

    public Integer getDurationMs() {
        return durationMs;
    }

    public Integer getMemoryKb() {
        return memoryKb;
    }

    public String getMessage() {
        return message;
    }

    public String getCorrelationId() {
        return correlationId;
    }

    public int getAttempt() {
        return attempt;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public LocalDateTime getUpdatedAt() {
        return updatedAt;
    }

    public LocalDateTime getStartedAt() {
        return startedAt;
    }

    public LocalDateTime getCompletedAt() {
        return completedAt;
    }
}
