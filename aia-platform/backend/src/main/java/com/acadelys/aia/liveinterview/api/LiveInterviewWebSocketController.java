package com.acadelys.aia.liveinterview.api;

import com.acadelys.aia.common.error.ApiException;
import com.acadelys.aia.common.security.AuthenticatedUser;
import com.acadelys.aia.common.security.OrgContext;
import com.acadelys.aia.common.security.TenantContextHolder;
import com.acadelys.aia.common.security.port.CandidateAccessAuthenticator.CandidateAccess;
import com.acadelys.aia.liveinterview.application.LiveChatService;
import com.acadelys.aia.liveinterview.application.LiveEditorService;
import com.acadelys.aia.liveinterview.application.LiveInterviewService;
import com.acadelys.aia.liveinterview.application.LiveParticipantService;
import com.acadelys.aia.liveinterview.domain.LiveChatMessage;
import com.acadelys.aia.liveinterview.domain.LiveInterview;
import com.acadelys.aia.liveinterview.domain.LiveInterviewStatus;
import com.acadelys.aia.liveinterview.domain.LiveParticipant;
import com.acadelys.aia.liveinterview.infrastructure.LiveWebSocketTenantInterceptor;
import java.security.Principal;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;
import org.springframework.messaging.handler.annotation.DestinationVariable;
import org.springframework.messaging.handler.annotation.MessageExceptionHandler;
import org.springframework.messaging.handler.annotation.MessageMapping;
import org.springframework.messaging.handler.annotation.Payload;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.messaging.simp.annotation.SendToUser;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Controller;

/**
 * WebSocket/STOMP controller for live interview real-time communication (P14 §6).
 *
 * <p>Handles real-time events: participant presence, chat messages, state changes,
 * and WebRTC signaling. All messages are broadcast to the interview room topic.</p>
 *
 * <h3>Topic Structure</h3>
 * <ul>
 *   <li>{@code /topic/live/{interviewId}/state} - Interview state changes</li>
 *   <li>{@code /topic/live/{interviewId}/participants} - Participant presence</li>
 *   <li>{@code /topic/live/{interviewId}/chat} - Chat messages</li>
 *   <li>{@code /topic/live/{interviewId}/signal} - WebRTC signaling</li>
 *   <li>{@code /topic/live/{interviewId}/editor} - Collaborative editor ops</li>
 *   <li>{@code /user/queue/live/errors} - User-specific errors</li>
 * </ul>
 */
@Controller
public class LiveInterviewWebSocketController {

    private static final Set<String> SIGNAL_TYPES = Set.of("offer", "answer", "ice-candidate");
    /** Only used when the candidate row is missing, which create() prevents; existing rows keep their name. */
    private static final String CANDIDATE_FALLBACK_NAME = "Candidate";

    private final LiveInterviewService interviewService;
    private final LiveParticipantService participantService;
    private final LiveChatService chatService;
    private final LiveEditorService editorService;
    private final SimpMessagingTemplate messagingTemplate;
    private final Clock clock;

    public LiveInterviewWebSocketController(LiveInterviewService interviewService,
            LiveParticipantService participantService, LiveChatService chatService,
            LiveEditorService editorService, SimpMessagingTemplate messagingTemplate, Clock clock) {
        this.interviewService = interviewService;
        this.participantService = participantService;
        this.chatService = chatService;
        this.editorService = editorService;
        this.messagingTemplate = messagingTemplate;
        this.clock = clock;
    }

    // ========== Participant Presence ==========

    /**
     * Handles participant joining the interview room.
     */
    @MessageMapping("/live/{interviewId}/join")
    @SendToUser("/queue/live/joined")
    public JoinResponse handleJoin(@DestinationVariable String interviewId,
            SimpMessageHeaderAccessor headerAccessor, Principal principal) {
        AuthenticatedUser user = extractUser(principal);
        String connectionId = headerAccessor.getSessionId();
        return withTenant(user, headerAccessor, () -> {
            LiveParticipant participant = participantService.joinAsUser(interviewId, connectionId);
            LiveInterview interview = interviewService.getByPublicId(interviewId);

            // Broadcast participant joined to room
            broadcastParticipants(interviewId);

            return new JoinResponse(
                    interview.getPublicId(),
                    interview.getStatus(),
                    interview.getCurrentStepId(),
                    interview.elapsedMillis(LocalDateTime.now(clock)),
                    interview.remainingMillis(LocalDateTime.now(clock)),
                    participant.getId(),
                    participant.getParticipantType().name());
        });
    }

