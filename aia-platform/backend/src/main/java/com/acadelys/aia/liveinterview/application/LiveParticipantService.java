package com.acadelys.aia.liveinterview.application;

import com.acadelys.aia.common.audit.AuditActions;
import com.acadelys.aia.common.audit.AuditService;
import com.acadelys.aia.common.error.ApiException;
import com.acadelys.aia.common.error.ErrorCodes;
import com.acadelys.aia.common.security.AuthenticatedUser;
import com.acadelys.aia.common.security.CurrentContext;
import com.acadelys.aia.liveinterview.domain.LiveEvent;
import com.acadelys.aia.liveinterview.domain.LiveInterview;
import com.acadelys.aia.liveinterview.domain.LiveParticipant;
import com.acadelys.aia.liveinterview.domain.ParticipantType;
import com.acadelys.aia.liveinterview.domain.PresenceStatus;
import com.acadelys.aia.liveinterview.infrastructure.LiveEventRepository;
import com.acadelys.aia.liveinterview.infrastructure.LiveInterviewRepository;
import com.acadelys.aia.liveinterview.infrastructure.LiveParticipantRepository;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Participant management for live interviews (P14 §5).
 *
 * <p>Handles joining, leaving, presence updates, and reconnection.</p>
 */
@Service
public class LiveParticipantService {

    private static final Set<PresenceStatus> ACTIVE_PRESENCE = Set.of(
            PresenceStatus.JOINED,
            PresenceStatus.RECONNECTING);

    private final LiveParticipantRepository participantRepository;
    private final LiveInterviewRepository interviewRepository;
    private final LiveEventRepository eventRepository;
    private final AuditService auditService;
    private final CurrentContext currentContext;
    private final Clock clock;

    public LiveParticipantService(LiveParticipantRepository participantRepository,
            LiveInterviewRepository interviewRepository, LiveEventRepository eventRepository,
            AuditService auditService, CurrentContext currentContext, Clock clock) {
        this.participantRepository = participantRepository;
        this.interviewRepository = interviewRepository;
        this.eventRepository = eventRepository;
        this.auditService = auditService;
        this.currentContext = currentContext;
        this.clock = clock;
    }

    /**
     * Joins an interview as an authenticated user (interviewer/observer).
     */
    @Transactional
    public LiveParticipant joinAsUser(String interviewPublicId, String connectionId) {
        AuthenticatedUser user = currentContext.requireUser();
        Long orgId = currentContext.requireOrganization().orgId();
        LocalDateTime now = LocalDateTime.now(clock);

        LiveInterview interview = requireInterview(interviewPublicId, orgId);
        requireActiveInterview(interview);

        LiveParticipant participant = participantRepository
                .findByLiveInterviewIdAndUserId(interview.getId(), user.id())
                .orElseGet(() -> {
                    // Create new observer participant
                    LiveParticipant newParticipant = LiveParticipant.createObserver(
                            interview.getId(), user.id(), user.fullName(), now);
                    return participantRepository.save(newParticipant);
                });

        participant.join(connectionId, now);

        recordEvent(interview.getId(), "PARTICIPANT_JOINED", user.id(), "USER",
                Map.of("participantType", participant.getParticipantType().name(),
                        "displayName", participant.getDisplayName()));

        auditService.recordEntityEvent(AuditActions.LIVE_PARTICIPANT_JOINED, user.id(), orgId,
                "LIVE_INTERVIEW", interview.getPublicId(),
                Map.of("participantType", participant.getParticipantType().name()));

        return participant;
    }

    /**
     * Joins an interview as a candidate (via token authentication).
     */
    @Transactional
    public LiveParticipant joinAsCandidate(String interviewPublicId, Long candidateId,
            String displayName, String connectionId) {
        LocalDateTime now = LocalDateTime.now(clock);

        LiveInterview interview = interviewRepository.findByPublicId(interviewPublicId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, ErrorCodes.RESOURCE_NOT_FOUND,
                        "Live interview not found."));

        requireActiveInterview(interview);

        // Ownership: only the candidate attached to this interview at creation
        // may join. A valid token for another candidate must not create a row.
        LiveParticipant participant = participantRepository
                .findByLiveInterviewIdAndCandidateId(interview.getId(), candidateId)
                .orElseThrow(() -> new AccessDeniedException(
                        "You do not have access to this live interview."));

        participant.join(connectionId, now);

        recordEvent(interview.getId(), "PARTICIPANT_JOINED", null, "CANDIDATE",
                Map.of("participantType", "CANDIDATE", "displayName", displayName));

        auditService.recordEntityEvent(AuditActions.LIVE_PARTICIPANT_JOINED, null, interview.getOrgId(),
                "LIVE_INTERVIEW", interview.getPublicId(),
                Map.of("participantType", "CANDIDATE"));

