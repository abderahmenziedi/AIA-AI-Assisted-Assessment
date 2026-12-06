package com.acadelys.aia.scoring.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * One evidence link of one question score: the concrete immutable record
 * (answer snapshot, code run, manual rubric evaluation) that produced the
 * number. This is what makes every score traceable — "Java 82%" always
 * drills down to "Question 12 → Code Run #3 → 8/10 tests passed" (§21).
 */
@Entity
@Table(name = "score_evidence")
public class ScoreEvidence {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "score_result_id", nullable = false, updatable = false)
    private Long scoreResultId;

    @Column(name = "question_score_id", nullable = false, updatable = false)
    private Long questionScoreId;

    @Enumerated(EnumType.STRING)
    @Column(name = "evidence_type", nullable = false, updatable = false, length = 30)
    private EvidenceType evidenceType;

    @Column(name = "answer_id", updatable = false)
    private Long answerId;

    @Column(name = "code_run_id", updatable = false)
    private Long codeRunId;

    @Column(name = "manual_evaluation_id", updatable = false)
    private Long manualEvaluationId;

    @Column(name = "summary", updatable = false, length = 300)
    private String summary;

    protected ScoreEvidence() {
    }

    public static ScoreEvidence create(Long scoreResultId, Long questionScoreId,
            EvidenceType evidenceType, Long answerId, Long codeRunId, Long manualEvaluationId,
            String summary) {
        ScoreEvidence evidence = new ScoreEvidence();
        evidence.scoreResultId = scoreResultId;
        evidence.questionScoreId = questionScoreId;
        evidence.evidenceType = evidenceType;
        evidence.answerId = answerId;
        evidence.codeRunId = codeRunId;
        evidence.manualEvaluationId = manualEvaluationId;
        evidence.summary = summary;
        return evidence;
    }

    public Long getId() {
        return id;
    }

    public Long getScoreResultId() {
        return scoreResultId;
    }

    public Long getQuestionScoreId() {
        return questionScoreId;
    }

    public EvidenceType getEvidenceType() {
        return evidenceType;
    }

    public Long getAnswerId() {
        return answerId;
    }

    public Long getCodeRunId() {
        return codeRunId;
    }

    public Long getManualEvaluationId() {
        return manualEvaluationId;
    }

    public String getSummary() {
        return summary;
    }
}