    /**
     * Joins the room as the candidate authenticated by invitation token.
     *
     * <p>The candidate identity comes only from the CONNECT principal, never
     * from the payload, and {@link LiveParticipantService#joinAsCandidate}
     * accepts only the candidate attached to this interview at creation.</p>
     */
    @MessageMapping("/live/{interviewId}/candidate-join")
    @SendToUser("/queue/live/joined")
    public JoinResponse handleCandidateJoin(@DestinationVariable String interviewId,
            SimpMessageHeaderAccessor headerAccessor, Principal principal) {
        CandidateAccess candidate = extractCandidate(principal);
        String connectionId = headerAccessor.getSessionId();
        LiveParticipant participant = participantService.joinAsCandidate(interviewId,
                candidate.candidateId(), CANDIDATE_FALLBACK_NAME, connectionId);
        LiveInterview interview = interviewService.getByPublicId(interviewId);

        broadcastParticipants(interviewId);

        return new JoinResponse(
                interview.getPublicId(),
                interview.getStatus(),
                interview.getCurrentStepId(),
                interview.elapsedMillis(LocalDateTime.now(clock)),
                interview.remainingMillis(LocalDateTime.now(clock)),
                participant.getId(),
                participant.getParticipantType().name());
    }

    /**
     * Leaves an interview.
     */
    @MessageMapping("/live/{interviewId}/leave")
    public void handleLeave(@DestinationVariable String interviewId,
            SimpMessageHeaderAccessor headerAccessor) {
        String connectionId = headerAccessor.getSessionId();
        participantService.leave(connectionId);

        // Broadcast participant left to room
        broadcastParticipants(interviewId);
    }

    /**
     * Handles presence heartbeat.
     */
    @MessageMapping("/live/{interviewId}/heartbeat")
    public void handleHeartbeat(@DestinationVariable String interviewId,
            SimpMessageHeaderAccessor headerAccessor) {
        String connectionId = headerAccessor.getSessionId();
        participantService.updatePresence(connectionId);
    }

    // ========== Chat ==========

    /**
     * Handles chat message from a user.
     */
    @MessageMapping("/live/{interviewId}/chat")
    public void handleChat(@DestinationVariable String interviewId,
            @Payload ChatPayload payload, SimpMessageHeaderAccessor headerAccessor,
            Principal principal) {
        LiveChatMessage message;
        if (isCandidate(principal)) {
            CandidateAccess candidate = extractCandidate(principal);
            message = chatService.sendAsCandidate(interviewId, candidate.candidateId(),
                    CANDIDATE_FALLBACK_NAME, payload.message());
        } else {
            AuthenticatedUser user = extractUser(principal);
            message = withTenant(user, headerAccessor,
                    () -> chatService.sendAsUser(interviewId, payload.message()));
        }

            // Broadcast to room
            messagingTemplate.convertAndSend("/topic/live/" + interviewId + "/chat",
                    new ChatBroadcast(
                            message.getPublicId(),
                            message.getSenderType(),
                            message.getSenderDisplay(),
                            message.getMessage(),
                            message.getCreatedAt().toString()));
    }

    // ========== WebRTC Signaling ==========

    /**
     * Handles WebRTC offer/answer/ICE candidate signaling.
     */
    @MessageMapping("/live/{interviewId}/signal")
    public void handleSignal(@DestinationVariable String interviewId,
            @Payload SignalPayload payload, SimpMessageHeaderAccessor headerAccessor,
            Principal principal) {
        if (!SIGNAL_TYPES.contains(payload.type())) {
            throw new IllegalArgumentException("Unsupported signal type: " + payload.type());
        }

        // Resolve the sender's participant id so clients can correlate peers.
        Long fromParticipantId = participantService.findByConnectionId(headerAccessor.getSessionId())
                .map(LiveParticipant::getId)
                .orElse(null);
        Long fromUserId = isCandidate(principal)
                ? extractCandidate(principal).candidateId()
                : extractUser(principal).id();
        String displayName = isCandidate(principal)
                ? CANDIDATE_FALLBACK_NAME
                : extractUser(principal).fullName();

        // Broadcast signal to room (peer-to-peer negotiation)
        messagingTemplate.convertAndSend("/topic/live/" + interviewId + "/signal",
                new SignalBroadcast(
                        fromUserId,
                        fromParticipantId,
                        displayName,
                        payload.type(),
                        payload.targetParticipantId(),
                        payload.data()));
    }

