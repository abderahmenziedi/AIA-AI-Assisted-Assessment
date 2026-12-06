package com.acadelys.aia.infrastructure.websocket;

import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.messaging.simp.config.ChannelRegistration;
import org.springframework.messaging.simp.config.MessageBrokerRegistry;
import org.springframework.web.socket.config.annotation.EnableWebSocketMessageBroker;
import org.springframework.web.socket.config.annotation.StompEndpointRegistry;
import org.springframework.web.socket.config.annotation.WebSocketMessageBrokerConfigurer;

import com.acadelys.aia.liveinterview.infrastructure.LiveWebSocketTenantInterceptor;

/**
 * WebSocket/STOMP foundation (architecture doc §15, ADR-5).
 *
 * <p>Single endpoint {@code /ws}; simple in-memory broker for now, designed
 * so a Redis/RabbitMQ relay can replace it without client changes. Topic
 * families and payload conventions are documented in
 * {@link WebSocketDestinations}.</p>
 *
 * <p>Until authentication exists (phase P1), the inbound channel interceptor
 * denies every SUBSCRIBE/SEND frame — no wildcard or anonymous subscriptions
 * are possible.</p>
 */
@Configuration
@EnableWebSocketMessageBroker
public class WebSocketConfig implements WebSocketMessageBrokerConfigurer {

    private final List<String> allowedOrigins;
    private final WebSocketAuthChannelInterceptor authChannelInterceptor;
    private final LiveWebSocketTenantInterceptor tenantChannelInterceptor;

    public WebSocketConfig(
            @Value("${aia.cors.allowed-origins}") List<String> allowedOrigins,
            WebSocketAuthChannelInterceptor authChannelInterceptor,
            LiveWebSocketTenantInterceptor tenantChannelInterceptor) {
        this.allowedOrigins = List.copyOf(allowedOrigins);
        this.authChannelInterceptor = authChannelInterceptor;
        this.tenantChannelInterceptor = tenantChannelInterceptor;
    }

    @Override
    public void registerStompEndpoints(StompEndpointRegistry registry) {
        registry.addEndpoint("/ws")
                .setAllowedOrigins(allowedOrigins.toArray(String[]::new));
    }

    @Override
    public void configureMessageBroker(MessageBrokerRegistry registry) {
        registry.enableSimpleBroker(WebSocketDestinations.TOPIC_PREFIX, WebSocketDestinations.QUEUE_PREFIX);
        registry.setApplicationDestinationPrefixes(WebSocketDestinations.APP_PREFIX);
        registry.setUserDestinationPrefix(WebSocketDestinations.USER_PREFIX);
    }

    @Override
    public void configureClientInboundChannel(ChannelRegistration registration) {
        registration.interceptors(authChannelInterceptor, tenantChannelInterceptor);
    }
}
