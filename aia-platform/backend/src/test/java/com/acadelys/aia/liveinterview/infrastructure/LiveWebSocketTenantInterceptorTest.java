package com.acadelys.aia.liveinterview.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.acadelys.aia.common.security.AuthenticatedUser;
import com.acadelys.aia.common.security.OrgContext;
import com.acadelys.aia.common.security.Permission;
import com.acadelys.aia.common.security.port.MembershipDirectory;
import com.acadelys.aia.liveinterview.domain.LiveInterview;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;

/**
 * Live-interview STOMP tenant resolution: frames to {@code /app/live/...} and
 * {@code /topic/live/...} are resolved against the interview's organization
 * membership, rejected without enumeration, and annotated with the resolved
 * {@link OrgContext} for the handler thread.
 */
class LiveWebSocketTenantInterceptorTest {

    private static final long ORG_ID = 7L;
    private static final String INTERVIEW_ID = "01M2BBA6DYAXEKX2EPAADH54TZ";
    private static final String OTHER_INTERVIEW_ID = "01M2BBA6DYAXEKX2EPAADH54U0";
    private static final AuthenticatedUser USER =
            new AuthenticatedUser(1L, "01ARZ3NDEKTSV4RRFFQ69G5FAV", "member@example.com", "Member", false);

    private static final OrgContext ORG_CONTEXT = new OrgContext(
            ORG_ID, "01M2BB8PXF040TFJ1BHBH7Q10J", "Alice Recruiter's Workspace", "OWNER",
            Set.of(Permission.LIVE_INTERVIEW_READ, Permission.LIVE_INTERVIEW_MANAGE));

    private LiveInterviewRepository interviewRepository;
    private MembershipDirectory membershipDirectory;
    private LiveWebSocketTenantInterceptor interceptor;
    private final MessageChannel channel = mock(MessageChannel.class);

    @BeforeEach
    void setUp() {
        interviewRepository = mock(LiveInterviewRepository.class);
        membershipDirectory = mock(MembershipDirectory.class);
        interceptor = new LiveWebSocketTenantInterceptor(interviewRepository, membershipDirectory);
    }

    private Message<byte[]> frame(StompCommand command, String destination, AuthenticatedUser user) {
        StompHeaderAccessor accessor = StompHeaderAccessor.create(command);
        if (destination != null) {
            accessor.setDestination(destination);
        }
        if (user != null) {
            accessor.setUser(new UsernamePasswordAuthenticationToken(user, null, List.of()));
        }
        accessor.setLeaveMutable(true);
        return MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());
    }

    private void memberOfInterviewOrg() {
        LiveInterview interview = mock(LiveInterview.class);
        when(interview.getOrgId()).thenReturn(ORG_ID);
        when(interviewRepository.findByPublicId(INTERVIEW_ID)).thenReturn(Optional.of(interview));
        when(membershipDirectory.resolveContextByOrgId(USER.id(), ORG_ID)).thenReturn(Optional.of(ORG_CONTEXT));
    }

    @Test
    void sendToLiveRoomAsMemberAttachesTenantHeader() {
        memberOfInterviewOrg();

        Message<?> result = interceptor.preSend(frame(StompCommand.SEND, "/app/live/" + INTERVIEW_ID + "/join", USER), channel);

        StompHeaderAccessor accessor = StompHeaderAccessor.wrap(result);
        assertThat(accessor.getHeader(LiveWebSocketTenantInterceptor.TENANT_CONTEXT_HEADER))
                .isSameAs(ORG_CONTEXT);
        verify(membershipDirectory).resolveContextByOrgId(USER.id(), ORG_ID);
    }

    @Test
    void subscribeToLiveRoomAsMemberIsAllowed() {
        memberOfInterviewOrg();

        Message<?> result = interceptor.preSend(
                frame(StompCommand.SUBSCRIBE, "/topic/live/" + INTERVIEW_ID + "/state", USER), channel);

        StompHeaderAccessor accessor = StompHeaderAccessor.wrap(result);
        assertThat(accessor.getHeader(LiveWebSocketTenantInterceptor.TENANT_CONTEXT_HEADER))
                .isSameAs(ORG_CONTEXT);
    }

    @Test
    void sendToLiveRoomWithoutMembershipIsRejected() {
        LiveInterview interview = mock(LiveInterview.class);
        when(interview.getOrgId()).thenReturn(ORG_ID);
        when(interviewRepository.findByPublicId(INTERVIEW_ID)).thenReturn(Optional.of(interview));
        when(membershipDirectory.resolveContextByOrgId(USER.id(), ORG_ID)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> interceptor.preSend(
                frame(StompCommand.SEND, "/app/live/" + INTERVIEW_ID + "/join", USER), channel))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void sendToUnknownInterviewIsRejectedWithoutEnumeration() {
        when(interviewRepository.findByPublicId(OTHER_INTERVIEW_ID)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> interceptor.preSend(
                frame(StompCommand.SEND, "/app/live/" + OTHER_INTERVIEW_ID + "/join", USER), channel))
                .isInstanceOf(AccessDeniedException.class);
        verify(membershipDirectory, never()).resolveContextByOrgId(eq(USER.id()), any());
    }

    @Test
    void subscribeToUnknownInterviewIsRejected() {
        when(interviewRepository.findByPublicId(OTHER_INTERVIEW_ID)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> interceptor.preSend(
                frame(StompCommand.SUBSCRIBE, "/topic/live/" + OTHER_INTERVIEW_ID + "/state", USER), channel))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void nonLiveDestinationPassesThroughWithoutTenantLookup() {
        Message<?> result = interceptor.preSend(
                frame(StompCommand.SEND, "/app/sessions/abc/run", USER), channel);

        StompHeaderAccessor accessor = StompHeaderAccessor.wrap(result);
        verifyNoInteractions(interviewRepository, membershipDirectory);
        assertThat(accessor.getHeader(LiveWebSocketTenantInterceptor.TENANT_CONTEXT_HEADER)).isNull();
    }

    @Test
    void frameWithoutAuthenticatedUserPassesThrough() {
        // The auth interceptor runs first and already rejects unauthenticated frames.
        Message<?> result = interceptor.preSend(
                frame(StompCommand.SEND, "/app/live/" + INTERVIEW_ID + "/join", null), channel);

        verifyNoInteractions(interviewRepository, membershipDirectory);
        assertThat(result).isNotNull();
    }
}