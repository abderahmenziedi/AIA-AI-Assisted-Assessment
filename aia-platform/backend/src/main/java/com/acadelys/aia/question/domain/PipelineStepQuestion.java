package com.acadelys.aia.question.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * Pinned binding between a pipeline step and an exact question version
 * (architecture doc §11.7 pinning). Rows are immutable snapshots created
 * when a pipeline draft is saved; because the reference is the VERSION id,
 * an active pipeline can never dynamically resolve "latest version" —
 * future candidates receive exactly what was pinned.
 */
@Entity
@Table(name = "pipeline_step_questions")
public class PipelineStepQuestion {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "pipeline_version_step_id", nullable = false, updatable = false)
    private Long pipelineVersionStepId;

    @Column(name = "question_id", nullable = false, updatable = false)
    private Long questionId;

    @Column(name = "question_version_id", nullable = false, updatable = false)
    private Long questionVersionId;

    @Column(name = "order_idx", nullable = false, updatable = false)
    private int orderIdx;

    protected PipelineStepQuestion() {
    }

    public PipelineStepQuestion(Long pipelineVersionStepId, Long questionId,
            Long questionVersionId, int orderIdx) {
        this.pipelineVersionStepId = pipelineVersionStepId;
        this.questionId = questionId;
        this.questionVersionId = questionVersionId;
        this.orderIdx = orderIdx;
    }

    public Long getId() {
        return id;
    }

    public Long getPipelineVersionStepId() {
        return pipelineVersionStepId;
    }

    public Long getQuestionId() {
        return questionId;
    }

    public Long getQuestionVersionId() {
        return questionVersionId;
    }

    public int getOrderIdx() {
        return orderIdx;
    }
}
