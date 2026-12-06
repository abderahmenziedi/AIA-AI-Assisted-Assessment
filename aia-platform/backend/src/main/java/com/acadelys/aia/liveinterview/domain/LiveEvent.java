package com.acadelys.aia.liveinterview.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.LocalDateTime;

/**
 * An event in a live interview timeline (P14 §3).
 *
 * <p>Events are append-only and capture significant moments: state transitions,
 * participant joins/leaves, step changes, etc. The payload is JSON for
 * flexibility but never contains sensitive data (answers, code, video).</p>
 */
@Entity
@Table(name = "live_events")
public class LiveEvent {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "live_interview_id", nullable = false)
    private Long liveInterviewId;

    @Column(name = "event_type", nullable = false, length = 50)
    private String eventType;

    @Column(name = "actor_user_id")
    private Long actorUserId;

    @Column(name = "actor_type", nullable = false, length = 20)
    private String actorType;

    @Column(name = "payload_json", columnDefinition = "TEXT")
    private String payloadJson;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    protected LiveEvent() {
    }

    public static LiveEvent create(Long liveInterviewId, String eventType, Long actorUserId,
            String actorType, String payloadJson, LocalDateTime now) {
        LiveEvent event = new LiveEvent();
        event.liveInterviewId = liveInterviewId;
        event.eventType = eventType;
        event.actorUserId = actorUserId;
        event.actorType = actorType;
        event.payloadJson = payloadJson;
        event.createdAt = now;
        return event;
    }

    public Long getId() {
        return id;
    }

    public Long getLiveInterviewId() {
        return liveInterviewId;
    }

    public String getEventType() {
        return eventType;
    }

    public Long getActorUserId() {
        return actorUserId;
    }

    public String getActorType() {
        return actorType;
    }

    public String getPayloadJson() {
        return payloadJson;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }
}
