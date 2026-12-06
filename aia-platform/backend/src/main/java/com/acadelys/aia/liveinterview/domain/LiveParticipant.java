package com.acadelys.aia.liveinterview.domain;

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
 * A participant in a live interview room (P14 §3).
 *
 * <p>Participants can be interviewers (authenticated users) or candidates
 * (identified by their candidate record from the application). Observers
 * are authenticated users with read-only access.</p>
 */
@Entity
@Table(name = "live_participants")
public class LiveParticipant {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "live_interview_id", nullable = false)
    private Long liveInterviewId;

    @Column(name = "user_id")
    private Long userId;

    @Column(name = "candidate_id")
    private Long candidateId;

    @Enumerated(EnumType.STRING)
    @Column(name = "participant_type", nullable = false, length = 20)
    private ParticipantType participantType;

    @Column(name = "display_name", nullable = false, length = 200)
    private String displayName;

    @Column(name = "joined_at")
    private LocalDateTime joinedAt;

    @Column(name = "left_at")
    private LocalDateTime leftAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "presence_status", nullable = false, length = 20)
    private PresenceStatus presenceStatus;

    @Column(name = "last_seen_at")
    private LocalDateTime lastSeenAt;

    @Column(name = "connection_id", length = 64)
    private String connectionId;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    protected LiveParticipant() {
    }

    public static LiveParticipant createInterviewer(Long liveInterviewId, Long userId,
            String displayName, LocalDateTime now) {
        LiveParticipant participant = new LiveParticipant();
        participant.liveInterviewId = liveInterviewId;
        participant.userId = userId;
        participant.participantType = ParticipantType.INTERVIEWER;
        participant.displayName = displayName;
        participant.presenceStatus = PresenceStatus.INVITED;
        participant.createdAt = now;
        return participant;
    }

    public static LiveParticipant createCandidate(Long liveInterviewId, Long candidateId,
            String displayName, LocalDateTime now) {
        LiveParticipant participant = new LiveParticipant();
        participant.liveInterviewId = liveInterviewId;
        participant.candidateId = candidateId;
        participant.participantType = ParticipantType.CANDIDATE;
        participant.displayName = displayName;
        participant.presenceStatus = PresenceStatus.INVITED;
        participant.createdAt = now;
        return participant;
    }

    public static LiveParticipant createObserver(Long liveInterviewId, Long userId,
            String displayName, LocalDateTime now) {
        LiveParticipant participant = new LiveParticipant();
        participant.liveInterviewId = liveInterviewId;
        participant.userId = userId;
        participant.participantType = ParticipantType.OBSERVER;
        participant.displayName = displayName;
        participant.presenceStatus = PresenceStatus.INVITED;
        participant.createdAt = now;
        return participant;
    }

    public void join(String connectionId, LocalDateTime now) {
        this.connectionId = connectionId;
        this.joinedAt = now;
        this.lastSeenAt = now;
        this.presenceStatus = PresenceStatus.JOINED;
        this.leftAt = null;
    }

    public void updatePresence(LocalDateTime now) {
        this.lastSeenAt = now;
        if (this.presenceStatus == PresenceStatus.RECONNECTING) {
            this.presenceStatus = PresenceStatus.JOINED;
        }
    }

    public void markReconnecting(LocalDateTime now) {
        this.presenceStatus = PresenceStatus.RECONNECTING;
        this.lastSeenAt = now;
    }

    public void leave(LocalDateTime now) {
        this.leftAt = now;
        this.presenceStatus = PresenceStatus.LEFT;
        this.connectionId = null;
    }

    public Long getId() {
        return id;
    }

    public Long getLiveInterviewId() {
        return liveInterviewId;
    }

    public Long getUserId() {
        return userId;
    }

    public Long getCandidateId() {
        return candidateId;
    }

    public ParticipantType getParticipantType() {
        return participantType;
    }

    public String getDisplayName() {
        return displayName;
    }

    public LocalDateTime getJoinedAt() {
        return joinedAt;
    }

    public LocalDateTime getLeftAt() {
        return leftAt;
    }

    public PresenceStatus getPresenceStatus() {
        return presenceStatus;
    }

    public LocalDateTime getLastSeenAt() {
        return lastSeenAt;
    }

    public String getConnectionId() {
        return connectionId;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public boolean isActive() {
        return presenceStatus == PresenceStatus.JOINED || presenceStatus == PresenceStatus.RECONNECTING;
    }
}
