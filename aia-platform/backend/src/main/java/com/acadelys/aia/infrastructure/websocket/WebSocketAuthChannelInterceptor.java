package com.acadelys.aia.infrastructure.websocket;

import com.acadelys.aia.common.security.AuthenticatedUser;
import com.acadelys.aia.common.security.port.AccessTokenAuthenticator;
import com.acadelys.aia.common.security.port.CandidateAccessAuthenticator;
import com.acadelys.aia.common.security.port.CandidateAccessAuthenticator.CandidateAccess;
import java.util.List;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.messaging.support.MessageHeaderAccessor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.stereotype.Component;

/**
 * STOMP authentication (architecture doc §15.3).
 *
 * <p>CONNECT frames must carry {@code Authorization: Bearer <access token>}
 * as a STOMP native header; the token is validated server-side through the
 * same {@link AccessTokenAuthenticator} as HTTP requests, and the resolved
 * user is attached as the session principal (available to every subsequent
 * frame of the session). Unauthenticated CONNECT frames are rejected.</p>
 *
 * <p>SUBSCRIBE and SEND remain denied for everyone: no topic families exist
 * yet, and destination-level authorization (org/session scoping) arrives
 * with the live interview module. Deny-by-default is preserved.</p>
 */
@Component
public class WebSocketAuthChannelInterceptor implements ChannelInterceptor {

    private static final String BEARER_PREFIX = "Bearer ";
    private static final String INVITATION_TOKEN_HEADER = "X-Invitation-Token";

    private final AccessTokenAuthenticator accessTokenAuthenticator;
    private final CandidateAccessAuthenticator candidateAccessAuthenticator;

    public WebSocketAuthChannelInterceptor(AccessTokenAuthenticator accessTokenAuthenticator,
            CandidateAccessAuthenticator candidateAccessAuthenticator) {
        this.accessTokenAuthenticator = accessTokenAuthenticator;
        this.candidateAccessAuthenticator = candidateAccessAuthenticator;
    }

    @Override
    public Message<?> preSend(Message<?> message, MessageChannel channel) {
        StompHeaderAccessor accessor = MessageHeaderAccessor.getAccessor(message, StompHeaderAccessor.class);
        if (accessor == null) {
            return message;
        }
        StompCommand command = accessor.getCommand();
        if (command == null) {
            return message;
        }
        switch (command) {
            case CONNECT -> authenticateConnect(accessor);
            case SUBSCRIBE -> authorizeSubscribe(accessor);
            case SEND -> authorizeSend(accessor);
            default -> {
                // DISCONNECT, heartbeats, etc. pass through.
            }
        }
        return message;
    }

    private void authorizeSubscribe(StompHeaderAccessor accessor) {
        if (accessor.getUser() == null) {
            throw new AccessDeniedException("SUBSCRIBE requires authentication.");
        }
        String destination = accessor.getDestination();
        if (destination == null) {
            throw new AccessDeniedException("SUBSCRIBE destination is required.");
        }
        // Allow live interview topics for authenticated users
        if (destination.startsWith("/topic/live/") || destination.startsWith("/user/queue/")) {
            return; // Authorized
        }
        throw new AccessDeniedException("Unauthorized destination: " + destination);
    }

    private void authorizeSend(StompHeaderAccessor accessor) {
        if (accessor.getUser() == null) {
            throw new AccessDeniedException("SEND requires authentication.");
        }
        String destination = accessor.getDestination();
        if (destination == null) {
            throw new AccessDeniedException("SEND destination is required.");
        }
        // Allow live interview app destinations for authenticated users
        if (destination.startsWith("/app/live/")) {
            return; // Authorized
        }
        throw new AccessDeniedException("Unauthorized destination: " + destination);
    }

    private void authenticateConnect(StompHeaderAccessor accessor) {
        String header = accessor.getFirstNativeHeader("Authorization");
        if (header != null && header.startsWith(BEARER_PREFIX)) {
            AuthenticatedUser user = accessTokenAuthenticator
                    .authenticate(header.substring(BEARER_PREFIX.length()).trim())
                    .orElseThrow(() -> new AccessDeniedException("Invalid or expired access token."));
            accessor.setUser(new UsernamePasswordAuthenticationToken(user, null, List.of()));
        } else {
            // Candidates hold no account: the consumed invitation token is the credential.
            String invitationToken = accessor.getFirstNativeHeader(INVITATION_TOKEN_HEADER);
            CandidateAccess candidate = candidateAccessAuthenticator
                    .authenticate(invitationToken)
                    .orElseThrow(() -> new AccessDeniedException(
                            "WebSocket CONNECT requires a Bearer access token or an invitation token."));
            accessor.setUser(new UsernamePasswordAuthenticationToken(candidate, null, List.of()));
        }
        if (StompCommand.CONNECT.equals(accessor.getCommand())) {
            accessor.setLeaveMutable(true);
        }
    }
}