        return participant;
    }

    /**
     * Leaves an interview.
     */
    @Transactional
    public void leave(String connectionId) {
        LocalDateTime now = LocalDateTime.now(clock);

        Optional<LiveParticipant> participantOpt = participantRepository.findByConnectionId(connectionId);
        if (participantOpt.isEmpty()) {
            return;
        }

        LiveParticipant participant = participantOpt.get();
        participant.leave(now);

        LiveInterview interview = interviewRepository.findById(participant.getLiveInterviewId())
                .orElse(null);

        if (interview != null) {
            recordEvent(interview.getId(), "PARTICIPANT_LEFT",
                    participant.getUserId(), participant.getUserId() != null ? "USER" : "CANDIDATE",
                    Map.of("participantType", participant.getParticipantType().name(),
                            "displayName", participant.getDisplayName()));

            Long actorUserId = participant.getUserId();
            auditService.recordEntityEvent(AuditActions.LIVE_PARTICIPANT_LEFT, actorUserId, interview.getOrgId(),
                    "LIVE_INTERVIEW", interview.getPublicId(),
                    Map.of("participantType", participant.getParticipantType().name()));
        }
    }

    /**
     * Updates presence (heartbeat).
     */
    @Transactional
    public void updatePresence(String connectionId) {
        LocalDateTime now = LocalDateTime.now(clock);

        participantRepository.findByConnectionId(connectionId)
                .ifPresent(participant -> participant.updatePresence(now));
    }

    /**
     * Marks a participant as reconnecting.
     */
    @Transactional
    public void markReconnecting(String connectionId) {
        LocalDateTime now = LocalDateTime.now(clock);

        participantRepository.findByConnectionId(connectionId)
                .ifPresent(participant -> participant.markReconnecting(now));
    }

    /**
     * Reconnects a participant with a new connection ID.
     */
    @Transactional
    public LiveParticipant reconnect(Long participantId, String newConnectionId) {
        LocalDateTime now = LocalDateTime.now(clock);

        LiveParticipant participant = participantRepository.findById(participantId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, ErrorCodes.RESOURCE_NOT_FOUND,
                        "Participant not found."));

        participant.join(newConnectionId, now);

        LiveInterview interview = interviewRepository.findById(participant.getLiveInterviewId())
                .orElse(null);

        if (interview != null) {
            recordEvent(interview.getId(), "PARTICIPANT_RECONNECTED",
                    participant.getUserId(), participant.getUserId() != null ? "USER" : "CANDIDATE",
                    Map.of("participantType", participant.getParticipantType().name()));
        }

        return participant;
    }

    /**
     * Gets active participants for an interview.
     */
    @Transactional(readOnly = true)
    public List<LiveParticipant> getActiveParticipants(Long interviewId) {
        return participantRepository.findByLiveInterviewIdAndPresenceStatusIn(interviewId, ACTIVE_PRESENCE);
    }

    /**
     * Gets all participants for an interview.
     */
    @Transactional(readOnly = true)
    public List<LiveParticipant> getAllParticipants(Long interviewId) {
        return participantRepository.findByLiveInterviewId(interviewId);
    }

    /**
     * Finds a participant by connection ID.
     */
    @Transactional(readOnly = true)
    public Optional<LiveParticipant> findByConnectionId(String connectionId) {
        return participantRepository.findByConnectionId(connectionId);
    }

    /**
     * Counts active participants in an interview.
     */
    @Transactional(readOnly = true)
    public int countActiveParticipants(Long interviewId) {
        return participantRepository.countByLiveInterviewIdAndPresenceStatusIn(interviewId, ACTIVE_PRESENCE);
    }

    private LiveInterview requireInterview(String publicId, Long orgId) {
        return interviewRepository.findByPublicIdAndOrgId(publicId, orgId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, ErrorCodes.RESOURCE_NOT_FOUND,
                        "Live interview not found."));
    }

    private void requireActiveInterview(LiveInterview interview) {
        if (!interview.getStatus().isActive()) {
            throw new ApiException(HttpStatus.CONFLICT, ErrorCodes.CONFLICT,
                    "Cannot join an inactive interview.");
        }
    }

    private void recordEvent(Long interviewId, String eventType, Long actorUserId,
            String actorType, Map<String, Object> payload) {
        String payloadJson = payload.isEmpty() ? null : toJson(payload);
        LiveEvent event = LiveEvent.create(interviewId, eventType, actorUserId, actorType,
                payloadJson, LocalDateTime.now(clock));
        eventRepository.save(event);
    }

    private String toJson(Map<String, Object> map) {
        StringBuilder sb = new StringBuilder("{");
        boolean first = true;
        for (Map.Entry<String, Object> entry : map.entrySet()) {
            if (!first) {
                sb.append(",");
            }
            sb.append("\"").append(entry.getKey()).append("\":\"").append(entry.getValue()).append("\"");
            first = false;
        }
        sb.append("}");
        return sb.toString();
    }
}