    // ========== Collaborative Editor ==========

    /**
     * Applies one collaborative-editing op to the shared document and
     * broadcasts the applied op to the room.
     */
    @MessageMapping("/live/{interviewId}/editor")
    public void handleEditorOp(@DestinationVariable String interviewId,
            @Payload EditorOpPayload payload, SimpMessageHeaderAccessor headerAccessor,
            Principal principal) {
        Long fromParticipantId = participantService.findByConnectionId(headerAccessor.getSessionId())
                .map(LiveParticipant::getId)
                .orElse(null);
        LiveEditorService.AppliedOp applied;
        if (isCandidate(principal)) {
            CandidateAccess candidate = extractCandidate(principal);
            applied = editorService.applyCandidateOp(interviewId, payload.clientOpId(),
                    payload.from(), payload.to(), payload.insert(), candidate.candidateId(),
                    CANDIDATE_FALLBACK_NAME, fromParticipantId);
        } else {
            AuthenticatedUser user = extractUser(principal);
            applied = withTenant(user, headerAccessor, () -> editorService.applyOp(interviewId,
                    payload.clientOpId(), payload.from(), payload.to(), payload.insert(),
                    user, fromParticipantId));
        }

            messagingTemplate.convertAndSend("/topic/live/" + interviewId + "/editor",
                    new EditorOpBroadcast(
                            applied.opSequence(),
                            applied.clientOpId(),
                            applied.fromParticipantId(),
                            applied.editorDisplayName(),
                            applied.from(),
                            applied.to(),
                            applied.insert(),
                            applied.appliedAt().toString()));
    }

    // ========== State Sync ==========

    /**
     * Requests current interview state (for reconnection).
     */
    @MessageMapping("/live/{interviewId}/sync")
    @SendToUser("/queue/live/state")
    public StateSyncResponse handleSync(@DestinationVariable String interviewId,
            SimpMessageHeaderAccessor headerAccessor, Principal principal) {
        AuthenticatedUser user = extractUser(principal);
        return withTenant(user, headerAccessor, () -> {
            LiveInterview interview = interviewService.getByPublicId(interviewId);
            List<LiveParticipant> participants = participantService.getActiveParticipants(interview.getId());
            LocalDateTime now = LocalDateTime.now(clock);

            return new StateSyncResponse(
                    interview.getPublicId(),
                    interview.getStatus(),
                    interview.getCurrentStepId(),
                    interview.elapsedMillis(now),
                    interview.remainingMillis(now),
                    now.toString(),
                    participants.stream()
                            .map(p -> new ParticipantInfo(p.getId(), p.getParticipantType().name(),
                                    p.getDisplayName(), p.getPresenceStatus().name()))
                            .toList());
        });
    }

    /**
     * Reports a refused frame to the sender only, so a client can tell "not
     * allowed" apart from a dropped connection. The message is deliberately
     * generic for anything that is not an API error.
     */
    @MessageExceptionHandler
    @SendToUser("/queue/live/errors")
    public ErrorPayload handleFrameError(Exception exception) {
        String message = exception instanceof ApiException apiException
                ? apiException.getMessage()
                : "The live interview request was refused.";
        return new ErrorPayload(message);
    }

    // ========== Broadcast Helpers ==========

    /**
     * Broadcasts interview state change to all participants.
     */
    public void broadcastStateChange(String interviewId, LiveInterview interview) {
        LocalDateTime now = LocalDateTime.now(clock);
        messagingTemplate.convertAndSend("/topic/live/" + interviewId + "/state",
                new StateBroadcast(
                        interview.getStatus(),
                        interview.getCurrentStepId(),
                        interview.elapsedMillis(now),
                        interview.remainingMillis(now),
                        now.toString()));
    }

    /**
     * Broadcasts participant list update to all participants.
     */
    public void broadcastParticipants(String interviewId) {
        LiveInterview interview = interviewService.getByPublicId(interviewId);
        List<LiveParticipant> participants = participantService.getActiveParticipants(interview.getId());

        messagingTemplate.convertAndSend("/topic/live/" + interviewId + "/participants",
                new ParticipantsBroadcast(
                        participants.stream()
                                .map(p -> new ParticipantInfo(p.getId(), p.getParticipantType().name(),
                                        p.getDisplayName(), p.getPresenceStatus().name()))
                                .toList()));
    }

