package com.acadelys.aia.liveinterview.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.LocalDateTime;

/**
 * A chat message in a live interview room (P14 §12).
 *
 * <p>Messages are persisted for reconnect recovery and post-interview review.
 * The sender can be either an authenticated user (interviewer/observer) or
 * a candidate.</p>
 */
@Entity
@Table(name = "live_chat_messages")
public class LiveChatMessage {

    public static final int MAX_MESSAGE_LENGTH = 2000;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "public_id", nullable = false, updatable = false, length = 26)
    private String publicId;

    @Column(name = "live_interview_id", nullable = false)
    private Long liveInterviewId;

    @Column(name = "sender_user_id")
    private Long senderUserId;

    @Column(name = "sender_candidate_id")
    private Long senderCandidateId;

    @Column(name = "sender_type", nullable = false, length = 20)
    private String senderType;

    @Column(name = "sender_display", nullable = false, length = 200)
    private String senderDisplay;

    @Column(name = "message", nullable = false, length = MAX_MESSAGE_LENGTH)
    private String message;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    protected LiveChatMessage() {
    }

    public static LiveChatMessage fromUser(String publicId, Long liveInterviewId, Long userId,
            String displayName, String message, LocalDateTime now) {
        LiveChatMessage chat = new LiveChatMessage();
        chat.publicId = publicId;
        chat.liveInterviewId = liveInterviewId;
        chat.senderUserId = userId;
        chat.senderType = "USER";
        chat.senderDisplay = displayName;
        chat.message = truncate(message);
        chat.createdAt = now;
        return chat;
    }

    public static LiveChatMessage fromCandidate(String publicId, Long liveInterviewId, Long candidateId,
            String displayName, String message, LocalDateTime now) {
        LiveChatMessage chat = new LiveChatMessage();
        chat.publicId = publicId;
        chat.liveInterviewId = liveInterviewId;
        chat.senderCandidateId = candidateId;
        chat.senderType = "CANDIDATE";
        chat.senderDisplay = displayName;
        chat.message = truncate(message);
        chat.createdAt = now;
        return chat;
    }

    private static String truncate(String value) {
        if (value == null) {
            return "";
        }
        return value.length() <= MAX_MESSAGE_LENGTH ? value : value.substring(0, MAX_MESSAGE_LENGTH);
    }

    public Long getId() {
        return id;
    }

    public String getPublicId() {
        return publicId;
    }

    public Long getLiveInterviewId() {
        return liveInterviewId;
    }

    public Long getSenderUserId() {
        return senderUserId;
    }

    public Long getSenderCandidateId() {
        return senderCandidateId;
    }

    public String getSenderType() {
        return senderType;
    }

    public String getSenderDisplay() {
        return senderDisplay;
    }

    public String getMessage() {
        return message;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }
}
