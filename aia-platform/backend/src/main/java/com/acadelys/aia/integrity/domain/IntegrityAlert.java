package com.acadelys.aia.integrity.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

/**
 * Rule-evaluation outcome surfaced for recruiter review. Alerts are
 * decision-support evidence only — they never alter deterministic scores.
 * Lifecycle: OPEN → DISMISSED / CONFIRMED.
 */
@Entity
@Table(name = "integrity_alerts")
public class IntegrityAlert {

    public static final String STATUS_OPEN = "OPEN";
    public static final String STATUS_DISMISSED = "DISMISSED";
    public static final String STATUS_CONFIRMED = "CONFIRMED";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "public_id", nullable = false, length = 26, unique = true)
    private String publicId;

    @Column(name = "org_id", nullable = false)
    private Long orgId;

    @Column(name = "session_id", nullable = false)
    private Long sessionId;

    @Column(name = "rule_type", nullable = false, length = 40)
    private String ruleType;

    @Column(nullable = false, length = 20)
    private String severity;

    @Column(nullable = false, length = 20)
    private String status = STATUS_OPEN;

    /** Number of underlying signals aggregated into this alert. */
    @Column(nullable = false)
    private int count = 1;

    @Column(name = "details_json", columnDefinition = "JSON")
    private String detailsJson;

    @Column(name = "resolved_at")
    private Instant resolvedAt;

    @Column(name = "resolved_by")
    private Long resolvedBy;

    @Column(name = "resolution_notes", length = 1000)
    private String resolutionNotes;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at")
    private Instant updatedAt;

    protected IntegrityAlert() {
    }

    public IntegrityAlert(String publicId, Long orgId, Long sessionId, String ruleType,
            String severity, int count, String detailsJson, Instant createdAt) {
        this.publicId = publicId;
        this.orgId = orgId;
        this.sessionId = sessionId;
        this.ruleType = ruleType;
        this.severity = severity;
        this.count = count;
        this.detailsJson = detailsJson;
        this.createdAt = createdAt;
    }

    public void resolve(String status, Long resolvedBy, String notes, Instant at) {
        this.status = status;
        this.resolvedBy = resolvedBy;
        this.resolutionNotes = notes;
        this.resolvedAt = at;
        this.updatedAt = at;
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

    public String getRuleType() {
        return ruleType;
    }

    public String getSeverity() {
        return severity;
    }

    public String getStatus() {
        return status;
    }

    public int getCount() {
        return count;
    }

    public void incrementCount() {
        this.count++;
    }

    public String getDetailsJson() {
        return detailsJson;
    }

    public Instant getResolvedAt() {
        return resolvedAt;
    }

    public Long getResolvedBy() {
        return resolvedBy;
    }

    public String getResolutionNotes() {
        return resolutionNotes;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