    private AuthenticatedUser extractUser(Principal principal) {
        if (principal instanceof UsernamePasswordAuthenticationToken token
                && token.getPrincipal() instanceof AuthenticatedUser user) {
            return user;
        }
        throw new IllegalStateException("User not authenticated");
    }

    private CandidateAccess extractCandidate(Principal principal) {
        if (principal instanceof UsernamePasswordAuthenticationToken token
                && token.getPrincipal() instanceof CandidateAccess candidate) {
            return candidate;
        }
        throw new AccessDeniedException("Candidate invitation required for this live interview frame.");
    }

    private boolean isCandidate(Principal principal) {
        return principal instanceof UsernamePasswordAuthenticationToken token
                && token.getPrincipal() instanceof CandidateAccess;
    }

    /**
     * Runs a live-interview handler with the tenant context resolved by
     * {@link LiveWebSocketTenantInterceptor} installed as the
     * {@link TenantContextHolder thread-local} and the user's role permissions
     * as Spring Security authorities, mirroring what the HTTP
     * {@code OrganizationContextFilter} does for REST requests. WebSocket
     * service calls rely on those contexts ({@code CurrentContext}).
     *
     * <p>The interceptor attaches the {@link OrgContext} as a message header
     * (channel interceptors and handlers run on different threads); this
     * method only installs and cleans up the thread-locals for the duration
     * of the action.</p>
     */
    private <T> T withTenant(AuthenticatedUser user, SimpMessageHeaderAccessor headerAccessor,
            Supplier<T> action) {
        if (headerAccessor.getUser() == null) {
            throw new AccessDeniedException("User not authenticated for live interview frame.");
        }
        Object raw = headerAccessor.getHeader(LiveWebSocketTenantInterceptor.TENANT_CONTEXT_HEADER);
        if (!(raw instanceof OrgContext orgContext)) {
            throw new AccessDeniedException("No organization context for this live interview frame.");
        }
        try {
            TenantContextHolder.set(orgContext);
            SecurityContextHolder.getContext().setAuthentication(
                    new UsernamePasswordAuthenticationToken(user, null,
                            orgContext.permissions().stream()
                                    .map(permission -> new SimpleGrantedAuthority(permission.name()))
                                    .toList()));
            return action.get();
        } finally {
            TenantContextHolder.clear();
            SecurityContextHolder.clearContext();
        }
    }

    // ========== Message Records ==========

    public record ChatPayload(String message) {
    }

    public record ErrorPayload(String message) {
    }

    public record SignalPayload(String type, Long targetParticipantId, String data) {
    }

    public record JoinResponse(
            String interviewId,
            LiveInterviewStatus status,
            Long currentStepId,
            long elapsedMs,
            long remainingMs,
            Long participantId,
            String participantType
    ) {
    }

    public record ChatBroadcast(
            String id,
            String senderType,
            String senderDisplay,
            String message,
            String timestamp
    ) {
    }

    public record SignalBroadcast(
            Long fromUserId,
            Long fromParticipantId,
            String fromDisplayName,
            String type,
            Long targetParticipantId,
            String data
    ) {
    }

    public record EditorOpPayload(
            String clientOpId,
            String type,
            int from,
            int to,
            String insert
    ) {
    }

    public record EditorOpBroadcast(
            long opSequence,
            String clientOpId,
            Long fromParticipantId,
            String editorDisplayName,
            int from,
            int to,
            String insert,
            String appliedAt
    ) {
    }

    public record StateBroadcast(
            LiveInterviewStatus status,
            Long currentStepId,
            long elapsedMs,
            long remainingMs,
            String serverTime
    ) {
    }

    public record StateSyncResponse(
            String interviewId,
            LiveInterviewStatus status,
            Long currentStepId,
            long elapsedMs,
            long remainingMs,
            String serverTime,
            List<ParticipantInfo> participants
    ) {
    }

    public record ParticipantsBroadcast(List<ParticipantInfo> participants) {
    }

    public record ParticipantInfo(
            Long id,
            String type,
            String displayName,
            String presenceStatus
    ) {
    }
}
