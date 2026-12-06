package com.acadelys.aia.question.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;

/**
 * Weighted skill mapping of one question VERSION (architecture doc §11.10
 * D5). Weights are deterministic decimal fractions validated to sum to 1 —
 * never vague relevance scores. Mapped per version so re-weighting a
 * question cannot silently change how historical evidence aggregates.
 */
@Entity
@Table(name = "question_version_skills")
public class QuestionSkill {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "question_version_id", nullable = false, updatable = false)
    private Long questionVersionId;

    @Column(name = "skill_id", nullable = false, updatable = false)
    private Long skillId;

    @Column(name = "weight", nullable = false, precision = 5, scale = 4)
    private BigDecimal weight;

    protected QuestionSkill() {
    }

    public QuestionSkill(Long questionVersionId, Long skillId, BigDecimal weight) {
        this.questionVersionId = questionVersionId;
        this.skillId = skillId;
        this.weight = weight;
    }

    public Long getId() {
        return id;
    }

    public Long getQuestionVersionId() {
        return questionVersionId;
    }

    public Long getSkillId() {
        return skillId;
    }

    public BigDecimal getWeight() {
        return weight;
    }
}
