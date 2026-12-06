package com.acadelys.aia.session.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.LocalDateTime;

/**
 * The single current answer of one question inside one session step
 * (architecture doc §13). Autosave is an idempotent UPSERT on the unique
 * (step, question) key: saves update the payload in place and bump
 * {@code versionNo} (returned to the client as the server version) — no
 * duplicate rows, no history table in this phase.
 *
 * <p>Evidence integrity: {@code questionVersionId} pins the exact
 * immutable content the candidate answered; {@code submittedAt} freezes
 * the row when the step is submitted or expires. Payloads are never
 * audit-logged.</p>
 */
@Entity
@Table(name = "answers")
public class Answer {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "session_step_id", nullable = false, updatable = false)
    private Long sessionStepId;

    @Column(name = "question_id", nullable = false, updatable = false)
    private Long questionId;

    /** Exact immutable question version presented to the candidate. */
    @Column(name = "question_version_id", nullable = false, updatable = false)
    private Long questionVersionId;

    @Column(name = "question_version_no", nullable = false, updatable = false)
    private int questionVersionNo;

    /** Mirrors the question type (QCM, QROC, CODE, DEBUG, SYSTEM_DESIGN). */
    @Column(name = "answer_type", nullable = false, updatable = false, length = 20)
    private String answerType;

    @Column(name = "payload_json")
    private String payloadJson;

    /** Save counter — the server version echoed back to the client. */
    @Column(name = "version_no", nullable = false)
    private int versionNo;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    @Column(name = "submitted_at")
    private LocalDateTime submittedAt;

    protected Answer() {
    }

    public static Answer create(Long sessionStepId, Long questionId, Long questionVersionId,
            int questionVersionNo, String answerType, String payloadJson, LocalDateTime now) {
        Answer answer = new Answer();
        answer.sessionStepId = sessionStepId;
        answer.questionId = questionId;
        answer.questionVersionId = questionVersionId;
        answer.questionVersionNo = questionVersionNo;
        answer.answerType = answerType;
        answer.payloadJson = payloadJson;
        answer.versionNo = 1;
        answer.createdAt = now;
        return answer;
    }

    /** Idempotent autosave: replace the payload, bump the server version. */
    public void savePayload(String payloadJson, LocalDateTime now) {
        this.payloadJson = payloadJson;
        this.versionNo++;
        this.updatedAt = now;
    }

    /** Step submitted or expired: the answer becomes immutable evidence. */
    public void freeze(LocalDateTime now) {
        if (this.submittedAt == null) {
            this.submittedAt = now;
            this.updatedAt = now;
        }
    }

    public boolean isFrozen() {
        return submittedAt != null;
    }

    public Long getId() {
        return id;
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

    public int getQuestionVersionNo() {
        return questionVersionNo;
    }

    public String getAnswerType() {
        return answerType;
    }

    public String getPayloadJson() {
        return payloadJson;
    }

    public int getVersionNo() {
        return versionNo;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public LocalDateTime getUpdatedAt() {
        return updatedAt;
    }

    public LocalDateTime getSubmittedAt() {
        return submittedAt;
    }
}
