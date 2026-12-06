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
import java.time.LocalDateTime;

/**
 * One immutable calculation outcome for one assessment session
 * (architecture doc §13.4). The row is written once and never updated —
 * recalculation inserts a NEW row, so every historical report stays
 * auditable forever. {@code configSnapshotJson} embeds the exact scoring
 * configuration used (weights, thresholds, rubric, default points):
 * changing the live configuration later cannot rewrite this result.
 */
@Entity
@Table(name = "score_results")
public class ScoreResult {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "public_id", nullable = false, updatable = false, length = 26)
    private String publicId;

    @Column(name = "org_id", nullable = false, updatable = false)
    private Long orgId;

    @Column(name = "session_id", nullable = false, updatable = false)
    private Long sessionId;

    @Column(name = "application_id", nullable = false, updatable = false)
    private Long applicationId;

    @Column(name = "scoring_config_version", nullable = false, updatable = false)
    private int scoringConfigVersion;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, updatable = false, length = 30)
    private ScoreResultStatus status;

    @Enumerated(EnumType.STRING)
    @Column(name = "verdict", updatable = false, length = 20)
    private Verdict verdict;

    @Column(name = "total_raw", updatable = false, precision = 8, scale = 2)
    private BigDecimal totalRaw;

    @Column(name = "total_max", updatable = false, precision = 8, scale = 2)
    private BigDecimal totalMax;

    @Column(name = "total_percent", updatable = false, precision = 5, scale = 2)
    private BigDecimal totalPercent;

    @Column(name = "evaluated_percent", updatable = false, precision = 5, scale = 2)
    private BigDecimal evaluatedPercent;

    @Column(name = "config_snapshot_json", nullable = false, updatable = false)
    private String configSnapshotJson;

    @Column(name = "penalties_json", updatable = false)
    private String penaltiesJson;

    @Column(name = "calculated_by", updatable = false)
    private Long calculatedBy;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    protected ScoreResult() {
    }

    @SuppressWarnings("checkstyle:ParameterNumber")
    public static ScoreResult create(String publicId, Long orgId, Long sessionId,
            Long applicationId, int scoringConfigVersion, ScoreResultStatus status,
            Verdict verdict, BigDecimal totalRaw, BigDecimal totalMax, BigDecimal totalPercent,
            BigDecimal evaluatedPercent, String configSnapshotJson, String penaltiesJson,
            Long calculatedBy, LocalDateTime now) {
        ScoreResult result = new ScoreResult();
        result.publicId = publicId;
        result.orgId = orgId;
        result.sessionId = sessionId;
        result.applicationId = applicationId;
        result.scoringConfigVersion = scoringConfigVersion;
        result.status = status;
        result.verdict = verdict;
        result.totalRaw = totalRaw;
        result.totalMax = totalMax;
        result.totalPercent = totalPercent;
        result.evaluatedPercent = evaluatedPercent;
        result.configSnapshotJson = configSnapshotJson;
        result.penaltiesJson = penaltiesJson;
        result.calculatedBy = calculatedBy;
        result.createdAt = now;
        return result;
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

    public Long getApplicationId() {
        return applicationId;
    }

    public int getScoringConfigVersion() {
        return scoringConfigVersion;
    }

    public ScoreResultStatus getStatus() {
        return status;
    }

    public Verdict getVerdict() {
        return verdict;
    }

    public BigDecimal getTotalRaw() {
        return totalRaw;
    }

    public BigDecimal getTotalMax() {
        return totalMax;
    }

    public BigDecimal getTotalPercent() {
        return totalPercent;
    }

    public BigDecimal getEvaluatedPercent() {
        return evaluatedPercent;
    }

    public String getConfigSnapshotJson() {
        return configSnapshotJson;
    }

    public String getPenaltiesJson() {
        return penaltiesJson;
    }

    public Long getCalculatedBy() {
        return calculatedBy;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }
}
