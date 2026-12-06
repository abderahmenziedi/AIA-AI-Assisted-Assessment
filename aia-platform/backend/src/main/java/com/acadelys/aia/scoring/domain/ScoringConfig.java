package com.acadelys.aia.scoring.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.LocalDateTime;

/**
 * One immutable version of a job's scoring configuration (skill weights,
 * verdict thresholds, rubric, default points — serialized in
 * {@code configJson}). Append-only: saving inserts version_no + 1. Score
 * results reference the version they used AND embed a full snapshot, so a
 * later configuration change can never rewrite an old report (§7).
 */
@Entity
@Table(name = "scoring_configs")
public class ScoringConfig {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "public_id", nullable = false, updatable = false, length = 26)
    private String publicId;

    @Column(name = "org_id", nullable = false, updatable = false)
    private Long orgId;

    @Column(name = "job_id", nullable = false, updatable = false)
    private Long jobId;

    @Column(name = "version_no", nullable = false, updatable = false)
    private int versionNo;

    @Column(name = "config_json", nullable = false, updatable = false)
    private String configJson;

    @Column(name = "created_by", updatable = false)
    private Long createdBy;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    protected ScoringConfig() {
    }

    public static ScoringConfig create(String publicId, Long orgId, Long jobId, int versionNo,
            String configJson, Long createdBy, LocalDateTime now) {
        ScoringConfig config = new ScoringConfig();
        config.publicId = publicId;
        config.orgId = orgId;
        config.jobId = jobId;
        config.versionNo = versionNo;
        config.configJson = configJson;
        config.createdBy = createdBy;
        config.createdAt = now;
        return config;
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

    public Long getJobId() {
        return jobId;
    }

    public int getVersionNo() {
        return versionNo;
    }

    public String getConfigJson() {
        return configJson;
    }

    public Long getCreatedBy() {
        return createdBy;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }
}
