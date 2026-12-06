package com.acadelys.aia.scoring.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;

/**
 * Per-question outcome of one calculation — immutable like its parent
 * result. {@code detailJson} is the rule-specific explanation (selection vs
 * key, test counts, rubric breakdown): recruiter-facing material that never
 * reaches candidate responses.
 */
@Entity
@Table(name = "question_scores")
public class QuestionScore {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "score_result_id", nullable = false, updatable = false)
    private Long scoreResultId;

    @Column(name = "session_step_id", nullable = false, updatable = false)
    private Long sessionStepId;

    @Column(name = "question_id", nullable = false, updatable = false)
    private Long questionId;

    @Column(name = "question_version_id", nullable = false, updatable = false)
    private Long questionVersionId;

    @Column(name = "answer_id", updatable = false)
    private Long answerId;

    @Enumerated(EnumType.STRING)
    @Column(name = "evaluation_status", nullable = false, updatable = false, length = 30)
    private QuestionEvaluationStatus evaluationStatus;

    @Enumerated(EnumType.STRING)
    @Column(name = "method", updatable = false, length = 30)
    private ScoringMethod method;

    @Column(name = "raw_score", updatable = false, precision = 8, scale = 2)
    private BigDecimal rawScore;

    @Column(name = "max_score", nullable = false, updatable = false, precision = 8, scale = 2)
    private BigDecimal maxScore;

    @Column(name = "percent", updatable = false, precision = 5, scale = 2)
    private BigDecimal percent;

    @Column(name = "detail_json", updatable = false)
    private String detailJson;

    protected QuestionScore() {
    }

    @SuppressWarnings("checkstyle:ParameterNumber")
    public static QuestionScore create(Long scoreResultId, Long sessionStepId, Long questionId,
            Long questionVersionId, Long answerId, QuestionEvaluationStatus evaluationStatus,
            ScoringMethod method, BigDecimal rawScore, BigDecimal maxScore, BigDecimal percent,
            String detailJson) {
        QuestionScore score = new QuestionScore();
        score.scoreResultId = scoreResultId;
        score.sessionStepId = sessionStepId;
        score.questionId = questionId;
        score.questionVersionId = questionVersionId;
        score.answerId = answerId;
        score.evaluationStatus = evaluationStatus;
        score.method = method;
        score.rawScore = rawScore;
        score.maxScore = maxScore;
        score.percent = percent;
        score.detailJson = detailJson;
        return score;
    }

    public Long getId() {
        return id;
    }

    public Long getScoreResultId() {
        return scoreResultId;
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

    public QuestionEvaluationStatus getEvaluationStatus() {
        return evaluationStatus;
    }

    public ScoringMethod getMethod() {
        return method;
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

    public String getDetailJson() {
        return detailJson;
    }
}
