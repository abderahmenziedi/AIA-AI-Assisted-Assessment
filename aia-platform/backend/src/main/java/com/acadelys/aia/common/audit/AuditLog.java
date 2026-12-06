package com.acadelys.aia.common.audit;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.LocalDateTime;

/**
 * Append-only audit record (architecture doc §11.2 {@code audit_logs}).
 * Rows are only ever inserted — never updated or deleted by the application.
 * {@code metadataJson} must never contain secrets, password material or raw
 * tokens; {@link AuditService} is the single writer and enforces this.
 */
@Entity
@Table(name = "audit_logs")
public class AuditLog {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "org_id")
    private Long orgId;

    @Column(name = "actor_user_id")
    private Long actorUserId;

    @Column(name = "actor_type", nullable = false, length = 20)
    private String actorType;

    @Column(name = "action", nullable = false, length = 64)
    private String action;

    @Column(name = "entity_type", length = 64)
    private String entityType;

    @Column(name = "entity_id", length = 64)
    private String entityId;

    @Column(name = "metadata_json")
    private String metadataJson;

    @Column(name = "correlation_id", length = 64)
    private String correlationId;

    @Column(name = "ip_hash", length = 64)
    private String ipHash;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    protected AuditLog() {
    }

    @SuppressWarnings("checkstyle:ParameterNumber")
    AuditLog(Long orgId, Long actorUserId, String actorType, String action, String entityType,
            String entityId, String metadataJson, String correlationId, String ipHash, LocalDateTime createdAt) {
        this.orgId = orgId;
        this.actorUserId = actorUserId;
        this.actorType = actorType;
        this.action = action;
        this.entityType = entityType;
        this.entityId = entityId;
        this.metadataJson = metadataJson;
        this.correlationId = correlationId;
        this.ipHash = ipHash;
        this.createdAt = createdAt;
    }

    public Long getId() {
        return id;
    }

    public Long getOrgId() {
        return orgId;
    }

    public Long getActorUserId() {
        return actorUserId;
    }

    public String getActorType() {
        return actorType;
    }

    public String getAction() {
        return action;
    }

    public String getEntityType() {
        return entityType;
    }

    public String getEntityId() {
        return entityId;
    }

    public String getMetadataJson() {
        return metadataJson;
    }

    public String getCorrelationId() {
        return correlationId;
    }

    public String getIpHash() {
        return ipHash;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }
}
