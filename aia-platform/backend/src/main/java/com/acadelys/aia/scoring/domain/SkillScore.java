package com.acadelys.aia.scoring.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;

/**
 * Per-skill aggregation of one calculation. The skill name/slug are
 * snapshotted so renaming a skill later never rewrites a historical report.
 * {@code percent} is null while none of the skill's evidence is evaluated
 * yet (pending manual review) — never a misleading zero.
 */
@Entity
@Table(name = "skill_scores")
public class SkillScore {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "score_result_id", nullable = false, updatable = false)
    private Long scoreResultId;

    @Column(name = "skill_id", updatable = false)
    private Long skillId;

    @Column(name = "skill_slug", nullable = false, updatable = false, length = 120)
    private String skillSlug;

    @Column(name = "skill_name", nullable = false, updatable = false, length = 120)
    private String skillName;

    @Column(name = "percent", updatable = false, precision = 5, scale = 2)
    private BigDecimal percent;

    @Column(name = "weight", nullable = false, updatable = false, precision = 7, scale = 4)
    private BigDecimal weight;

    @Column(name = "weighted_points", updatable = false, precision = 8, scale = 4)
    private BigDecimal weightedPoints;

    @Column(name = "evaluated_percent", updatable = false, precision = 5, scale = 2)
    private BigDecimal evaluatedPercent;

    @Column(name = "question_count", nullable = false, updatable = false)
    private int questionCount;

    protected SkillScore() {
    }

    @SuppressWarnings("checkstyle:ParameterNumber")
    public static SkillScore create(Long scoreResultId, Long skillId, String skillSlug,
            String skillName, BigDecimal percent, BigDecimal weight, BigDecimal weightedPoints,
            BigDecimal evaluatedPercent, int questionCount) {
        SkillScore score = new SkillScore();
        score.scoreResultId = scoreResultId;
        score.skillId = skillId;
        score.skillSlug = skillSlug;
        score.skillName = skillName;
        score.percent = percent;
        score.weight = weight;
        score.weightedPoints = weightedPoints;
        score.evaluatedPercent = evaluatedPercent;
        score.questionCount = questionCount;
        return score;
    }

    public Long getId() {
        return id;
    }

    public Long getScoreResultId() {
        return scoreResultId;
    }

    public Long getSkillId() {
        return skillId;
    }

    public String getSkillSlug() {
        return skillSlug;
    }

    public String getSkillName() {
        return skillName;
    }

    public BigDecimal getPercent() {
        return percent;
    }

    public BigDecimal getWeight() {
        return weight;
    }

    public BigDecimal getWeightedPoints() {
        return weightedPoints;
    }

    public BigDecimal getEvaluatedPercent() {
        return evaluatedPercent;
    }

    public int getQuestionCount() {
        return questionCount;
    }
}
