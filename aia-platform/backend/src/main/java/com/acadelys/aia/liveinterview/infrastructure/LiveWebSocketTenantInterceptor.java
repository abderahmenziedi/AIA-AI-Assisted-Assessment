package com.acadelys.aia.liveinterview.infrastructure;

import com.acadelys.aia.common.security.AuthenticatedUser;
import com.acadelys.aia.common.security.OrgContext;
import com.acadelys.aia.common.security.port.MembershipDirectory;
import com.acadelys.aia.liveinterview.domain.LiveInterview;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.stereotype.Component;

/**
 * Tenant (organization) context for live-interview STOMP frames.
 *
 * <p>HTTP requests are scoped through {@code /api/v1/orgs/{orgId}/**} by
 * {@code OrganizationContextFilter}; WebSocket destinations carry no URL path,
 * only the room id. This interceptor derives the tenant from the interview
 * itself: it loads the interview by public id, resolves the authenticated
 * user's ACTIVE membership in the interview's organization, and</p>
 *
 * <ul>
 *   <li>rejects the frame (STOMP ERROR) when no membership exists, without
 *       distinguishing "unknown interview" from "no access" — ids cannot be
 *       enumerated;</li>
 *   <li>attaches the resolved {@link OrgContext} to the message as a
 *       non-native header so handlers can install the thread-local tenant
 *       context around service calls.</li>
 * </ul>
 *
 * <p>Channel interceptors run on the connection thread, while
 * {@code @MessageMapping} handlers run on the inbound-channel executor
 * thread, so the context travels on the message rather than a thread-local.</p>
 *
 * <p>Must be registered AFTER {@code WebSocketAuthChannelInterceptor}, which
 * attaches the authenticated principal that this interceptor requires.</p>
 */
@Component
public class LiveWebSocketTenantInterceptor implements ChannelInterceptor {

    /** Message header carrying the resolved OrgContext to the handler. */
    public static final String TENANT_CONTEXT_HEADER = "aia.live.tenantContext";

    /** Matches /app/live/{interviewPublicId}/... and /topic/live/{interviewPublicId}/... */
    private static final Pattern LIVE_DESTINATION =
            Pattern.compile("^/(?:app|topic)/live/([^/]+)(?:/.*)?$");

    private final LiveInterviewRepository liveInterviewRepository;
    private final MembershipDirectory membershipDirectory;

    public LiveWebSocketTenantInterceptor(LiveInterviewRepository liveInterviewRepository,
            MembershipDirectory membershipDirectory) {
        this.liveInterviewRepository = liveInterviewRepository;
        this.membershipDirectory = membershipDirectory;
    }

    @Override
    public Message<?> preSend(Message<?> message, MessageChannel channel) {
        StompHeaderAccessor accessor = StompHeaderAccessor.getAccessor(message, StompHeaderAccessor.class);
        if (accessor == null) {
            return message;
        }
        StompCommand command = accessor.getCommand();
        if (command != StompCommand.SUBSCRIBE && command != StompCommand.SEND) {
            return message;
        }
        if (accessor.getUser() == null) {
            // Unauthenticated frames are already rejected by the auth interceptor.
            return message;
        }
        if (accessor.getUser() instanceof UsernamePasswordAuthenticationToken token
                && token.getPrincipal() instanceof AuthenticatedUser user) {
            String destination = accessor.getDestination();
            if (destination == null) {
                return message;
            }
            Matcher matcher = LIVE_DESTINATION.matcher(destination);
            if (!matcher.matches()) {
                return message;
            }
            OrgContext context = resolveContext(user, matcher.group(1));
            if (context == null) {
                throw new AccessDeniedException("You do not have access to this live interview.");
            }
            accessor.setHeader(TENANT_CONTEXT_HEADER, context);
        }
        return message;
    }

    private OrgContext resolveContext(AuthenticatedUser user, String interviewPublicId) {
        LiveInterview interview = liveInterviewRepository.findByPublicId(interviewPublicId).orElse(null);
        if (interview == null) {
            return null;
        }
        return membershipDirectory.resolveContextByOrgId(user.id(), interview.getOrgId()).orElse(null);
    }
}