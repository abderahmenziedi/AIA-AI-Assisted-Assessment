package com.acadelys.aia.ai.infrastructure;

import java.time.Duration;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

/**
 * The dedicated LLM HTTP client (phase P12): explicit connect/read timeouts
 * so a hanging provider can never block request threads indefinitely.
 */
@Configuration
public class LlmClientConfig {

    @Bean
    @Qualifier("llmRestClient")
    RestClient llmRestClient(RestClient.Builder builder, LlmProperties properties) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofMillis(properties.connectTimeoutMs()));
        factory.setReadTimeout(Duration.ofMillis(properties.readTimeoutMs()));
        return builder
                .requestFactory(factory)
                .baseUrl(properties.baseUrl())
                .build();
    }
}
