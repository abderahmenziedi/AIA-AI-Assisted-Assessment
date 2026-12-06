package com.acadelys.aia.infrastructure.websocket;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.acadelys.aia.common.security.AuthenticatedUser;
import com.acadelys.aia.common.security.port.AccessTokenAuthenticator;
import com.acadelys.aia.common.security.port.CandidateAccessAuthenticator;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;

/**
 * WebSocket CONNECT authentication: unauthenticated CONNECT frames are
 * rejected, valid tokens attach the user to the session, and SUBSCRIBE/SEND
 * remain denied until topic authorization exists.
 */
class WebSocketAuthChannelInterceptorTest {

    private static final AuthenticatedUser USER =
            new AuthenticatedUser(1L, "01ARZ3NDEKTSV4RRFFQ69G5FAV", "ws@example.com", "Ws User", false);

    private AccessTokenAuthenticator authenticator;
    private WebSocketAuthChannelInterceptor interceptor;
    private final MessageChannel channel = mock(MessageChannel.class);

    @BeforeEach
    void setUp() {
        authenticator = mock(AccessTokenAuthenticator.class);
        interceptor = new WebSocketAuthChannelInterceptor(authenticator, mock(CandidateAccessAuthenticator.class));
    }

    private Message<byte[]> frame(StompCommand command, String authorizationHeader) {
        StompHeaderAccessor accessor = StompHeaderAccessor.create(command);
        if (authorizationHeader != null) {
            accessor.setNativeHeader("Authorization", authorizationHeader);
        }
        accessor.setLeaveMutable(true);
        return MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());
    }

    @Test
    void connectWithoutTokenIsRejected() {
        Message<byte[]> connect = frame(StompCommand.CONNECT, null);

        assertThatThrownBy(() -> interceptor.preSend(connect, channel))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void connectWithInvalidTokenIsRejected() {
        when(authenticator.authenticate(anyString())).thenReturn(Optional.empty());
        Message<byte[]> connect = frame(StompCommand.CONNECT, "Bearer bad-token");

        assertThatThrownBy(() -> interceptor.preSend(connect, channel))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void connectWithValidTokenAttachesTheUserToTheSession() {
        when(authenticator.authenticate("good-token")).thenReturn(Optional.of(USER));
        Message<byte[]> connect = frame(StompCommand.CONNECT, "Bearer good-token");

        Message<?> result = interceptor.preSend(connect, channel);

        StompHeaderAccessor accessor = StompHeaderAccessor.wrap(result);
        assertThat(accessor.getUser()).isInstanceOf(Authentication.class);
        assertThat(((Authentication) accessor.getUser()).getPrincipal()).isEqualTo(USER);
    }

    @Test
    void subscribeAndSendRemainDeniedEvenWhenAuthenticated() {
        Message<byte[]> subscribe = frame(StompCommand.SUBSCRIBE, "Bearer good-token");
        Message<byte[]> send = frame(StompCommand.SEND, "Bearer good-token");

        assertThatThrownBy(() -> interceptor.preSend(subscribe, channel))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> interceptor.preSend(send, channel))
                .isInstanceOf(AccessDeniedException.class);
    }
}
