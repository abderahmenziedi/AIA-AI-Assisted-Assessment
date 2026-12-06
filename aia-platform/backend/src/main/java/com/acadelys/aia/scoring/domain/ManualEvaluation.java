package com.acadelys.aia.scoring.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * A reviewer's rubric evaluation of one question the engine cannot score
 * deterministically (SYSTEM_DESIGN, unmatched QROC, unrunnable code). Kept
 * SEPARATE from automatic results (§25): the engine consumes this record as
 * evidence during (re)calculation, it never mutates a score result. One row
 * per (session, question); re-saving updates it and is audited every time.
 */
@Entity
@Table(name = "manual_evaluations")
public class ManualEvaluation {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "public_id", nullable = false, updatable = false, length = 26)
    private String publicId;

    @Column(name = "org_id", nullable = false, updatable = false)
    private Long orgId;

    @Column(name = "session_id", nullable = false, updatable = false)
    private Long sessionId;

    @Column(name = "question_id", nullable = false, updatable = false)
    private Long questionId;

    @Column(name = "question_version_id", nullable = false, updatable = false)
    private Long questionVersionId;

    @Column(name = "rubric_json", nullable = false)
    private String rubricJson;

    @Column(name = "raw_score", nullable = false, precision = 8, scale = 2)
    private BigDecimal rawScore;

    @Column(name = "max_score", nullable = false, precision = 8, scale = 2)
    private BigDecimal maxScore;

    @Column(name = "percent", nullable = false, precision = 5, scale = 2)
    private BigDecimal percent;

    @Column(name = "overall_note")
    private String overallNote;

    @Column(name = "reviewer_user_id", nullable = false)
    private Long reviewerUserId;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    protected ManualEvaluation() {
    }

    @SuppressWarnings("checkstyle:ParameterNumber")
    public static ManualEvaluation create(String publicId, Long orgId, Long sessionId,
            Long questionId, Long questionVersionId, String rubricJson, BigDecimal rawScore,
            BigDecimal maxScore, BigDecimal percent, String overallNote, Long reviewerUserId,
            LocalDateTime now) {
        ManualEvaluation evaluation = new ManualEvaluation();
        evaluation.publicId = publicId;
        evaluation.orgId = orgId;
        evaluation.sessionId = sessionId;
        evaluation.questionId = questionId;
        evaluation.questionVersionId = questionVersionId;
        evaluation.rubricJson = rubricJson;
        evaluation.rawScore = rawScore;
        evaluation.maxScore = maxScore;
        evaluation.percent = percent;
        evaluation.overallNote = overallNote;
        evaluation.reviewerUserId = reviewerUserId;
        evaluation.createdAt = now;
        return evaluation;
    }

    /** Replaces the rubric scores — every save is audited by the caller. */
    public void update(String newRubricJson, BigDecimal newRawScore, BigDecimal newMaxScore,
            BigDecimal newPercent, String newOverallNote, Long newReviewerUserId,
            LocalDateTime now) {
        this.rubricJson = newRubricJson;
        this.rawScore = newRawScore;
        this.maxScore = newMaxScore;
        this.percent = newPercent;
        this.overallNote = newOverallNote;
        this.reviewerUserId = newReviewerUserId;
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

    public Long getSessionId() {
        return sessionId;
    }

    public Long getQuestionId() {
        return questionId;
    }

    public Long getQuestionVersionId() {
        return questionVersionId;
    }

    public String getRubricJson() {
        return rubricJson;
    }

    public BigDecimal getRawScore() {
        return rawScore;
    }

    public BigDecimal getMaxScore() {
        return maxScore;
    }

    public BigDecimal getPercent() {
        return percent;
    }

    public String getOverallNote() {
        return overallNote;
    }

    public Long getReviewerUserId() {
        return reviewerUserId;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public LocalDateTime getUpdatedAt() {
        return updatedAt;
    }
}
