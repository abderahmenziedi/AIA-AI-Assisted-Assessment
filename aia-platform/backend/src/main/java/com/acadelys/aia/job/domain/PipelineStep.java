package com.acadelys.aia.job.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * One ordered, typed step of a pipeline version. Steps are written only
 * while their version is a DRAFT; published versions' steps are never
 * touched again. Weights are deliberately absent — they belong to the
 * versioned scoring configuration (architecture doc §11.10 D3).
 */
@Entity
@Table(name = "pipeline_version_steps")
public class PipelineStep {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "pipeline_version_id", nullable = false, updatable = false)
    private Long pipelineVersionId;

    @Column(name = "order_idx", nullable = false)
    private int orderIdx;

    @Enumerated(EnumType.STRING)
    @Column(name = "type", nullable = false, length = 30)
    private PipelineStepType type;

    @Column(name = "title", nullable = false, length = 160)
    private String title;

    @Column(name = "duration_sec")
    private Integer durationSec;

    /**
     * Small selection config only ({mode, poolSize}); the actual question
     * references live relationally in pipeline_step_questions with pinned
     * version FKs (architecture doc §11.2, §11.7).
     */
    @Column(name = "question_selection_json")
    private String questionSelectionJson;

    /** Genuinely extensible per-type configuration only (§11.9). */
    @Column(name = "config_json")
    private String configJson;

    protected PipelineStep() {
    }

    public PipelineStep(Long pipelineVersionId, int orderIdx, PipelineStepType type,
            String title, Integer durationSec, String questionSelectionJson, String configJson) {
        this.pipelineVersionId = pipelineVersionId;
        this.orderIdx = orderIdx;
        this.type = type;
        this.title = title;
        this.durationSec = durationSec;
        this.questionSelectionJson = questionSelectionJson;
        this.configJson = configJson;
    }

    public Long getId() {
        return id;
    }

    public Long getPipelineVersionId() {
        return pipelineVersionId;
    }

    public int getOrderIdx() {
        return orderIdx;
    }

    public PipelineStepType getType() {
        return type;
    }

    public String getTitle() {
        return title;
    }

    public Integer getDurationSec() {
        return durationSec;
    }

    public String getQuestionSelectionJson() {
        return questionSelectionJson;
    }

    public String getConfigJson() {
        return configJson;
    }
}
