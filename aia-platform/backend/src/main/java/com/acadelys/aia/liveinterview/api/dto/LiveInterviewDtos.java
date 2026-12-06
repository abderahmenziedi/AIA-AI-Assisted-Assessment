package com.acadelys.aia.liveinterview.api.dto;

import com.acadelys.aia.liveinterview.domain.LiveInterviewStatus;
import com.acadelys.aia.liveinterview.domain.ParticipantType;
import com.acadelys.aia.liveinterview.domain.PresenceStatus;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.LocalDateTime;
import java.util.List;

/**
 * DTOs for live interview REST API (P14 §15).
 */
public final class LiveInterviewDtos {

    private LiveInterviewDtos() {
    }

    // ========== Request DTOs ==========

    public record CreateLiveInterviewRequest(
            @NotBlank String applicationId,
            LocalDateTime scheduledAt,
            @Min(15) @Max(480) int durationMinutes
    ) {
        public CreateLiveInterviewRequest {
            if (durationMinutes <= 0) {
                durationMinutes = 60;
            }
        }
    }

    public record ChangeStepRequest(Long stepId) {
    }

    public record CreateNoteRequest(
            Long stepId,
            @NotBlank @Size(max = 10000) String content
    ) {
    }

    public record UpdateNoteRequest(
            @NotBlank @Size(max = 10000) String content
    ) {
    }

    public record SendChatRequest(
            @NotBlank @Size(max = 2000) String message
    ) {
    }

    // ========== Response DTOs ==========

    public record LiveInterviewResponse(
            String id,
            String applicationId,
            String sessionId,
            LiveInterviewStatus status,
            LocalDateTime scheduledAt,
            LocalDateTime startedAt,
            LocalDateTime endedAt,
            int durationMinutes,
            long elapsedMs,
            long remainingMs,
            Long currentStepId,
            LocalDateTime createdAt,
            LocalDateTime updatedAt,
            JobSummary job,
            CandidateSummary candidate,
            List<ParticipantResponse> participants,
            String candidateRoomUrl,
            LocalDateTime candidateRoomUrlExpiresAt
    ) {
    }

    public record CandidateRoomLinkResponse(
            String candidateRoomUrl,
            LocalDateTime expiresAt
    ) {
    }

    public record LiveInterviewSummary(
            String id,
            String applicationId,
            LiveInterviewStatus status,
            LocalDateTime scheduledAt,
            int durationMinutes,
            String jobTitle,
            String candidateName,
            int participantCount
    ) {
    }

    public record JobSummary(
            String id,
            String title
    ) {
    }

    public record CandidateSummary(
            String id,
            String fullName,
            String email
    ) {
    }

    public record ParticipantResponse(
            Long id,
            ParticipantType type,
            String displayName,
            PresenceStatus presenceStatus,
            LocalDateTime joinedAt,
            LocalDateTime lastSeenAt
    ) {
    }

    public record NoteResponse(
            String id,
            Long stepId,
            String authorName,
            String content,
            LocalDateTime createdAt,
            LocalDateTime updatedAt,
            boolean editable
    ) {
    }

    public record ChatMessageResponse(
            String id,
            String senderType,
            String senderDisplay,
            String message,
            LocalDateTime createdAt
    ) {
    }

    public record TimerSyncResponse(
            LiveInterviewStatus status,
            long elapsedMs,
            long remainingMs,
            LocalDateTime serverTime
    ) {
    }

    public record InterviewStateResponse(
            String id,
            LiveInterviewStatus status,
            Long currentStepId,
            long elapsedMs,
            long remainingMs,
            LocalDateTime serverTime,
            List<ParticipantResponse> participants
    ) {
    }

    public record EditorDocumentResponse(
            long opSequence,
            String content
    ) {
    }
}
