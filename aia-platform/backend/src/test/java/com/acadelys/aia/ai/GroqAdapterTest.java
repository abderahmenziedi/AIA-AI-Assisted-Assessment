package com.acadelys.aia.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.acadelys.aia.ai.application.LlmException;
import com.acadelys.aia.ai.infrastructure.GroqAdapter;
import com.acadelys.aia.ai.infrastructure.LlmProperties;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

/**
 * Groq adapter failure mapping (P12): every upstream or configuration
 * failure becomes a categorized {@link LlmException} — the deterministic
 * workflow degrades gracefully instead of breaking. The API key is only
 * ever sent as an Authorization header.
 */
class GroqAdapterTest {

    private static final LlmProperties ENABLED = new LlmProperties(true, "test-key",
            "llama-3.3-70b-versatile", "https://api.groq.com/openai/v1",
            5000, 25000, 1200, 0.2);

    private GroqAdapter adapter;
    private MockRestServiceServer server;

    private GroqAdapter adapterWithMockServer(LlmProperties properties) {
        RestClient.Builder builder = RestClient.builder().baseUrl(properties.baseUrl());
        server = MockRestServiceServer.bindTo(builder).build();
        adapter = new GroqAdapter(properties, new ObjectMapper(), builder.build());
        return adapter;
    }

    @Test
    void disabledConfigurationFailsClosed() {
        LlmProperties disabled = new LlmProperties(false, "test-key",
                "model", "https://api.groq.com/openai/v1", 5000, 25000, 1200, 0.2);
        GroqAdapter disabledAdapter =
                new GroqAdapter(disabled, new ObjectMapper(), RestClient.builder().build());
        assertThatThrownBy(() -> disabledAdapter.completeJson("test", "s", "u"))
                .isInstanceOf(LlmException.class)
                .extracting(e -> ((LlmException) e).kind())
                .isEqualTo(LlmException.Kind.DISABLED);
    }

    @Test
    void enabledWithoutKeyIsMisconfigured() {
        LlmProperties noKey = new LlmProperties(true, " ",
                "model", "https://api.groq.com/openai/v1", 5000, 25000, 1200, 0.2);
        GroqAdapter noKeyAdapter =
                new GroqAdapter(noKey, new ObjectMapper(), RestClient.builder().build());
        assertThatThrownBy(() -> noKeyAdapter.completeJson("test", "s", "u"))
                .isInstanceOf(LlmException.class)
                .extracting(e -> ((LlmException) e).kind())
                .isEqualTo(LlmException.Kind.MISCONFIGURED);
    }

    @Test
    void successfulCompletionReturnsTheMessageContent() {
        GroqAdapter underTest = adapterWithMockServer(ENABLED);
        server.expect(requestTo("https://api.groq.com/openai/v1/chat/completions"))
                .andExpect(header("Authorization", "Bearer test-key"))
                .andRespond(withSuccess(
                        "{\"choices\": [{\"message\": {\"content\": \"{\\\"ok\\\": true}\"}}]}",
                        MediaType.APPLICATION_JSON));
        String content = underTest.completeJson("test", "system", "user");
        assertThat(content).isEqualTo("{\"ok\": true}");
        server.verify();
    }

    @Test
    void upstreamRateLimitIsCategorized() {
        GroqAdapter underTest = adapterWithMockServer(ENABLED);
        server.expect(requestTo("https://api.groq.com/openai/v1/chat/completions"))
                .andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS));
        assertThatThrownBy(() -> underTest.completeJson("test", "s", "u"))
                .isInstanceOf(LlmException.class)
                .extracting(e -> ((LlmException) e).kind())
                .isEqualTo(LlmException.Kind.RATE_LIMITED_UPSTREAM);
    }

    @Test
    void rejectedCredentialsAreMisconfiguration() {
        GroqAdapter underTest = adapterWithMockServer(ENABLED);
        server.expect(requestTo("https://api.groq.com/openai/v1/chat/completions"))
                .andRespond(withStatus(HttpStatus.UNAUTHORIZED));
        assertThatThrownBy(() -> underTest.completeJson("test", "s", "u"))
                .isInstanceOf(LlmException.class)
                .extracting(e -> ((LlmException) e).kind())
                .isEqualTo(LlmException.Kind.MISCONFIGURED);
    }

    @Test
    void upstreamServerErrorIsUnavailable() {
        GroqAdapter underTest = adapterWithMockServer(ENABLED);
        server.expect(requestTo("https://api.groq.com/openai/v1/chat/completions"))
                .andRespond(withStatus(HttpStatus.BAD_GATEWAY));
        assertThatThrownBy(() -> underTest.completeJson("test", "s", "u"))
                .isInstanceOf(LlmException.class)
                .extracting(e -> ((LlmException) e).kind())
                .isEqualTo(LlmException.Kind.UNAVAILABLE);
    }

    @Test
    void emptyCompletionIsInvalidOutput() {
        GroqAdapter underTest = adapterWithMockServer(ENABLED);
        server.expect(requestTo("https://api.groq.com/openai/v1/chat/completions"))
                .andRespond(withSuccess("{\"choices\": [{\"message\": {}}]}",
                        MediaType.APPLICATION_JSON));
        assertThatThrownBy(() -> underTest.completeJson("test", "s", "u"))
                .isInstanceOf(LlmException.class)
                .extracting(e -> ((LlmException) e).kind())
                .isEqualTo(LlmException.Kind.INVALID_OUTPUT);
    }
}
