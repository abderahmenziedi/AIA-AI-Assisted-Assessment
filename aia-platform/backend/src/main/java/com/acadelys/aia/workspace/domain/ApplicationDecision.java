package com.acadelys.aia.workspace.domain;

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
 * One recorded hiring decision (P10 §22/§39). Append-only: rows are only
 * ever inserted; the CURRENT decision of an application is the row with
 * the highest id. Previous decisions are history, never deleted or
 * mutated — every decision keeps its reason, its actor and its moment.
 */
@Entity
@Table(name = "application_decisions")
public class ApplicationDecision {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "public_id", nullable = false, updatable = false, length = 26)
    private String publicId;

    @Column(name = "org_id", nullable = false, updatable = false)
    private Long orgId;

    @Column(name = "application_id", nullable = false, updatable = false)
    private Long applicationId;

    @Enumerated(EnumType.STRING)
    @Column(name = "decision", nullable = false, updatable = false, length = 10)
    private DecisionType decision;

    @Column(name = "reason", updatable = false, length = 1000)
    private String reason;

    @Column(name = "actor_user_id", nullable = false, updatable = false)
    private Long actorUserId;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    protected ApplicationDecision() {
    }

    public static ApplicationDecision record(String publicId, Long orgId, Long applicationId,
            DecisionType decision, String reason, Long actorUserId, LocalDateTime now) {
        ApplicationDecision row = new ApplicationDecision();
        row.publicId = publicId;
        row.orgId = orgId;
        row.applicationId = applicationId;
        row.decision = decision;
        row.reason = reason;
        row.actorUserId = actorUserId;
        row.createdAt = now;
        return row;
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

    public Long getApplicationId() {
        return applicationId;
    }

    public DecisionType getDecision() {
        return decision;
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
