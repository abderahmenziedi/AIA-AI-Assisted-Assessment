package com.acadelys.aia.scoring.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.LocalDateTime;

/**
 * Explicit recruiter verdict override of one score result (§26). The
 * original verdict stays untouched on the result row; this record carries
 * the new verdict, the mandatory reason, the actor and the timestamp — and
 * the UI must always label the outcome "Manual override".
 */
@Entity
@Table(name = "score_overrides")
public class ScoreOverride {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "public_id", nullable = false, updatable = false, length = 26)
    private String publicId;

    @Column(name = "org_id", nullable = false, updatable = false)
    private Long orgId;

    @Column(name = "score_result_id", nullable = false, updatable = false)
    private Long scoreResultId;

    @Enumerated(EnumType.STRING)
    @Column(name = "original_verdict", nullable = false, updatable = false, length = 20)
    private Verdict originalVerdict;

    @Enumerated(EnumType.STRING)
    @Column(name = "new_verdict", nullable = false, updatable = false, length = 20)
    private Verdict newVerdict;

    @Column(name = "reason", nullable = false, updatable = false, length = 500)
    private String reason;

    @Column(name = "actor_user_id", nullable = false, updatable = false)
    private Long actorUserId;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    protected ScoreOverride() {
    }

    public static ScoreOverride create(String publicId, Long orgId, Long scoreResultId,
            Verdict originalVerdict, Verdict newVerdict, String reason, Long actorUserId,
            LocalDateTime now) {
        ScoreOverride override = new ScoreOverride();
        override.publicId = publicId;
        override.orgId = orgId;
        override.scoreResultId = scoreResultId;
        override.originalVerdict = originalVerdict;
        override.newVerdict = newVerdict;
        override.reason = reason;
        override.actorUserId = actorUserId;
        override.createdAt = now;
        return override;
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

    public Long getScoreResultId() {
        return scoreResultId;
    }

    public Verdict getOriginalVerdict() {
        return originalVerdict;
    }

    public Verdict getNewVerdict() {
        return newVerdict;
    }

    public String getReason() {
        return reason;
    }

    public Long getActorUserId() {
        return actorUserId;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }
}
