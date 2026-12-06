package com.acadelys.aia.ai.infrastructure;

import com.acadelys.aia.ai.application.LlmException;
import com.acadelys.aia.ai.application.LlmPort;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * Groq adapter of {@link LlmPort} (phase P12) — OpenAI-compatible chat
 * completions over a timeout-bounded {@link RestClient}.
 *
 * <p>Security rules enforced here: the API key never leaves the backend
 * (Authorization header only), prompts and completions are never logged
 * (only the feature name, model and latency), and the completion is
 * requested as a strict JSON object so callers can validate it against a
 * schema before any use.</p>
 */
@Component
public class GroqAdapter implements LlmPort {

    private static final Logger log = LoggerFactory.getLogger(GroqAdapter.class);

    private final LlmProperties properties;
    private final ObjectMapper objectMapper;
    private final RestClient restClient;

    public GroqAdapter(LlmProperties properties, ObjectMapper objectMapper,
            @Qualifier("llmRestClient") RestClient restClient) {
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.restClient = restClient;
    }

    @Override
    public String completeJson(String feature, String systemPrompt, String userPrompt) {
        if (!properties.enabled()) {
            throw new LlmException(LlmException.Kind.DISABLED, "AI assistance is disabled.");
        }
        if (!properties.usable()) {
            throw new LlmException(LlmException.Kind.MISCONFIGURED,
                    "AI assistance is enabled but no API key is configured.");
        }

        Map<String, Object> body = Map.of(
                "model", properties.model(),
                "messages", List.of(
                        Map.of("role", "system", "content", systemPrompt),
                        Map.of("role", "user", "content", userPrompt)),
                "temperature", properties.temperature(),
                "max_tokens", properties.maxTokens(),
                "response_format", Map.of("type", "json_object"));

        long started = System.nanoTime();
        try {
            JsonNode response = restClient.post()
                    .uri("/chat/completions")
                    .contentType(MediaType.APPLICATION_JSON)
                    .header("Authorization", "Bearer " + properties.apiKey())
                    .body(objectMapper.writeValueAsString(body))
                    .retrieve()
                    .onStatus(HttpStatusCode::isError, (request, upstream) -> {
                        // Never log the upstream body: it may echo prompt data.
                        int status = upstream.getStatusCode().value();
                        if (status == 401 || status == 403) {
                            throw new LlmException(LlmException.Kind.MISCONFIGURED,
                                    "The LLM provider rejected the configured credentials.");
                        }
                        if (status == 429) {
                            throw new LlmException(LlmException.Kind.RATE_LIMITED_UPSTREAM,
                                    "The LLM provider is rate-limiting requests.");
                        }
                        throw new LlmException(LlmException.Kind.UNAVAILABLE,
                                "The LLM provider returned an error (HTTP " + status + ").");
                    })
                    .body(JsonNode.class);
            long elapsedMs = (System.nanoTime() - started) / 1_000_000;
            log.info("LLM completion feature={} model={} latencyMs={}", feature,
                    properties.model(), elapsedMs);

            JsonNode content = response == null ? null : response.path("choices")
                    .path(0).path("message").path("content");
            if (content == null || !content.isTextual() || content.asText().isBlank()) {
                throw new LlmException(LlmException.Kind.INVALID_OUTPUT,
                        "The LLM provider returned an empty completion.");
            }
            return content.asText();
        } catch (LlmException exception) {
            throw exception;
        } catch (RestClientException exception) {
            throw new LlmException(LlmException.Kind.UNAVAILABLE,
                    "The LLM provider is unreachable or timed out.", exception);
        } catch (Exception exception) {
            throw new LlmException(LlmException.Kind.UNAVAILABLE,
                    "The LLM call failed unexpectedly.", exception);
        }
    }
}
