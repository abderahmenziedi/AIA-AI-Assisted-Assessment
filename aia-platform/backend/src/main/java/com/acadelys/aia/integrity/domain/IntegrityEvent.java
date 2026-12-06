package com.acadelys.aia.integrity.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

/**
 * Raw behavior signal emitted by the candidate runtime (focus loss, paste,
 * rapid submit…). Batched writes; details hold a sanitized JSON payload —
 * never answer content, IP hashed upstream.
 */
@Entity
@Table(name = "integrity_events")
public class IntegrityEvent {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "org_id", nullable = false)
    private Long orgId;

    @Column(name = "session_id", nullable = false)
    private Long sessionId;

    @Column(name = "event_type", nullable = false, length = 40)
    private String eventType;

    @Column(name = "details_json", columnDefinition = "JSON")
    private String detailsJson;

    @Column(name = "occurred_at", nullable = false)
    private Instant occurredAt;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected IntegrityEvent() {
    }

    public IntegrityEvent(Long orgId, Long sessionId, String eventType, String detailsJson,
            Instant occurredAt, Instant createdAt) {
        this.orgId = orgId;
        this.sessionId = sessionId;
        this.eventType = eventType;
        this.detailsJson = detailsJson;
        this.occurredAt = occurredAt;
        this.createdAt = createdAt;
    }

    public Long getId() {
        return id;
    }

    public Long getOrgId() {
        return orgId;
    }

    public Long getSessionId() {
        return sessionId;
    }

    public String getEventType() {
        return eventType;
    }

    public String getDetailsJson() {
        return detailsJson;
    }

    public Instant getOccurredAt() {
        return occurredAt;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
